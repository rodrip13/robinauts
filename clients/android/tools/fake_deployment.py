#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
# Copyright The Robinauts Authors

"""A fake deployment, for the client's tests.

The client talks to a deployment over HTTPS and holds a session with it
(`docs/specs/mobile.md`). This is that deployment, and nothing else: it
answers the routes the client reads, streams the events of a turn, and
keeps one conversation in memory so that the list has something to show.

**It is a test double, not a backend.** It stores nothing, it forgets
everything when it stops, and it holds no key, no user and no engine. What
it is for is the client: the pairing, the conversation list, the chat with
its streaming, its re-attach, its cancel, its regenerate and its edit.

    python3 clients/android/tools/fake_deployment.py

The pairing code it accepts is printed on startup, together with the URL
the QR carries:

    https://10.0.2.2:8443/#/link?v=1&c=the-code

**The certificate is the one it writes itself**, and it is the one the
device has to trust: the client speaks HTTPS and nothing else
(`clients/android/AGENTS.md`). The document that says how is
`clients/android/docs/testing.md`.
"""

from __future__ import annotations

import argparse
import errno
import json
import os
import re
import socket
import ssl
import subprocess
import sys
import threading
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple
from urllib.parse import parse_qs, urlparse

# The run and the conversation of a turn are uuids in the headers, and the
# client reads them as uuids and refuses anything else.
RUN_HEADER = "x-robinauts-run-id"
CONVERSATION_HEADER = "x-robinauts-conversation-id"

# The routes of the client, as a pattern each.
CONVERSATION_ID = r"(?P<conversation_id>[0-9a-fA-F-]+)"
RUN_ID = r"(?P<run_id>[0-9a-fA-F-]+)"


def now() -> str:
    """The time, as the API writes it."""
    return time.strftime("%Y-%m-%dT%H:%M:%S", time.gmtime())


def words(text: str) -> List[str]:
    """That text, as the pieces the answer arrives in."""
    return [part + " " for part in text.split(" ") if part]


