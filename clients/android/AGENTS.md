# For coding agents working in clients/android/

This is the native Android client: Kotlin and Jetpack Compose, one Gradle
project, packaged as an APK. It is a **delivery channel** — one of the
channels the same API serves — and not the browser's interface with another
skin: it speaks the wire the browser speaks, and it holds no conversation of
its own. What the wire is, and what a turn is, is in
[../../docs/specs/wire.md](../../docs/specs/wire.md); what the platform is
for is in [../../docs/specs/core.md](../../docs/specs/core.md).

It runs on a person's phone with that person's own rights: a paired phone is
a device session of the person who paired it, and it reaches the backend with
that session's bearer
([../../docs/architecture/device-pairing.md](../../docs/architecture/device-pairing.md)).
Nothing here is copied from the browser, and nothing in the browser is copied
into here.

Read these before you change something:

- [../../docs/specs/wire.md](../../docs/specs/wire.md) — the API: the turn
  stream, the events, re-attaching, the change feed, what a cancellation is.
- [../../docs/architecture/device-pairing.md](../../docs/architecture/device-pairing.md) —
  how a phone gets its session, and what a device may do.
- [../../docs/specs/sign-in.md](../../docs/specs/sign-in.md) — the roles, the
  tokens, and who may read what.
- [../../docs/architecture/data-model.md](../../docs/architecture/data-model.md) —
  the transcript's own format, which the platform owns.
- [../../DEPENDENCIES.md](../../DEPENDENCIES.md) — the dependency policy, the
  tables the licence gate reads, and what the build's own tree brings with it.
- [README.md](README.md) — the build, the locks and the layout.

Do:

- run `scripts/check-android.sh` from the root of the repository before you
  declare a change done; CI runs that same script.
- run `scripts/check-android-licences.sh` when you touch
  `gradle/libs.versions.toml`, a lockfile, or a dependency at all.
- keep the version catalogue the one place a version is written: a dependency
  is named by its alias and its version is the catalogue's. A version typed
  into a build file is a version nobody can find again.
- write the locks with Gradle and commit all three of them with the change
  that moved them:
  `./gradlew :app:assembleDebug :app:assembleRelease buildEnvironment --write-locks`.
  A lockfile edited by hand is a lockfile the build refuses.
- hold what the APK carries to the allowed list of
  [../../DEPENDENCIES.md](../../DEPENDENCIES.md): the licence gate reads the
  runtime classpath, which is what the APK is made of, and it allows nothing
  else. A dependency change goes in a pull request of its own, with the
  cooldown kept: no version published fewer than 10 days ago, **which holds
  for a first pin as much as for a bump**.
- read a dependency's licence before you pin it, and read it in the version
  you are pinning. What the build downloads is the POM, and the POM is where
  the licence is written down.
- keep the build's own tree out of the runtime classpath. The Android Gradle
  Plugin and the Kotlin compiler bring LGPL-2.1, GPL-2.0 with the classpath
  exception and MPL-1.1 with them; [../../DEPENDENCIES.md](../../DEPENDENCIES.md)
  records that tree as a tool, and none of it is in an APK. A dependency that
  moves out of the build's tree into the runtime classpath is a dependency
  the gate reads, and those licences are forbidden there.
- keep the client's traffic on the user's own backend. No telemetry, no crash
  reporting, no analytics, no third-party origin, no CDN: an air-gapped
  installation has to work.
- keep cleartext off. The manifest says `usesCleartextTraffic="false"`, and
  the deployment's URL is HTTPS.
- keep the device's secret in the Android Keystore and send it as a bearer.
  Never write a token, a secret, a message, an answer or a model's reasoning
  to a log.
- treat the wire as what it is: a published protocol, not an internal API.
  Read the events rather than guessing them. A turn is a stream of AG-UI
  events over server-sent events, and a client that re-attaches sends
  `Last-Event-ID`. What a cancellation is, and what a failure is, is written
  down in [../../docs/specs/wire.md](../../docs/specs/wire.md).
- render what the wire sends as data. An answer's text, and a tool call's
  arguments and results, are text a model wrote and text an attacker
  influenced: they are drawn as text, never interpreted and never fetched.
- ask for the permissions a feature needs and no other. The manifest declares
  two, and both are there for a feature: the network, to reach the
  deployment, and the camera, to read the pairing code. The camera is asked
  for when the pairing screen opens, and a phone without one still pairs by
  writing the code down.
- write the tests where they belong: `app/src/test/` for the unit tests and
  `app/src/androidTest/` for the instrumented ones, and hold them to
  [../../docs/testing/testing-strategy.md](../../docs/testing/testing-strategy.md):
  a behaviour gets its test in exactly one category, and a test-only
  dependency belongs in `testImplementation`, never in `implementation`.
- put the SPDX header on every new file, and add to
  [../../REUSE.toml](../../REUSE.toml) anything that cannot carry one.

Do not:

- do not add, remove or bump a dependency as part of another change.
- do not let a dependency in to stand in for code this project writes for
  itself: a chat component, a Markdown renderer, an icon set, a class-name
  helper. Write the code, or take the dependency in a pull request of its own.
- do not read the backend's database, or change the backend, to serve the
  client. The client is one channel of the wire; a route it needs is a change
  to the wire, made in the backend and reviewed there.
- do not copy the browser's chat into the client. The chat window is the web
  project's own code behind a seam
  ([ADR 0006](../../docs/adr/0006-chat-ui-on-react-alone.md)); the client
  renders what the wire sends, in its own way, for a phone.
- do not write the transcript's format yourself. The platform owns it
  ([../../docs/architecture/data-model.md](../../docs/architecture/data-model.md));
  the client reads the API and shows what it finds.
- do not send anything to a third-party origin, and do not add a permission a
  feature does not need.
- do not commit `local.properties`, a keystore, `*.jks`, `*.keystore`,
  `build/`, `.gradle/` or an `apk`. `local.properties` holds the path of one
  developer's SDK and is deliberately git-ignored.
- do not change the application id, the namespace or the app's version as
  part of another change. The id is the app's identity in the store, and the
  owner decides on it.
- do not raise `minSdk`, `targetSdk` or `compileSdk`, and do not move the
  Kotlin or AGP versions, as part of another change. They are pinned in
  `gradle/libs.versions.toml` and `app/build.gradle.kts`, and moving one is
  a pull request of its own.
- do not add a ProGuard rule to silence a warning. The release build is
  minified: a rule in `proguard-rules.pro` is there because a class is looked
  up by name, and the release build is the one that has to work.
- do not put a build-time dependency in `implementation` to reach it from
  code only the build needs. It goes into the runtime classpath, and the
  runtime classpath is what the APK ships and what the licence gate reads.
