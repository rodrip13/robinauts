#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
# Copyright The Robinauts Authors

"""The Android client's dependency licence gate.

What the client ships is what the APK carries: the runtime classpaths of the
`app` module, as Gradle's own lockfile records them. The build's own tree --
the Android Gradle Plugin, the Kotlin compiler and what they bring -- runs on
the build machine and is in no artifact this project distributes, and
DEPENDENCIES.md records it as a tool, beside `reuse` and `pip-audit`.

The standard library only, like the gate beside it: a gate is worth no more
than the code it runs, and every tool it used would itself have to pass the
policy first.

Licence metadata is messier here than it is on PyPI. A Maven POM writes the
licence's name in free text, and the same licence is spelled four ways across
the POMs this project reads. A POM may also state no licence of its own and
inherit one from its parent, which is how Maven reads it: the gate follows the
parent chain, because the licence of a module is the licence of the project
that publishes it, not the licence of the POM that names it.

The gate fails closed: a module passes only when its POM names a licence the
gate can resolve to an identifier the document allows, or when a person has
written down, in the table DEPENDENCIES.md holds for this, the licence they
read for that exact version.
"""

from __future__ import annotations

import argparse
import re
import sys
import urllib.error
import urllib.request
import xml.etree.ElementTree as ElementTree
from collections.abc import Callable, Iterable, Sequence
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
from pathlib import Path

from licence_gate import Verdict, identifier_for, normalise, parse_policy

ROOT = Path(__file__).resolve().parents[1]

# The client, and what it ships.
CLIENT = "clients/android"
LOCKFILE = f"{CLIENT}/app/gradle.lockfile"
SETTINGS = f"{CLIENT}/settings.gradle.kts"
POLICY_DOCUMENT = "DEPENDENCIES.md"

# The table in DEPENDENCIES.md where a person writes down the licence they
# read for a module whose POM says nothing the gate can read.
EXCEPTIONS_SECTION = "Gradle dependencies with unreadable metadata"

# A configuration whose name ends this way goes into the APK. Everything else
# in the lockfile is the build's own business.
RUNTIME_SUFFIX = "RuntimeClasspath"

# The classpaths of the tests. A test runs on a machine, not on a phone, so
# nothing in them goes into the APK: they are the build's own business, like
# the compiler's tree beside them. They stay locked -- the supply chain is
# closed either way -- and this is the one place the gate is told which is
# which.
TEST_CONFIGURATION_MARKERS = (
    "UnitTestRuntimeClasspath",
    "AndroidTestRuntimeClasspath",
)

NETWORK_TIMEOUT_SECONDS = 30

# How far up a chain of parent POMs the gate walks. A POM that states no
# licence and has no parent left to ask is one whose licence nobody published.
MAX_PARENT_DEPTH = 10

# The repositories the gate can read. A repository it does not know is a
# repository it cannot check, and the gate refuses to run rather than report
# on a set of modules it did not look at.
REPOSITORIES = {
    "google": "https://dl.google.com/dl/android/maven2",
    "mavencentral": "https://repo1.maven.org/maven2",
    "gradlepluginportal": "https://plugins.gradle.org/m2",
}