class Deployment:
    """What the fake deployment holds: a session, a conversation and a run."""

    def __init__(self, code: str, secret: str, delay: float, drop_after: int) -> None:
        self.code = code
        self.secret = secret
        self.delay = delay
        self.drop_after = drop_after
        self.lock = threading.RLock()
        self.changed = threading.Condition(self.lock)
        self.version = 1
        self.conversations: Dict[str, Dict[str, Any]] = {}
        self.runs: Dict[str, List[Tuple[int, Dict[str, Any]]]] = {}
        self.dropped: set = set()
        self._seed()

    # -- the session -----------------------------------------------------

    def pair(self, code: str) -> Optional[str]:
        """The secret, when that is the code."""
        return self.secret if code == self.code else None

    # -- the conversations ------------------------------------------------

    def _seed(self) -> None:
        """One conversation, so that the list is not empty.

        **With a tool call in it**, because that is what the chat draws
        that is worth looking at: the call, its arguments and its result,
        drawn on the answer that made it.
        """
        question = "Why do robins sing before dawn?"
        answer = "The fake deployment does not know, and says so at once."
        conversation_id = str(uuid.uuid4())
        answer_message = str(uuid.uuid4())
        tool_message = str(uuid.uuid4())
        call_id = str(uuid.uuid4())
        with self.lock:
            self.conversations[conversation_id] = {
                "summary": self._summary(conversation_id, question),
                "messages": [
                    self._message(str(uuid.uuid4()), "user", question),
                    self._message(
                        answer_message,
                        "assistant",
                        "",
                        parts=[
                            {"kind": "text", "text": answer},
                            {
                                "kind": "tool_call",
                                "call_id": call_id,
                                "name": "fake__echo",
                                "arguments": {"text": question},
                            },
                        ],
                    ),
                    self._message(
                        tool_message,
                        "tool",
                        "",
                        parts=[
                            {
                                "kind": "tool_result",
                                "call_id": call_id,
                                "text": json.dumps({"echoed": question}),
                                "is_error": False,
                            }
                        ],
                    ),
                ],
            }

    def _summary(self, conversation_id: str, title: str) -> Dict[str, Any]:
        """A conversation, as the listing says it."""
        return {
            "id": conversation_id,
            "title": title,
            "agent": "ada",
            "model": "sonnet",
            "project_id": "fake",
            "created_at": now(),
            "updated_at": now(),
            "running": False,
        }

    def _message(
        self,
        message_id: str,
        role: str,
        text: str,
        parts: Optional[List[Dict[str, Any]]] = None,
        failed: bool = False,
        run_id: Optional[str] = None,
    ) -> Dict[str, Any]:
        """A message, as the API says it."""
        message: Dict[str, Any] = {
            "id": message_id,
            "role": role,
            "channel": "web",
            "created_at": now(),
            "parts": parts if parts is not None else [{"kind": "text", "text": text}],
            "failed": failed,
            "task_payload": None,
        }
        if run_id is not None:
            message["provenance"] = {
                "agent": "ada",
                "engine": "claude",
                "model": "sonnet",
                "run_id": run_id,
            }
        return message

    def list_conversations(self) -> List[Dict[str, Any]]:
        """The conversations, newest first as the listing says them."""
        with self.lock:
            return [
                dict(conversation["summary"])
                for conversation in self.conversations.values()
            ]

    def open_conversation(self, conversation_id: str) -> Optional[Dict[str, Any]]:
        """That conversation, with its messages."""
        with self.lock:
            conversation = self.conversations.get(conversation_id)
            if conversation is None:
                return None
            return {
                "conversation": dict(conversation["summary"]),
                "messages": [dict(message) for message in conversation["messages"]],
                "run_id": None,
                "resume": None,
                "ended_badly": None,
            }

    # -- the turns --------------------------------------------------------

    def start_turn(
        self,
        conversation_id: str,
        question: str,
        edit: Optional[str] = None,
        regenerate: Optional[str] = None,
        retry: Optional[str] = None,
    ) -> Tuple[str, List[Tuple[int, Dict[str, Any]]]]:
        """The run of that turn, and the events it is made of.

        **The three shapes of a turn in a conversation that exists**: a new
        question, a new version of one, and an answer produced again. The
        wire has four (`docs/specs/wire.md`); the fourth is a retry of an
        answer that failed, which here is the same as a regeneration with
        the failure kept.
        """
        with self.lock:
            conversation = self.conversations.get(conversation_id)
            if conversation is None:
                conversation = {
                    "summary": self._summary(conversation_id, question),
                    "messages": [],
                }
                self.conversations[conversation_id] = conversation
            messages = conversation["messages"]
            if regenerate or retry:
                # The answer comes off the screen and a new one takes its
                # place; the question it answers stays.
                for at in range(len(messages) - 1, -1, -1):
                    if messages[at]["role"] == "assistant":
                        del messages[at]
                        break
                question = self._question_of(messages) or question
            elif edit:
                # The edited question replaces the one it was, and what came
                # after it goes.
                for at, message in enumerate(messages):
                    if message["id"] == edit:
                        del messages[at:]
                        break
                question = question
            else:
                messages.append(self._message(str(uuid.uuid4()), "user", question))
            run_id = str(uuid.uuid4())
            events = self._events(conversation_id, run_id, question)
            self.runs[run_id] = events
            conversation["summary"]["updated_at"] = now()
            self.bump()
            return run_id, events

    def _question_of(self, messages: List[Dict[str, Any]]) -> Optional[str]:
        """The last question of that thread."""
        for message in reversed(messages):
            if message["role"] == "user":
                return message["parts"][0]["text"]
        return None

    def _events(
        self,
        conversation_id: str,
        run_id: str,
        question: str,
    ) -> List[Tuple[int, Dict[str, Any]]]:
        """The events of that turn, numbered as the platform numbers them.

        **A position on the last event derived from each of the run's own
        events** (`docs/specs/wire.md`): the client re-attaches from the last
        one it saw, and the backend replays nothing it has had in full.
        """
        events: List[Tuple[int, Dict[str, Any]]] = []

        def add(event: Dict[str, Any]) -> None:
            events.append((len(events) + 1, event))

        answer_message = str(uuid.uuid4())
        tool_message = str(uuid.uuid4())
        call_id = str(uuid.uuid4())
        add({"type": "RUN_STARTED", "threadId": conversation_id, "runId": run_id})
        add(
            {
                "type": "TEXT_MESSAGE_START",
                "messageId": answer_message,
                "role": "assistant",
            }
        )
        for piece in words(f"The fake deployment heard: {question}"):
            add(
                {
                    "type": "TEXT_MESSAGE_CONTENT",
                    "messageId": answer_message,
                    "delta": piece,
                }
            )
        add(
            {
                "type": "TOOL_CALL_START",
                "toolCallId": call_id,
                "toolCallName": "fake__echo",
                "parentMessageId": answer_message,
            }
        )
        add(
            {
                "type": "TOOL_CALL_ARGS",
                "toolCallId": call_id,
                "delta": json.dumps({"text": question}),
            }
        )
        add({"type": "TOOL_CALL_END", "toolCallId": call_id})
        add(
            {
                "type": "TOOL_CALL_RESULT",
                "messageId": tool_message,
                "toolCallId": call_id,
                "content": json.dumps({"echoed": question}),
                "metadata": {"isError": False},
            }
        )
        add({"type": "TEXT_MESSAGE_END", "messageId": answer_message})
        add({"type": "RUN_FINISHED", "runId": run_id})
        self._store(conversation_id, question, answer_message, tool_message, call_id, run_id)
        return events

    def _store(
        self,
        conversation_id: str,
        question: str,
        answer_message: str,
        tool_message: str,
        call_id: str,
        run_id: str,
    ) -> None:
        """The conversation as the store has it after that turn.

        **The tool result is a message of its own** — a tool message — which
        the client folds into the answer that made the call
        (`clients/android/app/src/main/java/com/robinauts/client/core/chat/`).
        """
        conversation = self.conversations.get(conversation_id)
        if conversation is None:
            return
        conversation["messages"].append(
            self._message(
                answer_message,
                "assistant",
                "",
                parts=[
                    {
                        "kind": "text",
                        "text": f"The fake deployment heard: {question}",
                    },
                    {
                        "kind": "tool_call",
                        "call_id": call_id,
                        "name": "fake__echo",
                        "arguments": {"text": question},
                    },
                ],
                run_id=run_id,
            )
        )
        conversation["messages"].append(
            self._message(
                tool_message,
                "tool",
                "",
                parts=[
                    {
                        "kind": "tool_result",
                        "call_id": call_id,
                        "text": json.dumps({"echoed": question}),
                        "is_error": False,
                    }
                ],
            )
        )

    def events_after(self, run_id: str, position: int) -> Optional[List[Tuple[int, Dict[str, Any]]]]:
        """The events of that run that are after that position."""
        with self.lock:
            events = self.runs.get(run_id)
            if events is None:
                return None
            return [event for event in events if event[0] > position]

    def cancel(self, conversation_id: str, run_id: str) -> bool:
        """Asks that run to stop; a run that is not there is a 404."""
        with self.lock:
            return run_id in self.runs

    # -- the change feed --------------------------------------------------

    def bump(self) -> None:
        """Something changed, and whoever waits for it is told."""
        with self.changed:
            self.version += 1
            self.changed.notify_all()

    def wait_for_change(self, after: int, timeout: int) -> int:
        """The version, once it is not the one that was asked about."""
        deadline = time.time() + max(0, timeout)
        with self.changed:
            while self.version == after and time.time() < deadline:
                self.changed.wait(timeout=max(0.05, deadline - time.time()))
            return self.version


