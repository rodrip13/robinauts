<!--
SPDX-License-Identifier: Apache-2.0
Copyright The Robinauts Authors
-->

# Testing the client

How to run the Android client without a deployment, and how to check it when
there is one.

## The fake deployment

**`tools/fake_deployment.py` is a deployment that is not one.** It answers the
routes the client reads, streams the events of a turn, and holds one
conversation in memory. It stores nothing, it forgets everything when it
stops, and it holds no key, no user and no engine.

What it is for is the client: the pairing, the conversation list, the chat
with its streaming, its re-attach, its cancel, its regenerate and its edit.

    python3 clients/android/tools/fake_deployment.py

It prints the pairing code and the URL the QR carries:

    The fake deployment is answering on https://10.0.2.2:8443
    The pairing code is: fake-code
    The QR carries: https://10.0.2.2:8443/#/link?v=1&c=fake-code

`10.0.2.2` is the emulator's name for the machine the emulator runs on. On a
real phone it is the machine's address in the network, and the certificate
has to carry that address too (`--extra-san IP:192.168.1.20`).

**It serves HTTPS, because the client speaks nothing else.** The
certificate is its own and is written once, beside the script, in `tls/`.

### The options that matter

| option | what it does |
|---|---|
| `--port` | the port to answer on; `0` lets the system choose one |
| `--code` | the pairing code that is accepted |
| `--delay` | the seconds between the events of an answer |
| `--drop-after N` | cut the connection after N events, once per run |
| `--address` | the address the device reaches, for the QR |
| `--extra-san` | another name or address for the certificate |

**`--drop-after` is how the re-attach is tested.** The connection is cut in
the middle of the answer, the way a proxy or a phone that loses the network
cuts it, and the client picks the stream up again from the last position it
saw (`docs/specs/wire.md`).

    python3 clients/android/tools/fake_deployment.py --drop-after 4

### The routes it answers

| route | what it answers |
|---|---|
| `POST /auth/pairings` | the secret of the code, or a refusal |
| `GET /auth/session` | the session, which is enough |
| `GET /robinauts/api/agents` | one agent, `ada` |
| `GET /robinauts/api/conversations` | one conversation |
| `GET /robinauts/api/conversations/{id}` | that conversation, with its messages |
| `POST /robinauts/api/turns` | the stream of the first turn of a new conversation |
| `POST /robinauts/api/conversations/{id}/turns` | the stream of a turn |
| `GET /robinauts/api/conversations/{id}/runs/{run}/events` | the events of a run, from a position |
| `POST /robinauts/api/conversations/{id}/runs/{run}/cancel` | nothing, and the run is stopped |
| `GET /robinauts/api/changes` | the version, and it waits for it to change |

## Trusting the certificate

**The release build trusts the system store of the device and nothing else**
(`clients/android/AGENTS.md`), so the certificate of the fake deployment has
to be in that store. There are two ways, and which one is possible depends
on the device.

### The way that needs no root: a user certificate and the debug build

**The debug build also trusts the certificates a person installed.** That is
the one difference between the two builds, and it is what lets a
development deployment be reached on a device that cannot be rooted. The
traffic is never in the clear, in either build.

Install the certificate as a user certificate: push it to the device and
install it from *Settings → Security → Encryption & credentials → Install a
certificate → CA certificate*.

    "$ANDROID_SDK_ROOT/platform-tools/adb" push \
        clients/android/tools/tls/fake-deployment.crt /sdcard/Download/

Then install the debug build, which is the one that reads it:

    cd clients/android
    ./gradlew :app:installDebug

### The way that needs root: a system certificate

On an image that can be rooted — an AOSP one, and not a Play Store one —
the certificate goes in the store of the system, and every build trusts it.

    export ANDROID_SDK_ROOT=~/Library/Android/sdk
    CERT=clients/android/tools/tls/fake-deployment.crt
    HASH=$(openssl x509 -subject_hash -noout -in "$CERT")

    "$ANDROID_SDK_ROOT/platform-tools/adb" root
    "$ANDROID_SDK_ROOT/platform-tools/adb" remount
    "$ANDROID_SDK_ROOT/platform-tools/adb" push "$CERT" \
        "/system/etc/security/cacerts/$HASH.0"
    "$ANDROID_SDK_ROOT/platform-tools/adb" shell chmod 644 \
        "/system/etc/security/cacerts/$HASH.0"
    "$ANDROID_SDK_ROOT/platform-tools/adb" reboot