# The spellings a Maven POM writes its licence's name in. Only spellings that
# name exactly one licence belong here; a name that names a family resolves to
# nothing, and a name the gate has never seen resolves to nothing too.
#
# A name that states several licences at once is recorded as the worst of
# them: "CDDL + GPLv2 with classpath exception" names the GPL, and the GPL is
# forbidden whatever else is named beside it.
POM_SPELLINGS = {
    "the apache software license, version 2.0": "Apache-2.0",
    "the apache license, version 2.0": "Apache-2.0",
    "apache license, version 2.0": "Apache-2.0",
    "apache license version 2.0": "Apache-2.0",
    "apache license v2.0": "Apache-2.0",
    "apache license 2.0": "Apache-2.0",
    "apache 2.0": "Apache-2.0",
    "apache-2.0": "Apache-2.0",
    "the mit license": "MIT",
    "mit license": "MIT",
    "the bsd 3-clause license": "BSD-3-Clause",
    "bsd 3-clause license": "BSD-3-Clause",
    "bsd 3-clause": "BSD-3-Clause",
    "bsd-3-clause": "BSD-3-Clause",
    "isc license": "ISC",
    "mozilla public license 1.1 (mpl 1.1)": "MPL-1.1",
    "mozilla public license 2.0": "MPL-2.0",
    "eclipse public license 2.0": "EPL-2.0",
    "eclipse distribution license - v 1.0": "BSD-3-Clause",
    "common development and distribution license 1.1": "CDDL-1.1",
    "gnu lesser general public license 2.1": "LGPL-2.1",
    "gnu lesser general public license 2.1+": "LGPL-2.1",
    "lgpl, version 2.1": "LGPL-2.1",
    "gnu general public license 2.0": "GPL-2.0",
    "gnu general public license 3.0": "GPL-3.0",
    "cddl + gplv2 with classpath exception": "GPL-2.0",
    "gnu general public license v2 (gplv2)": "GPL-2.0",
}


class GateError(Exception):
    """Something the gate needs and cannot have."""


@dataclass(frozen=True)
class Module:
    """One module of a Gradle lockfile, and the configurations it is in."""

    group: str
    artifact: str
    version: str
    configurations: tuple[str, ...]

    @property
    def name(self) -> str:
        return f"{self.group}:{self.artifact}"

    @property
    def coordinate(self) -> str:
        return f"{self.group}:{self.artifact}:{self.version}"


@dataclass(frozen=True)
class NamedException:
    """One row of the table of modules whose POM says nothing readable."""

    module: str
    version: str
    licence: str
    reason: str


@dataclass(frozen=True)
class Finding:
    """What the gate decided about one module."""

    module: Module
    verdict: Verdict
    stated: tuple[str, ...]
    identifiers: tuple[str, ...]
    detail: str = ""

    @property
    def ok(self) -> bool:
        return self.verdict is Verdict.ALLOWED


@dataclass(frozen=True)
class Pom:
    """What a POM says: the licence names, and the parent it inherits from."""

    names: tuple[str, ...]
    parent: tuple[str, str, str] | None


# ---------------------------------------------------------------------------
# The lockfile
# ---------------------------------------------------------------------------


def read_lockfile(text: str) -> list[Module]:
    """The modules of a Gradle lockfile.

    Gradle writes one line per module: the coordinate, then the configurations
    the module is in, separated by commas. A line with no coordinate -- the
    `empty=...` of a configuration with nothing in it -- names no module and is
    skipped.
    """
    modules: dict[str, Module] = {}
    for line in text.splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        coordinate, _, configurations = line.partition("=")
        parts = coordinate.split(":")
        if len(parts) != 3 or not all(parts):
            continue
        group, artifact, version = parts
        names = tuple(name for name in configurations.split(",") if name)
        existing = modules.get(coordinate)
        if existing is None:
            modules[coordinate] = Module(group, artifact, version, names)
        else:
            modules[coordinate] = Module(group, artifact, version, existing.configurations + names)
    return [modules[coordinate] for coordinate in sorted(modules)]


def is_test_configuration(name: str) -> bool:
    """Whether that configuration is a test's classpath, and not the APK's.

    A test's dependency is the build's own business: it is locked, so the
    supply chain is closed, and it never reaches a phone, so the policy of
    what the client ships does not read it.
    """
    return any(marker in name for marker in TEST_CONFIGURATION_MARKERS)


def runtime_configurations(configurations: Iterable[str]) -> tuple[str, ...]:
    """The configurations of a module that go into the APK."""
    return tuple(
        name
        for name in configurations
        if name.endswith(RUNTIME_SUFFIX) and not is_test_configuration(name)
    )