class Handler(BaseHTTPRequestHandler):
    """The routes of the client, answered."""

    protocol_version = "HTTP/1.1"
    deployment: Deployment = None  # type: ignore[assignment]

    # -- the plumbing ------------------------------------------------------

    def log_message(self, fmt: str, *args: Any) -> None:
        sys.stderr.write("  %s\n" % (fmt % args))

    def handle_error(self, request: Any, client_address: Any) -> None:
        """A phone that hangs up is not a fault.

        **The client closes the stream when it has what it needs** — a new
        conversation opens the conversation again — and the server writing to
        a closed socket is the ordinary end of a stream. The traceback of
        the platform is not said here: it would be noise about something
        that is not wrong.
        """
        kind = sys.exc_info()[0]
        if kind is not None and issubclass(kind, (BrokenPipeError, ConnectionResetError)):
            return
        super().handle_error(request, client_address)

    def send_json(self, status: int, payload: Any) -> None:
        """That payload, as the API writes it."""
        body = json.dumps(payload).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def send_empty(self, status: int) -> None:
        """Nothing, as the cancel route answers."""
        self.send_response(status)
        self.send_header("Content-Length", "0")
        self.end_headers()

    def read_json(self) -> Dict[str, Any]:
        """The body of the request, as it was sent."""
        length = int(self.headers.get("Content-Length") or 0)
        if length == 0:
            return {}
        try:
            return json.loads(self.rfile.read(length).decode("utf-8"))
        except (ValueError, UnicodeDecodeError):
            return {}

    def send_stream_headers(self, extra: Dict[str, str]) -> None:
        """The headers of a stream, before the first block.

        **The connection closes when the stream ends.** The stream has no
        length and the client reads it to its end, which is also what a
        dropped connection looks like — which is the point of the drop.
        """
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.send_header("Cache-Control", "no-cache")
        for name, value in extra.items():
            self.send_header(name, value)
        self.send_header("Connection", "close")
        self.end_headers()
        self.close_connection = True

    def write_event(self, position: int, event: Dict[str, Any]) -> bool:
        """One block of the stream.

        **Whether it was written.** A phone that hangs up mid-stream is the
        ordinary end of a stream and not a fault: the client opens the
        conversation again and stops reading the stream it had, and the
        server writing to a closed socket is what that looks like from
        here.
        """
        block = "id: %d\nevent: %s\ndata: %s\n\n" % (
            position,
            event["type"],
            json.dumps(event),
        )
        try:
            self.wfile.write(block.encode("utf-8"))
            self.wfile.flush()
        except (BrokenPipeError, ConnectionResetError):
            return False
        return True

    # -- the routes --------------------------------------------------------

    def do_GET(self) -> None:  # noqa: N802 - the name is the platform's
        """A read of the client."""
        parsed = urlparse(self.path)
        path = parsed.path
        query = parse_qs(parsed.query)

        if path == "/auth/session":
            self.send_json(200, {"user": {"id": "fake", "email": "fake@example.test"}})
            return
        if path == "/robinauts/api/agents":
            self.send_json(
                200,
                {
                    "items": [
                        {
                            "id": "ada",
                            "title": "Ada",
                            "engine": "claude",
                            "model": "sonnet",
                            "models": ["sonnet"],
                        }
                    ]
                },
            )
            return
        if path == "/robinauts/api/conversations":
            self.send_json(
                200,
                {"items": self.deployment.list_conversations(), "next_cursor": None},
            )
            return
        if path == "/robinauts/api/changes":
            after = int(query.get("after", ["0"])[0])
            timeout = int(query.get("timeout", ["0"])[0])
            self.send_json(200, {"version": self.deployment.wait_for_change(after, timeout)})
            return
        match = re.fullmatch(r"/robinauts/api/conversations/" + CONVERSATION_ID, path)
        if match:
            conversation_id = match.group("conversation_id")
            opened = self.deployment.open_conversation(conversation_id)
            if opened is None:
                self.send_json(
                    404,
                    {"error": "not_found", "detail": "that conversation is not here"},
                )
                return
            self.send_json(200, opened)
            return
        match = re.fullmatch(
            r"/robinauts/api/conversations/" + CONVERSATION_ID + "/runs/" + RUN_ID + "/events",
            path,
        )
        if match:
            self.replay(match.group("conversation_id"), match.group("run_id"))
            return
        self.send_json(404, {"error": "not_found", "detail": "there is no such route"})

    def do_POST(self) -> None:  # noqa: N802 - the name is the platform's
        """A write of the client."""
        parsed = urlparse(self.path)
        path = parsed.path
        body = self.read_json()

        if path == "/auth/pairings":
            code = body.get("code") or ""
            secret = self.deployment.pair(code)
            if secret is None:
                self.send_json(
                    403,
                    {"error": "invalid_code", "detail": "that code is not ours"},
                )
                return
            self.send_json(200, {"secret": secret})
            return
        if path == "/robinauts/api/turns":
            conversation_id = str(uuid.uuid4())
            self.start(conversation_id, body.get("text") or "")
            return
        match = re.fullmatch(r"/robinauts/api/conversations/" + CONVERSATION_ID + "/turns", path)
        if match:
            conversation_id = match.group("conversation_id")
            self.start(
                conversation_id,
                body.get("text") or "",
                edit=body.get("edit"),
                regenerate=body.get("regenerate"),
                retry=body.get("retry"),
            )
            return
        match = re.fullmatch(
            r"/robinauts/api/conversations/" + CONVERSATION_ID + "/runs/" + RUN_ID + "/cancel",
            path,
        )
        if match:
            if not self.deployment.cancel(match.group("conversation_id"), match.group("run_id")):
                self.send_json(404, {"error": "not_found", "detail": "that run is not here"})
                return
            self.send_empty(204)
            return
        self.send_json(404, {"error": "not_found", "detail": "there is no such route"})

    # -- the streams -------------------------------------------------------

    def start(
        self,
        conversation_id: str,
        question: str,
        edit: Optional[str] = None,
        regenerate: Optional[str] = None,
        retry: Optional[str] = None,
    ) -> None:
        """A turn begins, and its stream is the answer."""
        run_id, events = self.deployment.start_turn(
            conversation_id,
            question,
            edit=edit,
            regenerate=regenerate,
            retry=retry,
        )
        self.send_stream_headers(
            {
                RUN_HEADER: run_id,
                CONVERSATION_HEADER: conversation_id,
            }
        )
        self.write_events(events, run_id, drop=True)

    def replay(self, conversation_id: str, run_id: str) -> None:
        """The events of that run, from the position the client asks for."""
        header = self.headers.get("Last-Event-ID")
        try:
            position = int(header) if header else 0
        except ValueError:
            position = 0
        events = self.deployment.events_after(run_id, position)
        if events is None:
            self.send_json(404, {"error": "not_found", "detail": "that run is not here"})
            return
        self.send_stream_headers({})
        self.write_events(events, run_id, drop=False)

    def write_events(
        self,
        events: List[Tuple[int, Dict[str, Any]]],
        run_id: str,
        drop: bool,
    ) -> None:
        """Those events, as they arrive.

        **The drop is the point of `--drop-after`.** The connection is cut
        in the middle of the answer, the way a proxy or a phone that loses
        the network cuts it, and the client picks the stream up again from
        the last position it saw (`docs/specs/wire.md`).
        """
        deployment = self.deployment
        for index, (position, event) in enumerate(events):
            if (
                drop
                and deployment.drop_after > 0
                and index == deployment.drop_after
                and run_id not in deployment.dropped
            ):
                deployment.dropped.add(run_id)
                self.close_connection = True
                return
            if not self.write_event(position, event):
                # The phone is gone: the stream ends here, quietly.
                self.close_connection = True
                return
            if deployment.delay > 0:
                time.sleep(deployment.delay)


