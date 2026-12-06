# Architecture

ModelTrial is a two-tier application: a React single-page frontend and a Spring
Boot API that owns everything that touches the filesystem, the network or a
database.

```
┌──────────────────────────────────────────────────────────────────────────┐
│ Browser                                                                  │
│  React SPA · typed API client · SSE log viewer · light/dark theme        │
└───────────────┬──────────────────────────────────────────▲───────────────┘
                │ HTTP (JSON envelope)                     │ SSE (logs)
┌───────────────▼──────────────────────────────────────────┴───────────────┐
│ Spring Boot API                                                          │
│                                                                          │
│  web layer        ExperimentController · RunController · Comparison…      │
│       │                                                                 │
│  service layer    ExperimentService · RunService · ComparisonService     │
│       │                                                                 │
│  execution        RunScheduler ─ RunOrchestrator ─ ValidationExecutor    │
│       │                 │              │                                 │
│       │           ProcessExecutor  GitWorktreeService                    │
│       │           (no shell)       (isolated worktrees)                  │
│       │                                                                 │
│  providers        ModelProvider ◄─ Manual / OpenAI-compatible / OpenCode │
│       │                                                                 │
│  evaluation       TestOutputParser · DiffAnalyzer                       │
│                                                                          │
│  persistence      Spring Data JPA ──► PostgreSQL (Flyway-managed)        │
└──────────────────────────────────────────────────────────────────────────┘
```

---

## 1. Frontend (`apps/web`)

React 18 + TypeScript + Vite, with React Router for navigation and hand-written
CSS. There is no UI framework: the design system lives in `src/styles.css` as
CSS custom properties, which keeps the bundle small and makes theming a
two-variable swap.

**Key decisions**

- **Typed API client, not generated code.** `src/api/types.ts` mirrors the Java
  records field for field. A server-side rename becomes a compile error here
  instead of `undefined` at runtime. The duplication is deliberate: it is small,
  explicit, and reviewed in the same commit as the server change.
- **One envelope unwrap.** Every response is `{ success, data, meta, error }`;
  `src/api/client.ts` unwraps it once and throws a single `ApiError` carrying
  code, message and field-level validation errors. Pages never parse responses.
- **SSE, not polling, for logs.** `EventSource` on `/api/runs/{id}/logs/stream`
  replays missed lines by `sinceSeq` and then pushes new ones, so output
  produced between polls is never lost.
- **Theme applied before paint.** An inline script in `index.html` sets
  `data-theme` from `localStorage` before the bundle executes, so there is no
  flash of the wrong colour scheme.

---

## 2. Web layer

Controllers are thin: they map HTTP onto a service call and translate the result
into the shared envelope. Two contracts hold across every endpoint:

**Success envelope**

```json
{ "success": true, "data": …, "meta": { "timestamp": …, "page": { … } } }
```

**Error envelope**

```json
{ "success": false, "error": { "code": "VALIDATION_FAILED", "message": "…", "path": "…", "fieldErrors": [ … ] } }
```

`GlobalExceptionHandler` produces this shape for every thrown exception, so the
frontend has exactly one error path to handle. Stack traces, connection strings
and environment values are never included.

---

## 3. Domain and persistence

PostgreSQL is the single source of truth. Flyway owns the schema: `V1__*.sql`
creates every table, constraint and index, and JPA runs with
`ddl-auto: validate`, so a mismatch between entity and schema fails the boot
rather than corrupting data.

Core entities:

| Entity | Purpose |
|--------|---------|
| `Experiment` | Task, repository, base ref, validation commands, limits |
| `ModelConfiguration` | One model to run, plus its provider |
| `ModelRun` | One attempt by one model, with status and timing |
| `RunLog` | A single log line, ordered by `seq`, with stream type |
| `TestResult` | Parsed test counts, parser status, raw output |
| `BuildResult` | Build and lint outcome, exit codes, findings |
| `CodeChange` | Per-file additions, deletions and category |
| `BenchmarkMetric` | One metric with availability and evidence source |

`BenchmarkMetric.availability` is the important one: a metric is `AVAILABLE`,
`UNAVAILABLE` (with a reason) or `NOT_APPLICABLE`. A missing measurement is
stored as *unavailable*, never as `0`, so it can never be mistaken for a
measured zero downstream.