def unplaced_configurations(configurations: Iterable[str]) -> tuple[str, ...]:
    """Configurations that look like a runtime one but are not one we know.

    A configuration named for the runtime that the gate does not know is one
    it cannot place: it may be one the APK carries, or one it does not, and
    the gate refuses to guess. Somebody teaches it, here.
    """
    return tuple(
        name for name in configurations if "Runtime" in name and not name.endswith(RUNTIME_SUFFIX)
    )


# ---------------------------------------------------------------------------
# The repositories
# ---------------------------------------------------------------------------


def _block(text: str, name: str) -> str:
    """The body of the first `name { ... }` block, the braces matched."""
    match = re.search(rf"\b{re.escape(name)}\s*\{{", text)
    if match is None:
        raise GateError(f"the settings file has no {name!r} block")
    depth = 1
    index = match.end()
    while index < len(text) and depth:
        character = text[index]
        if character == "{":
            depth += 1
        elif character == "}":
            depth -= 1
        index += 1
    if depth:
        raise GateError(f"the {name!r} block of the settings file is not closed")
    return text[match.end() : index - 1]


def _without_content_filters(text: str) -> str:
    """The repositories block with `content { ... }` filters taken out."""
    result = text
    while True:
        match = re.search(r"\bcontent\s*\{", result)
        if match is None:
            return result
        depth = 1
        index = match.end()
        while index < len(result) and depth:
            character = result[index]
            if character == "{":
                depth += 1
            elif character == "}":
                depth -= 1
            index += 1
        result = result[: match.start()] + result[index:]


def read_repositories(settings: str) -> list[str]:
    """The repositories the client resolves its dependencies from.

    Read out of the settings file rather than written down here, so that a
    dependency fetched from somewhere the gate does not know is a dependency
    the gate cannot clear. One it does not know is a failure, not a silence.
    """
    management = _block(settings, "dependencyResolutionManagement")
    block = _without_content_filters(_block(management, "repositories"))
    declared = re.findall(r"\b([A-Za-z][A-Za-z0-9]*)\s*[\({]", block)
    unknown = sorted({name for name in declared if name.lower() not in REPOSITORIES})
    if unknown:
        raise GateError(
            "the client resolves from repositories this gate does not know: "
            + ", ".join(unknown)
            + ". Teach the gate, or the dependencies fetched from them are "
            "dependencies it cannot clear."
        )
    found = []
    for name in declared:
        key = name.lower()
        if key in REPOSITORIES and key not in found:
            found.append(key)
    if not found:
        raise GateError("the client resolves from no repository this gate knows")
    return [REPOSITORIES[key] for key in found]


# ---------------------------------------------------------------------------
# The POMs
# ---------------------------------------------------------------------------


def pom_url(base: str, coordinate: tuple[str, str, str]) -> str:
    """Where a module's POM is published."""
    group, artifact, version = coordinate
    group = group.replace(".", "/")
    return f"{base}/{group}/{artifact}/{version}/{artifact}-{version}.pom"


def _local(tag: str) -> str:
    """A tag's name without the namespace the POM gives it."""
    return tag.rsplit("}", 1)[-1]


def parse_pom(body: bytes) -> Pom:
    """What a POM states: its licence names, and the parent it inherits from.

    A POM may state several licences, and may state none: an empty
    `<licenses>` element, or no element at all. A POM that states none and
    names a parent inherits the parent's, which is how Maven reads it.
    """
    try:
        root = ElementTree.fromstring(body)
    except ElementTree.ParseError as error:
        raise GateError(f"a POM that is not XML: {error}") from error

    names: list[str] = []
    parent: tuple[str, str, str] | None = None
    for element in root:
        tag = _local(element.tag)
        if tag == "licenses":
            for licence in element:
                if _local(licence.tag) != "license":
                    continue
                for child in licence:
                    if _local(child.tag) == "name" and child.text:
                        names.append(child.text.strip())
        elif tag == "parent":
            fields = {}
            for child in element:
                if child.text:
                    fields[_local(child.tag)] = child.text.strip()
            if {"groupId", "artifactId", "version"} <= fields.keys():
                parent = (
                    fields["groupId"],
                    fields["artifactId"],
                    fields["version"],
                )
    return Pom(tuple(names), parent)


