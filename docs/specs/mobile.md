# Robinauts — Mobile client

The Android client: the same platform, on a phone.

## What it is

**A delivery channel over the same wire, not a second platform.** The phone
speaks the protocol of [wire.md](wire.md) — AG-UI over server-sent events,
the change feed, the same routes — and it is the deployment that owns the
conversation. The client never holds a conversation of its own: what it draws
is what the server says, and after a turn ends the conversation is read again
and what the server says replaces what was on the screen.

**It is not the web interface on a smaller screen.** The chat's rules are the
frontend's rules, ported rather than reinvented: the reducer in
`clients/android/app/src/main/java/com/robinauts/client/core/chat/` is a
translation of `frontend/src/chat/state.ts`, and the tests of one hold the
tests of the other. What differs is what a phone is: a camera, a Keystore, a
network that goes.

## What it does

### Pairing

**A QR code, read with the camera.** The code is `{public_url}/#/link?v=1&c=<code>`
([../architecture/device-pairing.md](../architecture/device-pairing.md)): the
address of the deployment, and a code that pairs this phone with the person
who is at it.

- The camera is asked for only on the pairing screen, and only for this.
- A code that is not a pairing code is not sent anywhere: the phone says so
  and waits for another.
- **Only HTTPS.** A code that names another scheme is not a code this build
  pairs with; the secret would travel in the clear.
- A code may also be written by hand, for a phone whose camera cannot be
  used.

**The secret never leaves the phone.** It is kept in the Android Keystore:
what is written to disk is the ciphertext and the nonce, encrypted with a key
the platform holds and nothing else can read. The phone sends it as a bearer,
and the deployment answers as the person's browser does.

**A phone that was paired stays paired** until it is unpaired, and a session
the server no longer knows about — the operator ended it with
`robinauts devices end` — is erased and the phone asks to be paired again.

### The conversations

**The list, and what the change feed says about it.** The feed only signals:
a version that grows means something changed somewhere, and the list is read
again. A page left open follows what the other clients do through it.

### The chat

**The whole of the wire's chat**, on a phone:

- a question, and the answer arriving a word at a time;
- **a connection that goes is picked up again**, from the position it was at:
  the last event's id is the position, `Last-Event-ID` is how it is said, and
  the backend replays no event the client has had in full;
- **stopping** an answer, which is a cancellation and not a failure;
- **editing** a question, which replaces it and cuts what came after it;
- **answering again**, and **trying again** the answer that failed;
- **the errors**, said in the words of this build: a refusal, a lost stream, a
  request that did not arrive, a run that ended badly.

**The store is the truth.** What the phone holds is the conversation as it
was last read, plus the message the run in flight is producing — which is in
no conversation until it is complete. When a turn ends, the conversation is
read again and the server's version replaces all of it: real ids, the
provenance of the answer.

**A tool call is part of the answer that made it, and its result is drawn on
the call.** Everything in it is text the model or a tool wrote, and it is
drawn as data and never as markup.

### What it does not do

- **No push notifications.** The phone asks the change feed while it is
  open; it is not woken for anything.
- **No offline cache.** Nothing is stored of a conversation: the deployment
  owns it, and a phone that is offline says so.
- **No model picker.** The model is the conversation's, and the client never
  sends one.
- **No attachments.**
- **No store.** The client is distributed internally, as a signed APK.
- **No second platform.** Nothing here changes the wire, the backend or the
  web interface.

## How it is built

**The shape is Google's**: one state, one function that changes it, and
everything else reads the state.

- `core/` holds the rules: the JSON, the reader of server-sent events, the
  AG-UI events, the models of the API, the reducer of the chat and the
  pairing code. **It knows nothing of the platform** — no `android.` and no
  `androidx.` — which is what makes it testable on a machine and what a unit
  test enforces.
- `domain/` holds the ports: what the interface asks of the wire, and what a
  turn is.
- `data/` holds the adapters: the HTTP over `HttpURLConnection`, the API, the
  change feed, the stream of a turn, the Keystore, the pairing, and the
  repositories that implement the ports.
- `ui/` holds the screens, the view models and the theme. The screens are
  stateless: what they hold is given to them, and what the person does is
  said upwards.

**The dependencies are few and written by hand.** There is no serialization
framework, no HTTP library and no SSE library in the APK: the JSON, the
reader of events and the HTTP are this project's own, because a client that
speaks the wire is most of what it does. The parts that are not written here
are the platform's own — Compose, CameraX, the Keystore — and the tests'.

**The toolchain is pinned** in `clients/android/gradle/libs.versions.toml`,
with the locks committed beside it.

## What is checked

- **Unit tests**, on the JVM, for everything that is not the platform: the
  JSON, the reader of events, the AG-UI events, the reducer, the pairing
  code, the API, the stream of a turn and the view models
  (`scripts/check-android.sh`).
- **Instrumented tests**, on a phone of its own, for what needs the platform:
  the screens as they are drawn and the Keystore
  (`scripts/check-android-instrumented.sh`).
- **A licence gate** over what the APK carries: the runtime classpaths and
  nothing else ([../../DEPENDENCIES.md](../../DEPENDENCIES.md)).

**And a fake deployment**, so that the client can be exercised without one:
`clients/android/tools/fake_deployment.py` speaks the wire the client speaks,
and `clients/android/docs/testing.md` says how to reach it — the pairing, the
certificate and the QR.
