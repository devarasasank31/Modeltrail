<p align="center">
  <img src="https://raw.githubusercontent.com/devarasasank31/Modeltrail/main/docs/assets/logo.svg" alt="ModelTrial" width="180" />
</p>

<h1 align="center">ModelTrial</h1>

<p align="center">
  <strong>Benchmark AI coding models on your codebase -- fairly, reproducibly, and without hallucination.</strong>
</p>

<p align="center">
  <a href="#-quick-start"><strong>Quick Start</strong></a> |
  <a href="#-how-it-works"><strong>How It Works</strong></a> |
  <a href="#-scoring"><strong>Scoring</strong></a> |
  <a href="https://github.com/devarasasank31/Modeltrail/blob/main/docs/API.md"><strong>API Reference</strong></a> |
  <a href="https://github.com/devarasasank31/Modeltrail/blob/main/docs/SECURITY.md"><strong>Security</strong></a> |
  <a href="https://github.com/devarasasank31/Modeltrail/blob/main/docs/CONTRIBUTING.md"><strong>Contributing</strong></a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Java-21-007396?logo=openjdk&logoColor=white" alt="Java 21" />
  <img src="https://img.shields.io/badge/Spring_Boot-3.5-6DB33F?logo=springboot&logoColor=white" alt="Spring Boot 3.5" />
  <img src="https://img.shields.io/badge/React-18-61DAFB?logo=react&logoColor=black" alt="React 18" />
  <img src="https://img.shields.io/badge/TypeScript-Strict-3178C6?logo=typescript&logoColor=white" alt="TypeScript" />
  <img src="https://img.shields.io/badge/PostgreSQL-16-4169E1?logo=postgresql&logoColor=white" alt="PostgreSQL" />
  <img src="https://img.shields.io/badge/Docker-Compose-2496ED?logo=docker&logoColor=white" alt="Docker Compose" />
  <img src="https://img.shields.io/badge/License-MIT-yellow.svg" alt="MIT License" />
  <img src="https://github.com/devarasasank31/Modeltrail/actions/workflows/ci.yml/badge.svg" alt="CI Status" />
</p>

---

## Why ModelTrial?

| Problem | ModelTrial's Answer |
|---------|---------------------|
| "Model X says it's better" | Run both on your repo, same task, same commit -- compare real evidence |
| Benchmarks that don't run code | Every metric comes from actual test/build/lint execution in isolated worktrees |
| Black-box scoring | Transparent formula (40/20/20/10/10), honest "no winner" when evidence is thin |
| Vendor lock-in | Bring your own provider -- OpenAI-compatible, OpenCode, or manual (human) |
| Flaky CI | Shell-free execution, timeouts, output caps, tree-kill -- deterministic by design |

> **No paid API key required.** The manual provider lets you (or a colleague) act as the baseline -- zero cost, zero setup.

---

## What You Get

| Feature | Description |
|---------|-------------|
| Isolated worktrees | Each model starts from the exact same commit -- no cross-contamination |
| Real execution | Your test/build/lint commands run for real -- JUnit, Maven, Gradle, Jest all parsed |
| Live streaming logs | SSE endpoint -- watch commands execute in real time from the UI |
| Per-file diff stats | Insertions, deletions, file categories -- even after the worktree is gone |
| Honest comparison | No winner declared unless >=2 completed runs, >=3 comparable metrics, >=1% margin |
| Exportable reports | JSON + Markdown -- shareable, versionable, CI-friendly |
| Dashboard | Aggregate stats across all experiments -- top models, pass rates, durations |

---

## Architecture at a Glance

`
+-----------------+     +------------------+     +-----------------+
|  Experiment     |---->|  Per-model Run   |---->|  Validation     |
|  (task + repo)  |     |  (isolated       |     |  (test/build/   |
+-----------------+     |   worktree)      |     |   lint)         |
                        +------------------+     +--------+--------+
                                                         |
                        +-----------------+     +--------v--------+
                        |   Report        |<----|  Comparison     |
                        |  (md/json)      |     |  (weighted)     |
                        +-----------------+     +-----------------+
`