def licences_with_parents(
    fetch: Callable[[tuple[str, str, str]], bytes],
    coordinate: tuple[str, str, str],
    depth: int = 0,
    seen: frozenset[tuple[str, str, str]] = frozenset(),
) -> list[str]:
    """The licence names of a module, read the way Maven reads them.

    A POM that states no licence of its own inherits the one its parent
    states, and a parent may have a parent. A chain that loops ends where it
    loops, and a chain longer than the gate's patience ends where the patience
    does: both leave the module with no licence the gate can read, which is
    what a POM that published none is.
    """
    if coordinate in seen:
        return []
    seen = seen | {coordinate}
    pom = parse_pom(fetch(coordinate))
    if pom.names:
        return list(pom.names)
    if pom.parent is None or depth >= MAX_PARENT_DEPTH:
        return []
    return licences_with_parents(fetch, pom.parent, depth + 1, seen)


class PomSource:
    """The licence metadata of a module, read from the repositories."""

    def __init__(self, repositories: Sequence[str]) -> None:
        self._repositories = tuple(repositories)

    def _fetch(self, coordinate: tuple[str, str, str]) -> bytes:
        errors = []
        for base in self._repositories:
            url = pom_url(base, coordinate)
            try:
                with urllib.request.urlopen(url, timeout=NETWORK_TIMEOUT_SECONDS) as answer:
                    return answer.read()
            except urllib.error.HTTPError as error:
                if error.code == 404:
                    continue
                errors.append(f"{url}: {error}")
            except OSError as error:
                errors.append(f"{url}: {error}")
        if errors:
            raise GateError("; ".join(errors))
        raise GateError(
            f"{':'.join(coordinate)} is in no repository the gate reads "
            + ", ".join(self._repositories)
        )

    def licences(self, module: Module) -> list[str]:
        return licences_with_parents(self._fetch, (module.group, module.artifact, module.version))


class DirectorySource:
    """The licence metadata of a module, read from POMs on disk.

    The tests use this: the gate is worth nothing if it can only be right
    about the network, and a gate that reaches the network in a test is a test
    that fails when the network is down.
    """

    def __init__(self, directory: Path) -> None:
        self._directory = directory

    def _fetch(self, coordinate: tuple[str, str, str]) -> bytes:
        group, artifact, version = coordinate
        path = self._directory / f"{group}_{artifact}_{version}.pom"
        if not path.exists():
            raise GateError(f"no POM for {':'.join(coordinate)} in {self._directory}")
        return path.read_bytes()

    def licences(self, module: Module) -> list[str]:
        return licences_with_parents(self._fetch, (module.group, module.artifact, module.version))


# ---------------------------------------------------------------------------
# The names POMs write
# ---------------------------------------------------------------------------


def resolve(name: str) -> str | None:
    """The identifier a POM's licence name states, or None if it states none.

    The spelling table first, because a POM writes the licence's name and
    not its identifier; the shared table of the Python gate after it, for the
    names that are identifiers already.
    """
    key = normalise(name)
    if key in POM_SPELLINGS:
        return POM_SPELLINGS[key]
    return identifier_for(key)


# ---------------------------------------------------------------------------
# The policy
# ---------------------------------------------------------------------------


