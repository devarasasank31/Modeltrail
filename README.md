# ModelTrial

**Compare AI coding models on identical tasks using real execution evidence.**

ModelTrial is a benchmarking platform: you describe a task against a Git
repository, choose the models to run, and ModelTrial executes each one in an
isolated Git worktree, runs your validation commands, and scores the result from
what it can actually verify — test outcomes, build success, lint findings, diff
size, duration and reported token usage.

It never takes a model's word for it.

```
┌────────────┐   worktree    ┌──────────────┐   commands   ┌──────────────┐
│ Experiment │ ────────────► │ Model run    │ ───────────► │ Tests/build/ │
│ (task +    │               │ (agent CLI   │              │ lint results │
│  repo)     │               │  or human)   │              │ + diff       │
└────────────┘               └──────────────┘              └──────┬───────┘
                                                                  │
                    ┌──────────────┐      ┌──────────────┐        │
                    │ Report       │ ◄────│ Comparison   │ ◄──────┘
                    │ (md / json)  │      │ (weighted)   │
                    └──────────────┘      └──────────────┘
```

---

## Contents

- [Quick start](#quick-start)
- [Repository layout](#repository-layout)
- [How a benchmark runs](#how-a-benchmark-runs)
- [Scoring](#scoring)
- [Configuration](#configuration)
- [Tests](#tests)
- [Documentation](#documentation)
- [Security](#security)
- [License](#license)

---

## Quick start

### Prerequisites

| Tool | Version | Notes |
|------|---------|-------|
| Docker + Compose | 24+ | Runs PostgreSQL and the API |
| Node.js | 20+ | Frontend dev server and build |
| Java | 21 | Only if you run the API outside Docker |
| Maven | 3.9+ | Only if you run the API outside Docker |

No paid AI API key is required to run the test suite or to try the platform —
the bundled **manual** provider records a human baseline, and every test in this
repository runs without network access beyond package repositories.

### 1. Start the backend

```bash
cp .env.example .env          # local defaults; .env is git-ignored
docker compose up --build
```

Wait for the API to report healthy:

```bash
curl http://127.0.0.1:8080/api/health
```

On first start the API container prepares the bundled fixture repository
(`fixtures/sample-repo` is plain files in this repository — the container gives
it a Git identity so `git worktree add` has something to clone from), so the
experiment below works immediately.

```json
{
  "success": true,
  "data": {
    "status": "UP",
    "version": "0.1.0-SNAPSHOT",
    "database": "UP",
    "allowedRepositoryRoots": 1,
    "maxConcurrentRuns": 2
  }
}
```

The API binds to **loopback only** (`127.0.0.1:8080`) by default, because this
release has no authentication. See [docs/SECURITY.md](docs/SECURITY.md).

### 2. Start the frontend

```bash
cd apps/web
npm install
npm run dev
```

Open <http://localhost:5173>. In development the Vite server proxies `/api` to
the backend, so the browser only ever talks to one origin.

### 3. Create your first experiment

The repository ships a dependency-free fixture project at `fixtures/sample-repo`
with a deliberately seeded bug, so you can see a full run — including a failing
test suite — without touching your own code.

| Field | Value |
|-------|-------|
| Repository path | `/repos/sample-repo` |
| Test command | `node test/run-tests.js` |
| Build command | `node build.js` |
| Lint command | `node lint.js` |
| Base branch | `HEAD` |

> Inside the container `./fixtures` is mounted at `/repos`, so
> `MODELTRIAL_ALLOWED_REPO_ROOTS=/repos`. Paths outside the allow-list are
> refused by the API.

Add a **manual** model configuration, create the experiment, then use
**Launch runs**. The run detail page streams logs live as commands execute.

### Running without Docker

```bash
# PostgreSQL must be reachable; defaults are in application.yml
export MODELTRIAL_DB_URL=jdbc:postgresql://localhost:5432/modeltrial
export MODELTRIAL_ALLOWED_REPO_ROOTS="/absolute/path/to/your/repos"

# One-time: the fixture ships as plain files (a nested .git cannot be
# committed to this repository), and the engine needs a Git repository.
# The Docker entrypoint does this automatically; outside Docker run it once:
git -C fixtures/sample-repo init -q
git -C fixtures/sample-repo add -A
git -C fixtures/sample-repo -c user.email=fixture@modeltrial.local \
    -c user.name="ModelTrial fixture" commit -q -m "fixture baseline"

cd services/api
mvn spring-boot:run
```

---

## Repository layout

```
Modeltrail/
├── apps/web/                  React + TypeScript + Vite frontend
│   └── src/
│       ├── api/               Typed client mirroring the Java DTOs
│       ├── components/        App shell and shared UI primitives
│       ├── pages/             Dashboard, wizard, runs, comparison, reports
│       ├── format.ts          Duration/date/number formatting
│       └── theme.ts           Light/dark theme hook
├── services/api/              Spring Boot backend
│   ├── src/main/java/com/modeltrial/
│   │   ├── api/               Response envelope, errors, health
│   │   ├── config/            Execution properties, security, OpenAPI
│   │   ├── domain/            JPA entities and enums
│   │   ├── experiment/        Experiment API and path validation
│   │   ├── execution/         Process execution, worktrees, orchestration
│   │   ├── evaluation/        Test parsing and diff analysis
│   │   ├── provider/          Manual / OpenAI-compatible / OpenCode adapters
│   │   ├── comparison/        Scoring and winner guards
│   │   ├── report/            JSON and Markdown export
│   │   └── dashboard/         Aggregate statistics
│   └── src/test/java/         Unit tests (no Docker required)
├── fixtures/sample-repo/      Dependency-free fixture with a seeded bug
├── docker-compose.yml         PostgreSQL + API
└── docs/                      Architecture, API, security and methodology
```

---

## How a benchmark runs

1. **Validate the repository path.** It must be absolute, exist, be a Git
   repository, and resolve inside an allow-listed root. Traversal with `..` and
   sibling directories sharing a name prefix are both refused.
2. **Create an isolated worktree.** `git worktree add --detach <dir> <commit>`
   gives every model an identical starting point without creating or moving a
   branch in your repository.
3. **Execute the model.** An automated provider drives a local agent CLI inside
   that worktree; the manual provider waits for a human to finish and mark the
   run complete.
4. **Run validation.** Test, build, lint and custom commands run through a
   shell-free executor: arguments are passed as an argv array, so shell
   metacharacters in a command are data, never instructions.
5. **Collect evidence.** Test output is parsed (JUnit XML, Maven, Gradle, Jest),
   the diff is analysed per file and per category, and metrics are recorded with
   their evidence source.
6. **Clean up.** The worktree is removed after the run unless you disable
   cleanup, so diffs stay viewable.

Every step is logged line by line and streamable over Server-Sent Events.

---

## Scoring

The composite score is a weighted sum. Correctness dominates — a run that did
not pass its tests cannot outrank one that did, however small its diff.

| Component | Weight |
|-----------|--------:|
| Tests pass | 40% |
| Build passes | 20% |
| Completion | 20% |
| Lint clean | 10% |
| Efficiency | 10% |

**ModelTrial refuses to name a winner** when:

- fewer than two runs completed,
- fewer than three metrics are comparable across the candidates,
- the top two scores are within a 1% margin, or
- the top two are tied.

When that happens the report says so and explains why, rather than inventing a
ranking. Metrics missing from any run are excluded from that comparison and
displayed as *Not available* — never as zero.

Full details: [docs/BENCHMARK_METHODOLOGY.md](docs/BENCHMARK_METHODOLOGY.md).

---

## Configuration

All settings are environment variables read by the API. The complete list with
defaults lives in [.env.example](.env.example) and
`services/api/src/main/resources/application.yml`.

| Variable | Default | Purpose |
|----------|---------|---------|
| `MODELTRIAL_BIND_ADDRESS` | `127.0.0.1` | Interface the API binds to |
| `MODELTRIAL_SERVER_PORT` | `8080` | API port |
| `MODELTRIAL_ALLOWED_REPO_ROOTS` | *(empty)* | Comma-separated roots the engine may touch |
| `MODELTRIAL_WORK_ROOT` | `./.modeltrial/worktrees` | Where worktrees are created (compose sets `/work`) |
| `MODELTRIAL_MAX_CONCURRENT_RUNS` | `2` | Parallel run cap |
| `MODELTRIAL_DEFAULT_TIMEOUT_MS` | `900000` | Default per-run timeout |
| `MODELTRIAL_MAX_OUTPUT_BYTES` | `5242880` | Captured output cap per command |
| `MODELTRIAL_CORS_ORIGINS` | `http://localhost:5173,http://127.0.0.1:5173` | Allowed browser origins (never `*`) |
| `MODELTRIAL_OPENCODE_EXECUTABLE` | `opencode` | Path to the OpenCode CLI |

**Never put a credential in `.env.example`** — it is committed. Store credential
*names* in experiment configuration and export the values on the server.

---

## Tests

```bash
# Unit tests — no Docker, no AI API, no network beyond Maven Central
cd services/api
mvn test "-DskipTests=false" "-Dmaven.test.skip=false"

# Integration tests — require a running Docker daemon
mvn verify -Pintegration "-DskipTests=false" "-Dmaven.test.skip=false"

# Frontend type-check and production build
cd apps/web
npm run build
```

The unit suite covers the security boundaries (path validation, shell-free
execution), the execution engine against real Git repositories and real child
processes, test-output parsing, diff analysis and every winner guard in the
comparison engine.

> The explicit `-DskipTests=false` flags are deliberate: they defeat an
> inherited `-DskipTests` so tests can never be silently skipped.

---

## Documentation

| Document | Contents |
|----------|----------|
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Components, data flow, design decisions |
| [docs/API.md](docs/API.md) | REST endpoints, envelope, errors, SSE |
| [docs/SECURITY.md](docs/SECURITY.md) | Threat model and mitigations |
| [docs/EXECUTION_ENGINE.md](docs/EXECUTION_ENGINE.md) | Worktrees, process execution, isolation |
| [docs/BENCHMARK_METHODOLOGY.md](docs/BENCHMARK_METHODOLOGY.md) | Metrics, scoring, winner rules |
| [docs/CONTRIBUTING.md](docs/CONTRIBUTING.md) | Development workflow and conventions |
| [PROJECT_STATUS.md](PROJECT_STATUS.md) | What is done, partial, and known issues |

---

## Security

ModelTrial executes code. That is the point of a benchmark, and it is the risk.

- The API **binds to loopback** by default and has **no authentication** in this
  release. Do not expose it to a network.
- Repositories are restricted to an **allow-listed root**, resolved and
  normalised before use.
- Commands run **without a shell**, with a cleared environment and an explicit
  variable allow-list, a timeout, an output cap and tree-kill on expiry.
- Worktrees live under a dedicated work root; cleanup refuses any path outside
  it.
- Credentials are resolved **server-side only** and are never returned, logged
  or persisted.

Read [docs/SECURITY.md](docs/SECURITY.md) before running this against anything
you care about.

---

## License

MIT — see [LICENSE](LICENSE).