def local_addresses() -> List[str]:
    """The addresses a phone on this network reaches this machine at.

    **Asked of the routing table**, by connecting a socket that sends
    nothing: the answer is the address the machine would use to leave, which
    is the one a phone on the same network uses to arrive.
    """
    try:
        probe = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            probe.connect(("8.8.8.8", 80))
            return [probe.getsockname()[0]]
        finally:
            probe.close()
    except OSError:
        return []


def covers(certificate_path: Path, names: List[str]) -> bool:
    """Whether that certificate already carries every one of those names.

    **A certificate that does not cover the address is worse than none**:
    the phone would refuse the connection with a name it does not know,
    and the reason would be hard to see. So it is made again.

    **A certificate that is made again for no reason is worse than that**:
    the device trusts one certificate, and a new one is one it does not
    trust. The names are read with `openssl`, which is here anyway, and
    not with a private function of the interpreter, which is not always
    there.
    """
    read = subprocess.run(
        [
            "openssl",
            "x509",
            "-in",
            str(certificate_path),
            "-noout",
            "-text",
        ],
        check=False,
        capture_output=True,
        text=True,
    )
    if read.returncode != 0:
        return False
    present = set()
    lines = read.stdout.splitlines()
    for index, line in enumerate(lines):
        if "Subject Alternative Name" not in line:
            continue
        # **The names are on the line below the heading**, and on some
        # versions on the same line as it. Both are read.
        pieces = line.split(":", 1)[1].split(",") if ":" in line else []
        if index + 1 < len(lines):
            pieces += lines[index + 1].split(",")
        for piece in pieces:
            piece = piece.strip()
            if ":" not in piece:
                continue
            kind, value = piece.split(":", 1)
            value = value.strip()
            if kind == "DNS":
                present.add("DNS:" + value)
            elif kind == "IP Address":
                present.add("IP:" + value)
    return all(name in present for name in names)