def read_exceptions(document: str) -> dict[str, NamedException]:
    """The table of modules whose POM says nothing the gate can read.

    Read by its column headings, so that a column may be added to the
    document without changing what the gate reads.
    """
    match = re.search(
        rf"^#+\s+{re.escape(EXCEPTIONS_SECTION)}\s*$\n(.*?)(?=^#+\s|\Z)",
        document,
        re.MULTILINE | re.DOTALL,
    )
    if match is None:
        raise GateError(f"DEPENDENCIES.md has no {EXCEPTIONS_SECTION!r} section")
    section = match.group(1)

    header: list[str] = []
    rows: list[list[str]] = []
    for line in section.splitlines():
        line = line.strip()
        if not line.startswith("|"):
            continue
        cells = [cell.strip() for cell in line.strip("|").split("|")]
        if all(re.fullmatch(r":?-{2,}:?", cell) for cell in cells):
            continue
        if not header:
            header = [cell.lower() for cell in cells]
            continue
        rows.append(cells)

    for wanted in ("module", "version", "licence"):
        if wanted not in header:
            raise GateError(f"the table of {EXCEPTIONS_SECTION!r} has no {wanted!r} column")
    module_at = header.index("module")
    version_at = header.index("version")
    licence_at = header.index("licence")
    reason_at = (
        header.index("why it is acceptable")
        if "why it is acceptable" in header
        else len(header) - 1
    )

    exceptions: dict[str, NamedException] = {}
    for cells in rows:
        if len(cells) != len(header):
            raise GateError(
                f"a row of {EXCEPTIONS_SECTION!r} has {len(cells)} of {len(header)} cells"
            )
        names = re.findall(r"`([^`]+)`", cells[module_at])
        if not names:
            raise GateError(f"a row of {EXCEPTIONS_SECTION!r} names no module in backticks")
        for name in names:
            key = name.strip().lower()
            if key in exceptions:
                raise GateError(f"{key} is excepted twice in {EXCEPTIONS_SECTION!r}")
            exceptions[key] = NamedException(
                module=name.strip(),
                version=cells[version_at].strip("` "),
                licence=cells[licence_at].strip("` "),
                reason=cells[reason_at],
            )
    return exceptions


def _severity(verdict: Verdict) -> int:
    """How bad a verdict is; the order the categories are read in."""
    return {
        Verdict.ALLOWED: 0,
        Verdict.RESTRICTED: 1,
        Verdict.UNKNOWN: 2,
        Verdict.FORBIDDEN: 3,
    }[verdict]


def _worst(verdicts: Iterable[Verdict]) -> Verdict:
    """The worst of several verdicts: every claim counts, and the worst decides."""
    return max(verdicts, key=_severity)


def assess(
    module: Module,
    names: Sequence[str],
    policy,
    exceptions: dict[str, NamedException],
) -> Finding:
    """What the policy makes of one module's licence metadata."""
    identifiers = tuple(identifier for identifier in map(resolve, names) if identifier)
    stated = tuple(names)

    if not names:
        verdict = Verdict.UNKNOWN
    elif len(identifiers) != len(names):
        verdict = Verdict.UNKNOWN
    else:
        verdict = _worst(policy.category(identifier) for identifier in identifiers)

    if verdict is Verdict.FORBIDDEN:
        return Finding(
            module,
            verdict,
            stated,
            identifiers,
            "a forbidden licence, and no exception covers a forbidden licence",
        )

    exception = exceptions.get(module.name.lower())
    if verdict is Verdict.ALLOWED:
        if exception is not None:
            return Finding(
                module,
                Verdict.UNKNOWN,
                stated,
                identifiers,
                f"the row in {EXCEPTIONS_SECTION!r} is no longer needed: the POM "
                "names a licence the gate can read",
            )
        return Finding(module, verdict, stated, identifiers)

    if exception is None:
        detail = (
            "the POM states no licence at all"
            if not names
            else f"the POM states a licence the gate cannot read: {', '.join(stated)}"
        )
        return Finding(
            module,
            Verdict.UNKNOWN,
            stated,
            identifiers,
            detail + f", and no row of {EXCEPTIONS_SECTION!r} says which licence it is",
        )

    if exception.version != module.version:
        return Finding(
            module,
            Verdict.UNKNOWN,
            stated,
            identifiers,
            f"the row in {EXCEPTIONS_SECTION!r} was written for {exception.version}, "
            f"and the lockfile pins {module.version}",
        )
    if policy.category(exception.licence) is not Verdict.ALLOWED:
        return Finding(
            module,
            Verdict.UNKNOWN,
            stated,
            identifiers,
            f"the row in {EXCEPTIONS_SECTION!r} says {exception.licence}, which is "
            "not on the allowed list",
        )
    return Finding(module, Verdict.ALLOWED, stated, identifiers, exception.reason)