Stack: React 18 + TypeScript (strict) + Vite | Spring Boot 3.5 + Java 21 | PostgreSQL 16 | Docker Compose

---

## Quick Start (2 minutes)

### Prerequisites
- Docker + Compose >= 24
- Node.js >= 20 (for frontend dev)
- Java 21 / Maven 3.9 only if running API outside Docker

> **Zero paid API keys needed** -- the manual provider works out of the box.

### 1. Start the stack
`ash
git clone https://github.com/devarasasank31/Modeltrail.git
cd Modeltrail
cp .env.example .env          # .env is git-ignored
docker compose up --build
`

Wait for health check:
`ash
curl http://127.0.0.1:8080/api/health
# {"success":true,"data":{"status":"UP","version":"0.1.0-SNAPSHOT",...}}
`

### 2. Start the frontend (separate terminal)
`ash
cd apps/web
npm install
npm run dev
`
Open http://localhost:5173 -- the Vite dev server proxies /api to the backend.

### 3. Run your first benchmark
The repo includes a ready-to-run fixture (fixtures/sample-repo) with a seeded bug.

1. Click **New Experiment**
2. Fill in:
   | Field | Value |
   |-------|-------|
   | Repository path | /repos/sample-repo |
   | Test command | node test/run-tests.js |
   | Build command | node build.js |
   | Lint command | node lint.js |
3. Add a Manual model configuration (name it "Human")
4. Launch runs -> watch logs stream live
5. Edit the code in the run's worktree, click Mark complete
6. View Comparison -> Report -> Export Markdown

---

## How It Works

1. Validate the repository path -- must be absolute, exist, be a Git repository, and resolve inside an allow-listed root. Traversal with .. and sibling directories sharing a name prefix are both refused.
2. Create an isolated worktree -- git worktree add --detach <dir> <commit> gives every model an identical starting point without creating or moving a branch in your repository.
3. Execute the model -- an automated provider drives a local agent CLI inside that worktree; the manual provider waits for a human to finish and mark the run complete.
4. Run validation -- test, build, lint and custom commands run through a shell-free executor: arguments are passed as an argv array, so shell metacharacters in a command are data, never instructions.
5. Collect evidence -- test output is parsed (JUnit XML, Maven, Gradle, Jest), the diff is analysed per file and per category, and metrics are recorded with their evidence source.
6. Clean up -- the worktree is removed after the run unless you disable cleanup, so diffs stay viewable.

Every step is logged line by line and streamable over Server-Sent Events.

---

## Scoring -- Correctness First

| Component | Weight | What it measures |
|-----------|-------:|------------------|
| Tests pass | 40% | Test pass rate (parsed from JUnit/Maven/Gradle/Jest) |
| Build passes | 20% | Exit code 0 + lint success |
| Completion | 20% | Run reached COMPLETED (not FAILED/TIMED_OUT) |
| Lint clean | 10% | Finding count (lower is better) |
| Efficiency | 10% | Files/lines changed (lower is better) |

No winner declared when:
- Fewer than 2 runs completed
- Fewer than 3 metrics comparable
- Top-2 margin < 1%
- Top-2 tied

> The report explains why -- never invents a ranking.

---

## Security by Default

| Mitigation | Implementation |
|------------|----------------|
| No auth in MVP | API binds to 127.0.0.1 only -- never exposed to network |
| Path traversal | Repo path resolved & normalised; must sit inside allow-listed root |
| Shell injection | Commands run via ProcessBuilder argv -- no shell, no metacharacter expansion |
| Env leakage | Child process gets cleared env + explicit allow-list only |
| Resource limits | Per-command timeout, output cap, tree-kill on expiry |
| Credential handling | Resolved server-side at execution time -- never logged, returned, or persisted |

Read docs/SECURITY.md before pointing this at anything you care about.

---

## Providers

| Provider | Type | Code changes | Tokens | Cost | Live output |
|----------|------|:------------:|:------:|:----:|:-----------:|
| Manual | Human | Yes | No | No | Yes |
| OpenAI-compatible | Automated | Yes | Yes | Yes | Yes |
| OpenCode | Automated | Yes | No | No | Yes |

Add your own by implementing ModelProvider -- the interface is tiny.

---

## Repository Layout