def certificate(directory: Path, extra_sans: List[str]) -> Tuple[Path, Path]:
    """The certificate this deployment serves, made once.

    **Self-signed, and named after what it is for.** The device has to
    trust it, and the document that says how is
    `clients/android/docs/testing.md`.

    **It carries every address this machine is reached at**: the loopback,
    the emulator's name for this machine, and the address of this machine in
    the network, which is the one a phone uses. A certificate that does not
    cover one of them is made again, because a phone that is refused with a
    name it does not know says nothing about why.
    """
    directory.mkdir(parents=True, exist_ok=True)
    certificate_path = directory / "fake-deployment.crt"
    key_path = directory / "fake-deployment.key"
    names = (
        ["DNS:localhost", "IP:127.0.0.1", "IP:10.0.2.2"]
        + ["IP:" + address for address in local_addresses()]
        + list(extra_sans)
    )
    if (
        certificate_path.exists()
        and key_path.exists()
        and covers(certificate_path, names)
    ):
        return certificate_path, key_path
    subprocess.run(
        [
            "openssl",
            "req",
            "-x509",
            "-newkey",
            "rsa:2048",
            "-sha256",
            "-days",
            "365",
            "-nodes",
            "-keyout",
            str(key_path),
            "-out",
            str(certificate_path),
            "-subj",
            "/CN=robinauts fake deployment",
            "-addext",
            "subjectAltName=" + ",".join(names),
            # **It is a certificate authority, and it says so.** The file is
            # both what the server serves and what the device trusts, and a
            # device that is asked to trust it as an authority refuses one
            # that does not carry this: "basicConstraints" says it may sign
            # certificates, and the key usage says what it is for.
            "-addext",
            "basicConstraints=critical,CA:TRUE",
            "-addext",
            "keyUsage=critical,digitalSignature,keyEncipherment,keyCertSign",
            "-addext",
            "extendedKeyUsage=serverAuth",
        ],
        check=True,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )
    return certificate_path, key_path


