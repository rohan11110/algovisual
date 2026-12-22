# DSA Visualizer: backend

Runs a submitted single-file Java program in a disposable sandbox container, records what it does
with an ASM Java agent, and returns an ordered JSON trace any client can replay step by step
(forwards and backwards). Nothing is written for a particular algorithm: the trace contains calls,
lines, locals, objects, fields, arrays and JDK collections, whatever the program is.

Design: *Java DSA Visualizer: Backend Design* (Dec 2026). Trace format: [docs/trace-format.md](docs/trace-format.md).

```
client ──HTTP──▶ api ──▶ bounded queue ──▶ worker ──docker run──▶ sandbox container
                  ▲                          │                     (no network, read-only,
                  └──── validated result ────┘                      limits, nobody user)
                                                                    runner: javac -g -proc:none
                                                                    └─ java -javaagent:agent ... Main
```

## Modules

| Module | What it does |
|---|---|
| `trace-model/` | Request/result records, limits, trace reader and **validator** (the trust boundary), `TraceReplayer` (reference replay), bounded process helper |
| `agent/` | Java agent: ASM transformer, `Probe` runtime, JSON-lines trace writer. Depends only on ASM, shaded. |
| `runner/` | Compiles with `javax.tools`, finds `main`, launches the program with the agent, enforces limits, reads and validates the trace. Command-line program that runs **inside** the sandbox. |
| `worker/` | Bounded job queue, temporary result store, `DockerSandbox` (one fresh container per run), `LocalProcessSandbox` (dev only), validation of what the sandbox returns |
| `api/` | Spring Boot REST API. Never executes user code. |
| `docker/` | Sandbox image (`dsa-runner:latest`) |
| `samples/programs/` | 58 test programs with expected results |
| `samples/hostile-sandbox/` | Escape and exhaustion attempts, run only inside the container |

## Prerequisites

- JDK 25 (`brew install openjdk@25`). `scripts/env.sh` finds it; Maven itself may run on a newer JDK otherwise.
- Maven 3.9+
- Docker. On macOS, Docker Desktop's CLI is at `/Applications/Docker.app/Contents/Resources/bin/docker`;
  the scripts find it even when it is not on `PATH`.

## Build and test

```bash
source scripts/env.sh          # JAVA_HOME=JDK 25, finds docker
scripts/build-image.sh         # builds the jars and the sandbox image dsa-runner:latest
mvn verify                     # all tests (use verify, not test: tests need the packaged agent jar)
```

`mvn verify` runs 169 tests in about a minute. The main ones:

| Test | Checks |
|---|---|
| `SamplesTest` (58) | Every sample through the full runner. Expected stdout/status were recorded on a **plain JVM** (`scripts/gen-expected.py`), so instrumentation must not change behaviour. Every trace must validate and replay strictly (each `old` value matches the replayed state) and its output events must rebuild stdout exactly. |
| `JdiReferenceTest` (26) | Line order and call depth match an independent JDI trace of the same program (step 3's criterion). |
| `SourceAnalyzerTest` (6) | One Java type gives different facts for different uses: an `int[][]` as a DP table, a grid, an adjacency matrix and a plain matrix. |
| `TraceShapeTest` (9) | The design's "early check": BST, linked-list reversal, BFS (ArrayList/ArrayDeque/HashSet), maps, nested lists, statics and tagged values can be drawn from the JSON alone; collection operations and the cells a line read are recorded. |
| `LimitsTest` (5) | Timeout with a partial trace, step limit, output cap, missing `main`, `-proc:none`. |
| `DockerSandboxTest` (8) | In the real container: host files invisible, image read-only, no network, process and thread bombs stopped by the pids limit, memory exhaustion contained, no containers left behind. Skipped if Docker or the image is missing. |
| `ResultValidatorTest` (10), `RunServiceTest` (4) | Forged or malformed sandbox output is rejected without being echoed; queue limits; local mode end to end. |
| `AccountSafetyTest` (4), `HttpTransportTest` (3), `TrackerApiTest` (8), `AccountApiTest` (9), `FetchersTest` (12) | Accounts, statistics and the tracker, including requests sent at the same moment, oversized bodies and platforms that stop answering. |
| `ApiTest` (7) | HTTP submit → poll → full trace; 400/404/411/413/429 handling; local mode refuses non-loopback addresses. |

## Run the API

```bash
scripts/run-api.sh             # http://127.0.0.1:8080, Docker sandbox
```

```bash
curl -s -X POST http://127.0.0.1:8080/api/v1/runs \
  -H 'Content-Type: application/json' \
  -d '{"code":"public class Main { public static void main(String[] a) { int[] x = {3,1}; int t = x[0]; x[0] = x[1]; x[1] = t; System.out.println(x[0]); } }"}'
# 202 {"id":"…","status":"queued"}   Location: /api/v1/runs/…

curl -s http://127.0.0.1:8080/api/v1/runs/<id>     # 200 {"status":"completed","result":{…,"events":[…]}}
curl -s http://127.0.0.1:8080/api/v1/health
```

| Endpoint | Responses |
|---|---|
| `POST /api/v1/runs` `{"code": "...", "stdin": "...", "mode": "trace"}` (`mode` is optional; `count` only counts steps) | 202 with id; 400 invalid; 411 no Content-Length; 413 too large; 429 queue full |
| `GET /api/v1/runs/{id}` | 200; 404 (results expire after 15 minutes) |
| `GET /api/v1/health` | 200 |

Settings are in [api/src/main/resources/application.properties](api/src/main/resources/application.properties)
(`dsaviz.sandbox.*`, `dsaviz.queue.*`, `dsaviz.cors.allowed-origins` for a browser frontend).

## AlgoTrack: accounts and coding profiles

The same API serves AlgoTrack's accounts and profiles (packages `account`, `profile`, `stats` in
`api`). Data is in PostgreSQL: `scripts/run-api.sh` starts it in Docker through
`scripts/run-db.sh` (127.0.0.1:5432, volume `algotrack-pgdata`; `scripts/run-db.sh stop` stops
it). Flyway creates the tables (`api/src/main/resources/db/migration`). Tests use an in-memory H2
database instead.