`
Modeltrail/
apps/web/                 # React + TS + Vite frontend
  src/
    api/              # Typed client (mirrors Java DTOs)
    components/       # App shell, UI primitives, theme
    pages/            # Dashboard, wizard, runs, comparison, reports
    format.ts         # Duration/date/number formatting
services/api/             # Spring Boot 3.5 backend
  src/main/java/com/modeltrial/
    api/              # Envelope, errors, health
    config/           # Properties, security, OpenAPI
    domain/           # JPA entities & enums
    experiment/       # Experiment API, path validation
    execution/        # Process exec, worktrees, orchestration
    evaluation/       # Test parsing, diff analysis
    provider/         # Manual / OpenAI / OpenCode adapters
    comparison/       # Scoring, winner guards
    report/           # JSON + Markdown export
    dashboard/        # Aggregate statistics
fixtures/sample-repo/     # Zero-dep fixture with seeded bug
docker-compose.yml        # PostgreSQL + API
docs/                     # Architecture, API, Security, Methodology
`

---

## Tests

`ash
# Unit -- no Docker, no AI API, no network beyond Maven Central
cd services/api
mvn test "-DskipTests=false" "-Dmaven.test.skip=false"

# Integration -- requires Docker daemon
mvn verify -Pintegration "-DskipTests=false" "-Dmaven.test.skip=false"

# Frontend type-check + production build
cd apps/web
npm run build
`

> Flags are explicit so tests can never be silently skipped.

Coverage includes:
- Security boundaries (path validation, shell-free execution)
- Execution engine vs real Git repos & real child processes
- Test-output parsing (JUnit, Maven, Gradle, Jest)
- Diff analysis & every winner guard in the comparison engine

---

## Documentation

| Doc | What's inside |
|-----|---------------|
| ARCHITECTURE.md | Components, data flow, design decisions |
| API.md | Every endpoint, envelope, error codes, SSE |
| SECURITY.md | Threat model, mitigations, deployment guidance |
| EXECUTION_ENGINE.md | Worktrees, process execution, isolation |
| BENCHMARK_METHODOLOGY.md | Metrics, scoring formula, winner rules |
| CONTRIBUTING.md | Workflow, conventions, commit style |
| PROJECT_STATUS.md | Live status: done, partial, known issues |

---

## Configuration

All settings via environment variables -- see .env.example for the complete list.

| Variable | Default | Purpose |
|----------|---------|---------|
| MODELTRIAL_BIND_ADDRESS | 127.0.0.1 | API bind interface |
| MODELTRIAL_SERVER_PORT | 8080 | API port |
| MODELTRIAL_ALLOWED_REPO_ROOTS | (empty) | Comma-separated roots engine may touch |
| MODELTRIAL_WORK_ROOT | ./.modeltrial/worktrees | Worktree parent directory |
| MODELTRIAL_MAX_CONCURRENT_RUNS | 2 | Parallel run limit |
| MODELTRIAL_DEFAULT_TIMEOUT_MS | 900000 | Per-run timeout |
| MODELTRIAL_MAX_OUTPUT_BYTES | 5242880 | Output capture cap |
| MODELTRIAL_CORS_ORIGINS | http://localhost:5173,http://127.0.0.1:5173 | Browser origins (never *) |

> Never put real credentials in .env.example -- it's committed. Store credential names in experiment config; export values on the server.

---

## Contributing

1. Fork -> branch -> conventional commits (feat:, fix:, docs:, etc.)
2. mvn verify -Pintegration + npm run build must pass
3. Update PROJECT_STATUS.md with what changed
4. Open PR -- CI runs unit, integration, Docker stack, and web build

See CONTRIBUTING.md for details.

---

## License

MIT -- see LICENSE.

---

<p align="center">
  <strong>Built for developers who want evidence, not claims.</strong><br />
  <a href="https://github.com/devarasasank31/Modeltrail/issues">Report a bug</a> |
  <a href="https://github.com/devarasasank31/Modeltrail/discussions">Start a discussion</a> |
  <a href="https://github.com/devarasasank31/Modeltrail/blob/main/docs/CONTRIBUTING.md">Contribute</a>
</p>