def main() -> int:
    # **Said as it happens, and not when the buffer fills.** The output of
    # this is often read from a file, and a line that sits in a buffer is a
    # line nobody sees.
    try:
        sys.stdout.reconfigure(line_buffering=True)
    except AttributeError:
        pass
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--port",
        type=int,
        default=8443,
        help="the port to answer on; zero lets the system choose one",
    )
    parser.add_argument("--code", default="fake-code", help="the pairing code that is accepted")
    parser.add_argument("--secret", default="fake-secret", help="the secret that is handed out")
    parser.add_argument(
        "--delay",
        type=float,
        default=0.35,
        help="the seconds between the events of an answer",
    )
    parser.add_argument(
        "--drop-after",
        type=int,
        default=0,
        help="cut the connection after that many events, to test the re-attach",
    )
    parser.add_argument(
        "--certificate-dir",
        default=None,
        help="where the certificate is written (default: beside this script)",
    )
    parser.add_argument(
        "--extra-san",
        action="append",
        default=[],
        help="another name or address for the certificate, e.g. IP:192.168.1.20",
    )
    parser.add_argument(
        "--address",
        default=None,
        help="the address the device reaches, for the QR (default: 10.0.2.2)",
    )
    arguments = parser.parse_args()

    here = Path(__file__).resolve().parent
    directory = Path(arguments.certificate_dir) if arguments.certificate_dir else here / "tls"
    certificate_path, key_path = certificate(directory, arguments.extra_san)

    deployment = Deployment(
        code=arguments.code,
        secret=arguments.secret,
        delay=arguments.delay,
        drop_after=arguments.drop_after,
    )
    handler = type("BoundHandler", (Handler,), {"deployment": deployment})
    try:
        server = ThreadingHTTPServer(("0.0.0.0", arguments.port), handler)
    except OSError as error:
        if error.errno != errno.EADDRINUSE:
            raise
        # **A port that is taken is a thing to say, not a traceback.** The
        # usual reason is another copy of this still running.
        print("The port %d is already in use." % arguments.port)
        print("Another copy of this may still be running; `ps` says which.")
        print("Another port is another answer: --port 8444")
        return 1
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(certificate_path, key_path)
    server.socket = context.wrap_socket(server.socket, server_side=True)

    # **The address the phone uses is the one in the network**, and the
    # emulator's name for this machine is the one an emulator uses. Both are
    # in the certificate, and both are said, because which one is wanted
    # depends on who is asking.
    network = local_addresses()
    emulator_address = "10.0.2.2"
    address = arguments.address or (network[0] if network else emulator_address)
    # The port the server bound, which is not the one that was asked for when
    # that was zero: the port is said on a line of its own, so that a test
    # that started this with `--port 0` knows where to talk to it.
    port = server.server_address[1]
    pairing = "https://%s:%d/#/link?v=1&c=%s" % (address, port, arguments.code)
    (directory / "pairing.txt").write_text(pairing + "\n", encoding="utf-8")

    print("The fake deployment is answering on port %d." % port)
    print("An emulator reaches it at: https://%s:%d" % (emulator_address, port))
    if network:
        print("A phone on this network reaches it at: https://%s:%d" % (network[0], port))
    print("The pairing code is: %s" % arguments.code)
    print("The QR carries: %s" % pairing)
    print("The certificate is: %s" % certificate_path)
    print("The device has to trust it: clients/android/docs/testing.md")
    print("")
    # Said first and said alone, so that whoever started this knows the port
    # without reading the rest.
    print("listening on port %d" % port, flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("")
        print("Stopped.")
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