| Endpoint | What it does |
|---|---|
| `POST /api/v1/auth/register` `{email, username, displayName, password}` | 201 and a session cookie; 409 email or username taken |
| `POST /api/v1/auth/login` `{login, password}` | login is an email or a username; 401 wrong; 429 after 10 failures in 15 min, also when sent all at once |
| `POST /api/v1/auth/logout` | 204, ends this session |
| `GET /api/v1/auth/session` | 200 `{user}`, null when signed out |
| `GET /api/v1/me`, `PATCH /api/v1/me` `{displayName}` | the signed-in user; 401 when signed out |
| `GET /api/v1/profiles/{username}` | public profile: linked platforms with their stats (never the email) |
| `PUT /api/v1/me/platforms/{leetcode\|codeforces}` `{handle}` | fetches the stats now and links the handle; 404 unknown handle; 502 platform down |
| `POST /api/v1/me/platforms/{platform}/refresh` | fetch again (at most every 2 minutes) |
| `DELETE /api/v1/me/platforms/{platform}` | unlink |

- **Sessions:** a random token in an HttpOnly, SameSite=Lax cookie (`algotrack_session`, 30 days);
  the database stores only its SHA-256. Passwords are BCrypt hashes.
- **CSRF:** requests that change something under `/api/v1/auth` and `/api/v1/me` must send an
  `X-AlgoTrack` header, which another site's page cannot add without a CORS grant.
- **Stats:** Codeforces through its official API (three calls, two seconds apart); LeetCode through
  the public GraphQL endpoint its own pages use (unofficial: it can change or start refusing). A
  snapshot is stored per linked account; viewing a profile older than 6 hours refreshes it in the
  background.
- **Not yet:** handles are not verified as the user's own (anyone can link any public handle), no
  email verification or password reset, and the rate limits are in memory (one server only).

## AlgoTrack: question tracker

Problem sheets and each user's progress on them (package `tracker` in `api`; table
`problem_progress`, migration `V2`).

- **Sheets** are JSON files in `api/src/main/resources/sheets/`, loaded at startup. Each one lists
  LeetCode problems by section, with the title, number, difficulty, topics, LeetCode's empty Java
  starter code and the first example's input. Problem statements are never copied: the site links
  to LeetCode. The one sheet so far is *Core Patterns* (127 free problems in 16 sections).
- **To change a sheet**, edit its source list of slugs (`sheets/core.source.json`) and rebuild:
  `python3 sheets/build-sheet.py sheets/core.source.json api/src/main/resources/sheets/core.json`.
  It asks LeetCode's public GraphQL endpoint for each problem (under a second apart, cached in
  `sheets/.cache`) and refuses premium problems.
- **Auto-tick:** each LeetCode sync also reads the user's 20 most recent accepted submissions and
  ticks those problems in the sheets, dated when LeetCode accepted them. It never unticks and keeps
  the user's notes, stars and code. Older solves have to be ticked by hand: LeetCode's public data
  only lists recent ones.

| Endpoint | What it does |
|---|---|
| `GET /api/v1/sheets` | the sheets, with their sizes |
| `GET /api/v1/sheets/{id}` | a sheet's sections and problems (no starter code) |
| `GET /api/v1/problems/{slug}` | one problem, with starter code, example input and where it sits |
| `GET /api/v1/me/progress` | slug → `{solved, solvedAt, source, revisit, note, hasCode}` for problems with any progress |
| `GET /api/v1/me/progress/{slug}` | the same for one problem, with the saved code |
| `PUT /api/v1/me/progress/{slug}` `{solved?, revisit?, note?, code?}` | changes only the fields sent; an empty note or code clears it. 400 for a note over 2,000 characters or code over 50 KB; 404 for a problem in no sheet |

