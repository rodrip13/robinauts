#!/bin/sh
# SPDX-License-Identifier: Apache-2.0
# Copyright The Robinauts Authors
#
# The Android client's instrumented tests, on a phone of its own. Needs a JDK,
# the Android SDK with the emulator and the system image, and a machine that
# can run one (KVM). The device is started by Gradle, not by a script here.
#
# The unit tests are the other half and are in scripts/check-android.sh.
set -eu

root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
cd "$root/clients/android"

# A clear message instead of Gradle's "SDK location not found" when neither the
# environment nor local.properties points at an SDK.
if [ -z "${ANDROID_HOME:-}" ] && [ -z "${ANDROID_SDK_ROOT:-}" ] && [ ! -f local.properties ]; then
    printf 'No Android SDK found. Set ANDROID_HOME, or write\n' >&2
    printf 'clients/android/local.properties with sdk.dir=/path/to/Android/sdk\n' >&2
    printf '(Android Studio writes that file for you).\n' >&2
    exit 1
fi

# The phone of the tests: a Pixel 2 on API 34, as the build declares it
# (app/build.gradle.kts). Gradle downloads the image if it is not there and
# starts the device.
./gradlew --no-daemon :app:pixel2api34DebugAndroidTest "$@"

# A run that found no test says nothing about the client, and it passes: the
# report is written by the run itself, so it is what says whether a test
# ran. Without this, a build that forgets the runner is green and empty.
report=$(find app/build/outputs/androidTest-results -name 'TEST-*.xml' | head -1)
if [ -z "$report" ]; then
    printf 'No instrumented test ran: no report was written.\n' >&2
    exit 1
fi
tests=$(sed -n 's/.*<testsuite[^>]* tests="\([0-9]*\)".*/\1/p' "$report" | head -1)
if [ "${tests:-0}" -eq 0 ]; then
    printf 'No instrumented test ran: %s holds none.\n' "$report" >&2
    exit 1
fi
printf 'The phone ran %s instrumented tests.\n' "$tests"