The name of the file in that store is the hash of the certificate's subject
followed by `.0`, and that is what the platform looks for.

**A certificate installed as a user certificate is not trusted by the
release build**, on purpose: an application that asks for the system store
is an application that does not read whatever a person happened to install.

## Pairing the phone

### The way that is fastest: write the code down

**The pairing screen takes the address and the code written by hand**, and
that is the way into the chat in thirty seconds:

    address: https://10.0.2.2:8443
    code:    fake-code

Everything after the pairing — the list, the chat, the streaming, the
re-attach, the cancel, the edit, the regeneration — is the same whether the
code was read or written.

### The way that tests the camera: the QR

**The QR carries a plain string**:

    https://10.0.2.2:8443/#/link?v=1&c=fake-code

The client reads it with the camera and takes the address from it, the code
from its `c`, and refuses anything that is not this shape
(`docs/specs/mobile.md`): an address that is not in the clear, a version
that is not `1`, a path that is not `/link`.

Any QR generator makes that string into a picture. `qrencode` is one:

    qrencode -o qr.png 'https://10.0.2.2:8443/#/link?v=1&c=fake-code'

**For the emulator to see it**, the picture has to be in the virtual scene
the camera looks at, and the emulator loads one:

    "$ANDROID_SDK_ROOT/emulator/emulator" -avd <the-avd> \
        -virtualscene-poster wall=/absolute/path/to/qr.png

The poster is a picture on a wall of the scene, and the camera of the
emulator sees the scene: point it at the poster. The picture has to be a PNG
or a JPEG.

On a real phone, any camera sees the picture on another screen.

## Running the client against it

    cd clients/android
    ./gradlew :app:installDebug
    "$ANDROID_SDK_ROOT/platform-tools/adb" shell am start -n com.robinauts.client/.MainActivity

The app opens the pairing screen when the phone is not paired, and the
conversations when it is.

**What can be checked against the fake deployment:**

- the pairing, and what happens with a code that is not its own;
- the conversation list, and the change feed behind it: a turn that ends
  makes the list say so;
- the answer arriving a word at a time, with the tool call drawn on it and
  its result on the call;
- the re-attach, with `--drop-after`;
- the stop, the edit, the answer produced again and the failed answer tried
  again;
- the errors: a conversation that is not there, a code that is refused, a
  deployment that does not answer.

## When something goes wrong

| what you see | why | what to do |
|---|---|---|
| `The port 8443 is already in use.` | another copy of this is still running, or something else is on that port | `ps aux \| grep fake_deployment` says which; stop it, or answer `--port 8444` |
| `The device has to trust it` and the app says the connection is refused | the certificate of the deployment is not in the store of the device | the section above, on trusting the certificate |
| the app opens the pairing screen and the code is refused | the code is not the one the deployment was started with | the deployment prints the code it accepts |
| the app pairs and the list is empty | the deployment has no conversation | the fake deployment seeds one; ask it something |

## The tests of the client

    cd clients/android

    # The unit tests: everything that is not the platform.
    ./gradlew :app:testDebugUnitTest

    # The instrumented tests: the screens as they are drawn, and the
    # Keystore. These need a phone.
    ./gradlew :app:pixel2api34DebugAndroidTest

    # The client and the fake deployment, talking to each other over TLS.
    ./gradlew :app:testDebugUnitTest --tests '*FakeDeploymentTest*'

**The last one is the one that keeps this document true.** It starts the
fake deployment and drives the client's own HTTP engine against it — the
list, the conversation, a turn and its stream, the change feed — over TLS
with the certificate of the deployment trusted the way a device trusts it.
It skips itself on a machine with no Python.

CI runs the first two: the unit tests with the build
(`scripts/check-android.sh`) and the instrumented ones on a phone of their
own (`scripts/check-android-instrumented.sh`).

## Against a real deployment

Everything above is a way to reach the chat without a deployment. With one,
the client is pointed at it the same way:

- the QR the web interface shows, which carries the address of the
  deployment and the code of the person at it;
- the certificate of that deployment, which the phone already trusts if the
  operator uses one the phone knows.

**The pairing route is oneberth's**, and the client does not know what it
answers: the implementation is in
`app/src/main/java/com/robinauts/client/data/pairing/PairingService.kt`, in
one file, so that there is one place to correct when the contract is
confirmed.
