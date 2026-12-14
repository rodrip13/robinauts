# Starting here — the monorepo, step by step

This is the path from a fresh checkout to a running platform, and from there
to a pull request. Every piece of the repository has a README of its own, and
this is the order they fit in.

Nothing here is a requirement that the pieces do not have: it is the shortest
path to each one running, and what each one needs to be run at all.

## The pieces, and what each one needs

| piece | what it is | what it needs to run |
|---|---|---|
| `backend/` | the platform, the `robinauts` package | [uv](https://docs.astral.sh/uv/), CPython 3.12 |
| `frontend/` | the web interface | Node.js 24, the version in [../frontend/.nvmrc](../frontend/.nvmrc) |
| `clients/android/` | the native Android client | JDK 17 and the Android SDK |
| `extra-workers/` | workers that run beside the server | uv; Docker to build their images |
| `mcp/` | MCP tool servers, each standing alone | uv |
| `orchestration/` | the flows neorc runs | nothing of its own |
| `demo/` | one command that brings the whole thing up | uv, Node.js 24, one model provider key |
| `scripts/` | the checks, one script per gate | whatever the gate itself needs |

The layout, and what each part is, is in [layout.md](layout.md). The rules
that decide what may import what are in
[architecture/rules.md](architecture/rules.md).

## Step 1 — the demo, which brings the whole thing up

The shortest way to see the platform working is the demo: it starts a
database, builds the interface, starts the server and prints the address to
open.

    demo/start.sh          # everything: a database, the interface, the server
    demo/stop.sh           # everything down again; the conversations stay
    demo/stop.sh --reset   # and the data goes too

It needs no PostgreSQL, no Docker and no `sudo`, and it refuses to run as
root. It needs three things: **uv**, **Node.js 24**, and **one model
provider key**. The key is either in the environment or in `demo/.env`:

    printf 'OPENROUTER_API_KEY=%s\n' "$THE_KEY" > demo/.env
    chmod 600 demo/.env

`demo/.env` is read rather than sourced, and only when nobody else can read
it, because it holds a key. The whole of what the demo reads and does is in
[demo/README.md](../demo/README.md).

**Before the first start**, the interface's own dependencies have to be
packed, because neorc and oneberth publish no node packages: the packages
`@neorc/ui` and `@oneberth/ui` come from the neorc commit that
`backend/pyproject.toml` pins, and `npm ci` refuses a tarball packed from
another commit. One script does it, and it needs git, Node.js and npm:

    scripts/ui-packages-from-source.sh

**The demo is not a deployment.** It is oneberth's local mode: one person, on
the loopback interface, no sign-in. What a deployment is, and what it needs,
is in [deployment.md](deployment.md).

## Step 2 — the backend on its own

    cd backend
    uv sync                # the locked dependencies, into backend/.venv
    uv run robinauts version

The backend reads two files: the configuration `ROBINAUTS_CONFIG` names (or
`robinauts.toml` in the data directory, which it writes for itself when it
is not told otherwise), and the database `ROBINAUTS_DATABASE_URL` names.

    export ROBINAUTS_DATABASE_URL='postgresql://robinauts:secret@127.0.0.1:5432/robinauts'
    uv run robinauts db init     # the tables of this build, in an empty database
    uv run robinauts start       # the server, on 127.0.0.1:8000 by default

`robinauts start --local` is the mode the demo uses: the person at the
machine signs in with a ticket from the printed address. `robinauts desktop`
starts the desktop with Docker, which is what [deployment.md](deployment.md)
describes.

**The OpenAPI schema is part of the backend**, at `backend/openapi.json`, and
the interface's types are generated from it. After a change to the API:

    scripts/update-openapi.sh

## Step 3 — the interface on its own

    cd frontend
    npm ci
    npm run dev             # vite, on http://127.0.0.1:5173

The two packages that come from neorc and oneberth have to be packed first
(`scripts/ui-packages-from-source.sh`, in step 1), or `npm ci` refuses them.

The dev server forwards `/robinauts`, `/neorc`, `/auth` and `/health` to a
backend on `http://127.0.0.1:8000`, so the backend of step 2 has to be
running as well. The stream of an answer is a server-sent event stream, and
the proxy is written so that nothing buffers it.

`npm run build` writes `frontend/dist`, which is what the wheel carries and
what the server serves under `/ui/`.

## Step 4 — the extra workers and the MCP servers

Neither is needed to run the platform. Both are projects of their own, with
their own locks, their own tests and their own gates.

    cd extra-workers/<name> && uv sync
    cd mcp/<name> && uv sync

An extra worker is started by the server, not by hand: the configuration's
`[workers.<name>]` table names the command, and the server gives it its
token, its variables and its signal. What that means, and what each worker
is, is in [extra-workers/README.md](../extra-workers/README.md). The MCP
servers stand alone and speak MCP over streamable HTTP, and
[mcp/README.md](../mcp/README.md) lists them.

## Step 5 — the Android client

    cd clients/android
    ./gradlew :app:assembleDebug      # the APK
    ./gradlew :app:installDebug       # on a phone or an emulator
    ./gradlew :app:testDebugUnitTest   # the unit tests, on the JVM

It needs the SDK, which Android Studio writes into `local.properties`:

    sdk.dir=/path/to/Android/sdk

**The client needs a deployment to talk to.** Without one, there is a fake
one in `clients/android/tools/`, which speaks the wire the client speaks, so
the pairing, the conversation list and the whole of the chat can be exercised
with nothing behind them. How to start it and how to reach it with the QR
code is in [../clients/android/docs/testing.md](../clients/android/docs/testing.md).

The instrumented tests need a phone of their own, which Gradle starts:

    ./gradlew :app:pixel2api34DebugAndroidTest

## Step 6 — the checks

Every check is a script in `scripts/`, and CI runs those scripts and nothing
else, one per job, so a check can be run and debugged where it fails. Run
them all from the root of the repository:

    scripts/check-all.sh

or one at a time:

    scripts/check-lint.sh       ruff and black, over backend/, scripts/ and demo/
    scripts/check-tests.sh      pytest, with the architecture contracts
    scripts/check-extra-workers.sh
                                the extra workers: lint, tests, the image
    scripts/check-mcp-servers.sh
                                the MCP servers under mcp/: lint, tests
    scripts/check-licences.sh   the dependency licence gate of DEPENDENCIES.md
    scripts/check-audit.sh      pip-audit over the whole locked set
    scripts/check-frontend.sh   the frontend: format, lint, types, tests, the
                                build with its licence gate, npm audit
    scripts/check-android.sh    the Android client: the unit tests, the build
    scripts/check-android-instrumented.sh
                                the Android client: the instrumented tests, on
                                a phone of its own
    scripts/check-e2e.sh        the interface in a browser (Playwright)
    scripts/check-desktop-docker.sh
                                Robinauts' image and the base worker's
    scripts/check-wheel.sh      the wheel: built, looked inside, installed
    scripts/check-reuse.sh      reuse lint: every file states its licence
    scripts/check-dco.sh        sign-off on every commit of the branch

The list, and what each gate means, is in
[../CONTRIBUTING.md](../CONTRIBUTING.md). `check-tests.sh`,
`check-e2e.sh`, `check-licences.sh` and `check-reuse.sh` pass their
arguments on to the tool they wrap, and `check-dco.sh` takes a commit range
and defaults to what the branch adds to `main`.

## Step 7 — a change, from the first line to the pull request

1. **A branch off `main`**, short-lived, prefixed `feature/` or `fix/`.
   `main` is the only long-lived branch and is never force-pushed.

2. **The change, and its own check.** A behaviour gets its test in exactly
   one category, in the place that belongs to it
   ([testing/testing-strategy.md](testing/testing-strategy.md)). The unit
   tests live in `backend/tests/`, and the architecture contracts decide
   where each one goes.

3. **The gates, locally**, before the pull request:

       scripts/check-all.sh
       scripts/check-dco.sh

   The sign-off is part of the commit, not of the pull request:

       git commit -s -m "what the change does"

4. **One concern per pull request.** Dependency changes go in a pull request
   of their own, and a version that was published fewer than ten days ago
   is not pinned at all.

5. **The pull request against `main`**, and wait for the checks. They are
   the same scripts, on the pinned uv and on Python 3.12, so a failure that
   depends on a version may show up there and not on the machine.

## When something goes wrong

| what you see | what to do |
|---|---|
| `uv is not on the PATH` | install [uv](https://docs.astral.sh/uv/getting-started/installation/); everything Python is fetched with it |
| `node is not on the PATH` | install the Node.js in `frontend/.nvmrc`, or `nvm use` in `frontend/` |
| the demo says it needs a model provider key | set one of `OPENROUTER_API_KEY`, `ANTHROPIC_API_KEY` or `OPENAI_API_KEY`, in the environment or in `demo/.env` |
| `demo/.env is mode 644 and may hold a key` | `chmod 600 demo/.env` |
| the interface loads and the calls fail | the backend of step 2 is not running, or not on `127.0.0.1:8000` |
| a check fails on a version and not on your machine | CI runs the pinned uv from `scripts/tool-versions.sh` on Python 3.12 |
| a pull request says it needs a review | the check is not done; a maintainer reviews it and merges it |