---

## 4. Execution engine

The engine is the security-critical core. Full detail in
[EXECUTION_ENGINE.md](EXECUTION_ENGINE.md); the architectural rules are:

1. **No shell, ever.** `ProcessExecutor` builds a `ProcessBuilder` from an
   argument array. `CommandSplitter` handles quoting for grouping only — `;`,
   `|`, `&&`, `>` and `$( )` reach the program as literal text.
2. **Isolated worktrees.** `GitWorktreeService` creates
   `git worktree add --detach` under a dedicated work root, so runs never
   modify the user's working copy, current branch or index.
3. **Bounded everything.** Timeout, output byte cap, log line cap, concurrent
   run cap. A runaway child is tree-killed at the deadline.
4. **Cleared environment.** The child gets an empty environment plus an explicit
   allow-list (`PATH`, `SYSTEMROOT`, `COMSPEC` on Windows), so host secrets
   cannot leak into a model's process.

```
RunScheduler  ──(queue, watchdog)──►  RunOrchestrator
                                          │
             ┌────────────────────────────┼──────────────────────────┐
             ▼                            ▼                          ▼
      prepare worktree            execute provider            validate
      (resolve base ref,          (agent CLI or               (test/build/lint
       detach worktree)            manual handoff)             via executor)
             │                            │                          │
             └────────────────────────────┴──────────┬───────────────┘
                                                     ▼
                                          persist evidence + metrics
                                          emit log lines (SSE fan-out)
                                          mark terminal status
```

`RunOrchestrator` owns the state machine. Status transitions are one-way into a
terminal state (`COMPLETED`, `FAILED`, `TIMED_OUT`, `CANCELLED`), which is what
makes cancellation, retry and restart recovery safe.

---

## 5. Providers

`ModelProvider` is the only interface a new backend implements:

```java
ProviderExecutionResult execute(ProviderTask task, CancellationToken token);
ProviderValidationResult validate(Map<String, String> configuration);
ProviderCapabilities capabilities();
```

| Provider | Automated | Notes |
|----------|-----------|-------|
| `manual` | no | Records a human baseline; waits for an explicit completion |
| `openai-compatible` | yes | HTTP adapter; credential resolved from a named env var |
| `opencode` | yes | Drives the local `opencode` CLI, parsing its NDJSON event stream |

Capability flags (`reportsTokenUsage`, `reportsCost`, `supportsLiveOutput`) feed
the comparison engine: a metric a provider cannot report is marked unavailable
with a reason rather than guessed.

---

## 6. Evaluation and scoring

- **`TestOutputParser`** recognises JUnit XML, Maven, Gradle and Jest output and
  returns counts plus the parser it used. Unrecognised output is reported as
  `UNPARSED`, not as a zero-score.
- **`DiffAnalyzer`** classifies each changed file (`SOURCE`, `TEST`, `DOCS`,
  `CONFIG`, `BUILD`, `OTHER`) and totals insertions and deletions. Categorising
  tests separately matters: deleting tests must not look like a clean run.
- **`ComparisonService`** builds per-metric rows, marks each comparable or not,
  and applies documented weights with explicit no-winner guards.

---

## 7. Configuration and deployment

Configuration is environment-only (`MODELTRIAL_*`), with no secrets in the
repository. `docker-compose.yml` runs PostgreSQL on an internal network with no
published port, and the API bound to loopback with `./fixtures` mounted at the
single allow-listed root.

The CI workflow mirrors local usage exactly: unit tests → integration tests →
build the image and poll `/api/health`.

---

## 8. Cross-cutting concerns

| Concern | Approach |
|---------|----------|
| Validation | Jakarta annotations on requests + service-level rules with actionable messages |
| Pagination | Page/size with a clamped maximum; `meta.page` carries totals |
| Idempotency | Retry creates a new attempt rather than reusing a failed run |
| Restart safety | `RestartRecovery` marks runs left in a non-terminal state after a restart |
| Observability | `GET /api/health` reports status, database reachability and limits |
| API docs | springdoc OpenAPI at `/swagger-ui.html` |