# ---------------------------------------------------------------------------
# The run
# ---------------------------------------------------------------------------


@dataclass
class Outcome:
    """What the gate found, and what it says about it."""

    findings: list[Finding]
    build_time: int
    """The modules in the lockfile that go into no APK."""


def run(
    lockfile: str,
    source,
    policy,
    exceptions: dict[str, NamedException],
) -> Outcome:
    """The gate's verdict on every module the client ships."""
    modules = read_lockfile(lockfile)
    unplaced = sorted(
        {name for module in modules for name in unplaced_configurations(module.configurations)}
    )
    if unplaced:
        raise GateError(
            "the lockfile holds configurations that look like a runtime one and "
            "are not one this gate knows: "
            + ", ".join(unplaced)
            + ". Teach the gate where they belong."
        )

    shipped = [module for module in modules if runtime_configurations(module.configurations)]
    findings = []
    with ThreadPoolExecutor(max_workers=8) as pool:
        names = list(pool.map(lambda module: source.licences(module), shipped))
    # The names were read for these modules and no other, so the two lists
    # are the same length by construction.
    for index, module in enumerate(shipped):
        findings.append(assess(module, names[index], policy, exceptions))

    shipped_names = {module.name.lower() for module in shipped}
    for key, exception in exceptions.items():
        if key not in shipped_names:
            findings.append(
                Finding(
                    Module(exception.module, "", exception.version, ()),
                    Verdict.UNKNOWN,
                    (),
                    (),
                    f"the row in {EXCEPTIONS_SECTION!r} names a module the client " "does not ship",
                )
            )

    findings.sort(key=lambda finding: finding.module.coordinate)
    return Outcome(findings, len(modules) - len(shipped))


def report(outcome: Outcome, out) -> int:
    """What the gate says, and how many failures it found."""
    failures = [finding for finding in outcome.findings if not finding.ok]
    print(
        f"the client's runtime classpath: {len(outcome.findings)} modules, "
        f"{outcome.build_time} more in the lockfile that go into no APK",
        file=out,
    )
    for finding in failures:
        stated = ", ".join(finding.stated) if finding.stated else "no licence stated"
        print(
            f"  FAIL {finding.module.coordinate}: {stated} -- {finding.detail}",
            file=out,
        )
    if failures:
        print(
            f"{len(failures)} dependencies do not pass the policy of DEPENDENCIES.md.",
            file=out,
        )
        return 1
    print("Every module the client ships passes the policy.", file=out)
    return 0


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--root",
        type=Path,
        default=ROOT,
        help="the root of the repository (the default: the one this script is in)",
    )
    parser.add_argument(
        "--poms",
        type=Path,
        default=None,
        help="read the POMs from this directory instead of the repositories",
    )
    arguments = parser.parse_args(argv)
    root: Path = arguments.root

    try:
        document = (root / POLICY_DOCUMENT).read_text(encoding="utf-8")
        policy = parse_policy(document)
        exceptions = read_exceptions(document)
        lockfile = (root / LOCKFILE).read_text(encoding="utf-8")
        if arguments.poms is not None:
            source = DirectorySource(arguments.poms)
        else:
            settings = (root / SETTINGS).read_text(encoding="utf-8")
            source = PomSource(read_repositories(settings))
        outcome = run(lockfile, source, policy, exceptions)
    except (GateError, OSError, ValueError) as error:
        print(f"the licence gate could not run: {error}", file=sys.stderr)
        return 2
    return report(outcome, sys.stdout)


if __name__ == "__main__":
    raise SystemExit(main())
