<!--
SPDX-License-Identifier: Apache-2.0
Copyright The Robinauts Authors
-->

# Robinauts Android client

The native Android client for Robinauts: Kotlin and Jetpack Compose over the
same wire the web interface speaks. What it is and what it does is written
out in [../../docs/specs/mobile.md](../../docs/specs/mobile.md).

## Requirements

- Android Studio (Ladybug or newer), or the Android SDK command-line tools
- JDK 17
- Android SDK Platform 36

## Build and run

Point Gradle at your SDK with a `local.properties` file in this directory
(Android Studio writes this for you; it is deliberately git-ignored):

    sdk.dir=/path/to/Android/sdk

Then, from `clients/android`:

    ./gradlew :app:assembleDebug    # build the debug APK
    ./gradlew :app:installDebug     # install on a running device or emulator

Or open `clients/android` in Android Studio and run the `app` configuration.

The release build is signed by whoever distributes it: the repository carries
no key, and the client is distributed internally, as an APK.

## Testing without a deployment

[`docs/testing.md`](docs/testing.md) says how: there is a fake deployment in
[`tools/`](tools/) that speaks the wire the client speaks, so the pairing,
the conversation list and the whole of the chat can be exercised on a phone
with no deployment behind them.

## Tests

The unit tests run on the JVM and need nothing but the SDK:

    ./gradlew :app:testDebugUnitTest

The instrumented tests need a phone — the Keystore and the Compose runtime
are not on a JVM. Gradle starts one of its own:

    ./gradlew :app:pixel2api34DebugAndroidTest

CI runs both, in two jobs: `scripts/check-android.sh` and
`scripts/check-android-instrumented.sh`.

## Dependency locks

The `*gradle.lockfile` files pin the dependencies of the debug and release
builds. A dependency change needs new locks, written from `clients/android`:

    ./gradlew :app:assembleDebug :app:assembleRelease buildEnvironment --write-locks

## Dependency licences

What the APK carries is held to the allowed list of
[../../DEPENDENCIES.md](../../DEPENDENCIES.md): the runtime classpaths, and
nothing else. The gate reads the lock files and the POMs the two
repositories the client resolves from publish:

    scripts/check-android-licences.sh

The build's own tree — the Android Gradle Plugin, the Kotlin compiler and
what they bring — is a tool and not a dependency, and `DEPENDENCIES.md`
records it as one.

## Layout

    app/
      src/main/
        java/com/robinauts/client/
          core/        the rules: json, sse, agui, model, chat, pairing
          domain/      the ports: the conversations, the session
          data/        the adapters: http, api, stream, security, pairing
          ui/          the screens, the view models, the theme
          AppContainer.kt   how the parts are put together
          MainActivity.kt   the one screen
        res/values/strings.xml       the words, in English
        res/values-es/strings.xml     the words, in Spanish
        AndroidManifest.xml
      src/test/       the unit tests
      src/androidTest/ the instrumented tests
    gradle/libs.versions.toml                        version catalog (pins)

`core/` knows nothing of the platform: no `android.` and no `androidx.`, which
a unit test enforces. The application id and package are
`com.robinauts.client`. To use a different namespace, change
`namespace`/`applicationId` in `app/build.gradle.kts` and rename the package
directory and declaration under `app/src/main/java`.