## Security status

Read this before letting anyone else submit code.

- **Done and tested:** every run in a fresh container with `--network=none --read-only`, tmpfs
  `/work` (32 MB), `--memory=256m` (no swap), `--cpus=1`, `--pids-limit=64`, `--cap-drop=ALL`,
  `no-new-privileges`, user 65534, timeout enforced from outside, container force-removed after
  every run. Compilation happens inside the container. Results are validated outside it.
- **Not yet:** gVisor. Docker Desktop on macOS has no `runsc`, so local runs use `runc` (the API
  logs a warning). The default setting is `runsc`; test on a Linux host with gVisor installed
  (`mvn verify -Ddsaviz.dockerRuntime=runsc`) before public use.
- **Not yet:** the API and worker share one process, which can reach the Docker socket. Split them
  before public use (design: "a separate worker starts containers").
- The server listens on `127.0.0.1` only. `dsaviz.sandbox.mode=local` (no isolation) refuses to
  start on any other address.
- No authentication or per-client rate limiting yet; the bounded queue returns 429 when full.

## Progress against the build plan

| Step | Status |
|---|---|
| 1. Modules, event model, samples | Done: 58 samples with expected results |
| 2. Runner: compile, run, capture | Done |
| 3. Agent: line, call with parameters, return | Done; matches JDI on 26 programs |
| 4. Agent: locals, objects, fields, arrays | Done; strict replay passes on all samples |
| Early check (BST, list reversal, BFS) | Done, including the ArrayList/ArrayDeque/HashSet capture brought forward from step 8 |
| 5. Exceptions, limits, truncation | Done |
| 6. Container sandbox | Done with `runc`; gVisor untested (see above) |
| 7. API, queue, worker | Done; a curl request returns a full trace |
| 8. Collections, strings, lambdas, records | Partly: JDK collections, maps, StringBuilder, records, lambdas, enums, inner classes, Java 25 compact source and flexible constructors are covered by samples. Loops, conditions and the use of each variable are read from javac's own syntax tree (`SourceAnalyzer`), so no JavaParser dependency is needed. |
| 9. Choosing a visualization | Done in the frontend; see below |

## How a visualization is chosen

Five parts, each replaceable on its own:

| Part | Where |
|---|---|
| Java code parser | `runner/SourceAnalyzer`: facts about types, methods, variables, loops and branches |
| Java execution instrumentation | `agent/`: the recorded trace |
| Standard events | `frontend/src/engine/java/adapter.ts`: turns trace events into language-neutral ones (step, line, target, before, after, explanation) |
| Classification | `frontend/src/engine/classify.ts`: combines the facts, how each object was really used, and the problem statement if one was pasted; gives a confidence and reasons |
| Renderers | `frontend/src/renderers/registry.tsx`: draw models from `engine/models.ts`, and know nothing about Java |

Below 55% confidence the memory view (stack and objects) is shown instead. Another language would need
its own analyzer, tracer and adapter; the rest stays. After changing the agent or the runner, rebuild
the sandbox image with `scripts/build-image.sh`: the API rejects results in an older format.

`frontend/src/engine/classify.test.ts` lists the expected choice for 61 recorded programs. Regenerate
the recordings with `npm run fixtures` in `frontend/` after `mvn package`.

## Findings while building

These change or sharpen the design document:

1. **JVM warnings go to stdout by default.** When the pids limit is hit, HotSpot prints thread
   warnings to stdout, which leaked into program output and would corrupt the runner's JSON
   result. Both JVMs now run with `-Xlog:disable -Xlog:all=warning:stderr`.
2. **Don't rely on the shutdown hook to flush the trace.** It needs a new thread, which cannot
   start once the pids limit is exhausted. The agent now flushes when `main` returns or throws and
   just before `System.exit`/`Runtime.exit`/`Runtime.halt`; the hook remains for SIGTERM on timeout.
3. **`--pids-limit=64` and `--memory=256m` work** for the two-JVM layout (runner + program) with
   serial GC and C1 only; a run takes about 1.4 s including container start.
4. **JDI's line stepping is not a perfect reference.** `STEP_LINE` skips a line reached directly
   on return from a call, and JDI does not step into implicitly run static initialisers. The
   reference test steps by bytecode (`STEP_MIN`) and normalises those two cases on both sides.
5. **Frames are kept, not recomputed.** Every inserted probe is stack-neutral and branch-free, so
   the agent never needs `COMPUTE_FRAMES` (which would load classes during transformation); only
   the added catch-all exit handler gets a new frame.

## Next steps

1. Run `DockerSandboxTest` on Linux with gVisor (`runsc`); then consider a pool of pre-started containers.
2. Split `api` and `worker` into separate processes; add Redis for the queue when there is a second server.
3. Authentication and per-client rate limits before public use.
4. More samples written in several styles.
5. Cache results by hash of code, input and tracer version (skip nondeterministic programs).
