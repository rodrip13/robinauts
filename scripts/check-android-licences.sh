#!/bin/sh
# SPDX-License-Identifier: Apache-2.0
# Copyright The Robinauts Authors
#
# The Android client's dependency licence gate: the Gradle lockfiles of
# clients/android, read against the policy of DEPENDENCIES.md. It needs no
# Android SDK -- it reads the committed lockfile and the POMs the two
# repositories the client resolves from publish. Further arguments are passed
# on to the gate.
set -eu

root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)

# The gate is the standard library only, but the interpreter is the one the
# project pins, as everywhere else.
cd "$root/backend"
exec uv run --locked --no-build python "$root/scripts/android_licence_gate.py" "$@"
