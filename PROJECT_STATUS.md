# ModelTrial — Project Status

Last updated: 2026-12-06

This file is updated at every implementation milestone. It distinguishes what is
**fully implemented**, **partially implemented**, **not implemented** and
**blocked**, so no feature is ever reported as complete before it is.

## Commit progress

| Item | Value |
|------|-------|
| Baseline commit | `563b970` (initial repository baseline) |
| Implementation commits | see `git rev-list --count 563b970..HEAD` |
| Target | ≥ 40 genuine implementation commits |

## Feature status

### Fully implemented
- Repository foundation: monorepo layout, `.gitignore`, `LICENSE`, implementation plan.
- Backend scaffold: Spring Boot 3.5 / Java 21, Maven build, environment-driven config.
- API response envelope and structured, secret-safe error handling.
- Flyway V1 core schema (all tables, constraints, indexes).
- JPA entities and repositories for every domain object.
- Global exception handling (`GlobalExceptionHandler`).
- Health endpoint (`GET /api/health`).
- Experiment entity, service, validation, REST API with pagination and filtering.
- Repository path validation and allow-listing (`RepositoryValidator`).
- Process execution, worktree lifecycle, run orchestration, run log streaming.
- Provider adapters (manual, OpenAI-compatible, OpenCode) and provider API.
- Test output parsing, diff analysis, validation command execution.
- Comparison engine, report export, dashboard statistics, security config.

- Provider system: abstraction (`ModelProvider`), Manual, OpenAI-compatible and
  OpenCode adapters, registry and `/api/providers` validation API.
- Execution engine: shell-free `ProcessExecutor`, isolated Git worktrees,
  `RunOrchestrator` with strict terminal states, `RunScheduler` with watchdog,
  `RunService` (launch/cancel/retry/manual-complete), `RunLogService` with
  per-line persistence and SSE fan-out, `RestartRecovery`.
- Evaluation engine: `TestOutputParser` (JUnit XML / Maven / Gradle / Jest),
  `DiffAnalyzer`, `ValidationExecutor`, `CommandSplitter`.
- Run API: lifecycle endpoints, paged/searchable logs, SSE log stream, diff.
- Comparison engine with documented weights and no-winner guards.
- Reports: JSON and Markdown export with sanitised filenames.
- Dashboard statistics computed from persisted data only.
- Security configuration with documented threat model and CORS allow-list.
- Fixture repository (`fixtures/sample-repo/`) — dependency-free, verified.
- API integration tests: 22 end-to-end HTTP tests against a real PostgreSQL
  container (Testcontainers, tagged `requires-docker`), covering the response
  envelope, error codes, allow-list refusals, pagination, report and comparison
  guards, provider validation and health/OpenAPI.
- Docker Compose stack (PostgreSQL + API, loopback-only binding, non-root
  image, health checks) and a four-job GitHub Actions workflow: unit tests,
  integration tests, a real `docker compose up` health probe — including an
  assertion that the entrypoint prepared the fixture repository — and a
  frontend `npm ci && npm run build` job (type-check + production bundle).
- Runtime verification of the containerised stack: `/api/health`,
  `/api/experiments`, `/api/providers`, `/api/dashboard/stats` and `/api-docs`
  all answer 200 through the envelope, and `?status=NOT_A_STATUS` answers 400
  with `MALFORMED_REQUEST`.
- Frontend application (`apps/web`): React 18 + TypeScript (strict,
  `noUncheckedIndexedAccess`) + Vite 5. Typed API client mirroring the Java
  DTOs, with a single shared envelope-parsing and error-translation path for
  single-resource, list and download calls. App shell with health pill and
  theme control, dashboard, experiment list, four-step creation wizard,
  experiment detail (configuration / runs / comparison / report tabs), live
  run view with SSE log stream, diff viewer and run actions, provider
  catalogue with server-side validation. Verified by `npm run build`
  (48 modules, 224.97 kB / 69.33 kB gzip) and by a per-commit stage check
  proving each frontend commit type-checks on its own.
- Documentation set: `README.md`, `docs/ARCHITECTURE.md`, `docs/API.md`,
  `docs/SECURITY.md`, `docs/EXECUTION_ENGINE.md`,
  `docs/BENCHMARK_METHODOLOGY.md`, `docs/CONTRIBUTING.md`. Scoring numbers and
  winner guards in the docs were checked against `ComparisonService`; API
  error codes against `GlobalExceptionHandler`.

### In progress
- (none)

### Verified end-to-end
- **CI green**: GitHub Actions run 47659787473 on commit `0dba970` — all four
  jobs success (`API unit tests`, `API integration tests`,
  `Docker stack health check`, `Web build`). Root cause of the previously
  failing pipeline (all 12 runs, `Tests run: 124, Failures: 1, Errors: 12` in
  `ProcessExecutorTest`, `NullPointerException` at `ProcessExecutor.run:95` on
  Linux) found, fixed, and confirmed on the Linux runner.
- **Real fixture experiment on the live Docker stack** (manual provider, no
  paid AI): bundled `fixtures/sample-repo` (baseline `37d8189`), seeded
  `add()` bug. Applying `Number(a) + Number(b)` in the run's isolated worktree
  -> run **COMPLETED, 6/6 tests** (pass rate 1.0, build passed, lint clean
  enough to report, 1 file changed, +1/-1, result commit); untouched control
  -> run **FAILED "Tests failed", 5/6** (seeded bug `add('2','3')==='23'`,
  build passed). Comparison metrics computed from real evidence; honest
  no-winner verdict (`Fewer than two runs finished successfully`) because the
  control run did not complete. Report JSON + Markdown export, dashboard
  stats, and `DELETE /api/experiments/{id}` -> 204 all verified. The same
  experiment also exposed (before the fix) and then confirmed (after
  rebuilding the image) the Linux `ProcessExecutor` null-environment bug in
  the running container. Earlier attempts on this stack showed restart
  recovery (`RUNNING` -> `FAILED "Interrupted by restart"`, retryable) working
  as designed; `POST /api/runs/{id}/retry` re-queued fresh attempts.
- **Clean-room re-run on a freshly rebuilt stack** (`docker compose down -v` +
  `up -d --build`, Flyway V1, fixture re-initialised to `37d8189`, clean inner
  tree): `mvn clean verify -Pintegration` 148 green; `npm run build` green;
  `actuator/health` UP; frontend renders with no console errors and proxies
  `/api` correctly. Fresh experiment: fix-applied run COMPLETED 6/6 (1 file
  +1/-1), untouched control FAILED 5/6; comparison metrics + honest no-winner
  (both `Fewer than two runs finished successfully` and `tied` / `under 1%
  margin` cases verified); report JSON + Markdown + dashboard + DELETE -> 204.
- **Bug fixed this pass**: `GET /api/runs/{id}/diff` now returns persisted
  per-file `changes` even after the worktree is cleaned up (previously empty
  `changes` + `available:false` contradicted its own message); `available`
  still reports whether a live unified diff can be computed (raw patch not
  retained after cleanup).

### Not started
- (none)

### Blocked / limitations
- Docker Desktop must be running for Testcontainers integration tests and for
  `docker compose up`. Unit tests do not require Docker.
- No paid AI API key is required or used by the standard test suite.
- The OpenCode provider requires the local `opencode` CLI to be authenticated
  (`opencode auth`) before it can run; runs fail with a clear error otherwise.

## Known issues
- None currently open. Fixed during development:
  - `Matcher.find(int)` reset the search position, causing an infinite loop in
    the JUnit XML multi-suite branch of `TestOutputParser`.
  - Re-creating a worktree for the same run id failed because stale metadata
    remained under `.git/worktrees/`; `createWorktree` now prunes first.
  - An unknown base commit surfaced as a generic `GIT_ERROR` instead of the
    specific "does not exist" message.
  - `ProcessExecutor` closed a child's output streams *before* joining the
    reader threads, which could discard bytes still buffered in the pipe and
    silently lose output. It now joins first and only force-closes as a
    fallback. (Found by `ProcessExecutorTest.streamsLinesToCallback`.)
  - `ProcessExecutor` unconditionally put `SYSTEMROOT`/`COMSPEC`/`TEMP`/`TMP`
    from `System.getenv(...)` into the child environment. On Linux those
    variables are unset and `System.getenv` returns `null`, and the JDK rejects
    a null environment value (`NullPointerException` at
    `ProcessEnvironment.validateValue`), so **every child-process launch failed
    on Linux**. Only variables that actually exist are copied through now
    (`childEnvironment` / `copyIfPresent`). Windows tolerated the nulls, so
    this only surfaced on the Linux CI runner and would have broken every
    validation command in the Linux Docker image. This was the root cause of
    the GitHub Actions failure `Tests run: 124, Failures: 1, Errors: 12` in
    `ProcessExecutorTest`; CI is a production bug detector.
  - Mockito was self-attaching at test runtime, which JDKs are removing.
    Surefire now attaches `mockito-core` as an explicit java agent.
  - `ExperimentRepository.search` bound a nullable `Instant` inside
    `(:from is null or ...)`. Hibernate sends such a parameter without a usable
    type and PostgreSQL rejects it with `could not determine data type of
    parameter $6` — so the ordinary, unfiltered `GET /api/experiments` returned
    500. An absent range filter is now expressed as a real, sargable bound
    (`ExperimentRepository.lowerBound` / `upperBound`).
  - `RunLogRepository` assembled its LIKE pattern inside the query with
    `concat('%', :search, '%')`, which PostgreSQL evaluates as `lower(bytea)`
    and rejects. Pattern building moved to the shared `LikePatterns.of(String)`
    helper so the bound parameter stays a String.
  - `GET /api/experiments/{id}` threw `LazyInitializationException` and returned
    500: `spring.jpa.open-in-view` is deliberately off, so the lazy
    `modelConfigurations` collection was already detached when the controller
    mapped it. Single-experiment reads now go through
    `ExperimentRepository.findWithConfigurations`, which fetches the collection
    with an entity graph while the session is still open.
  - `PUT /api/experiments/{id}` failed with a unique-constraint violation on
    `uk_model_config_experiment_model` for any experiment whose configurations
    had not changed: `applyFields` cleared the collection and re-added fresh
    entities, and Hibernate flushes inserts before orphan removals. The same
    rewrite was worse when the submitted key did differ: the orphan removal
    deleted the old configuration and, through
    `model_runs.model_configuration_id ... ON DELETE CASCADE`, every run
    recorded against it. `ExperimentService` now reconciles by
    `provider/modelIdentifier`: matched configurations are updated in place and
    keep their ids, unmatched ones are removed, new ones are added.
  - `DELETE /api/experiments/{id}` on an experiment that had runs failed with a
    `DataIntegrityViolationException`: Hibernate cascaded the configuration
    removal before the run removal and tried to set
    `model_runs.model_configuration_id` to NULL, which the schema forbids. The
    runs are now deleted explicitly first
    (`ModelRunRepository.deleteByExperimentId`); every other child table
    already declares `ON DELETE CASCADE`.
  - `spring.mvc.problemdetails.enabled` was `true`, so a truncated request body
    or an unparseable query parameter (`?status=NOT_A_STATUS`) came back as a
    Spring RFC 9457 ProblemDetail instead of the `ApiResponse` envelope — no
    `success`, no `error.code`, unparseable by the frontend and inconsistent
    with the documented contract. The flag is now `false` and both paths go
    through `GlobalExceptionHandler` as `MALFORMED_REQUEST`.
  - Report export sent `Content-Disposition` with an RFC 2047 encoded word
    (`filename="=?UTF-8?Q?…?="`) next to `filename*`, because a charset was
    passed for a name already sanitised to `[A-Za-z0-9._-]`. Browsers disagree
    about which form to honour; both exports now send one plain quoted
    filename.
  - `HealthController` required a `BuildProperties` bean, which only exists when
    the `build-info` goal has run — so a build that skipped it failed at startup
    and took `/api/health` down with it. It is now resolved through
    `ObjectProvider`, and `pom.xml` runs `build-info` so the normal build
    reports the real version.
  - A request with an unconsumed `Content-Type` (`application/xml` on a
    JSON-only API) fell through to the last-resort handler and returned 500
    `INTERNAL_ERROR`, blaming the server for the caller's mistake.
    `GlobalExceptionHandler` now maps `HttpMediaTypeNotSupportedException` to
    415 `UNSUPPORTED_MEDIA_TYPE`, echoing the caller's media type back.
  - The documented quick start could not work: `fixtures/sample-repo` ships as
    plain files (a nested `.git` cannot be committed into this repository) and
    nothing initialised it, so creating an experiment at `/repos/sample-repo`
    failed `RepositoryValidator`'s "not a Git repository" check. The API
    entrypoint now prepares the fixture idempotently at container start
    (`git init` + one baseline commit when `.git` or `HEAD` is missing), warns
    instead of crashing on a read-only mount, and sets `safe.directory` so
    bind-mounted repositories owned by the host user are usable from the
    non-root container account. The non-Docker path is documented in the
    README; CI asserts the preparation actually happened.
  - The fixture's validation step writes `reports/TEST-fixture.xml` into the
    worktree, and `diffStats` stages everything so untracked files are counted
    — every run's diff and `diff_size` metric would have included a test
    report no model wrote. `fixtures/sample-repo/.gitignore` excludes
    `reports/` at the source.
  - `GET /api/experiments/{id}/runs` returned 500 `LazyInitializationException`
    the moment an experiment had runs: `RunController.toDetail` reads
    `run.getExperiment().getName()` after the session has closed
    (`open-in-view` is deliberately off) while both `@ManyToOne` associations
    are `LAZY`. Empty lists never touched a proxy, so every integration test
    stayed green until the first real e2e experiment queued two runs.
    `ModelRunRepository` now declares `@EntityGraph` on
    `findByExperimentIdOrderByIdAsc` and an overridden `findById`, so the list,
    single-run and lifecycle reads all fetch their associations up front.
  - Launched runs stalled in `QUEUED` forever: `RunService.launch` handed the
    run to the execution scheduler from *inside* its own transaction, so the
    orchestrator's separate connection raced the commit, found no row, logged
    "run N no longer exists; skipping execution" and returned. `retry` and
    `completeManual` submitted the same way; all three now defer submission to
    an `afterCommit` synchronization (with a fallback when no transaction is
    active), and a scheduler that refuses the run marks it failed after the
    commit. Pinned by `RunServiceTest`, which drives the commit hooks
    directly and asserts nothing was submitted before them.
  - Manual runs deleted their own worktree while waiting for the operator:
    `RunOrchestrator.execute`'s `finally` removed the worktree on *every*
    exit path, including the one that hands control to the human — so the
    tree the operator was told to edit ("Worktree: /work/run-1") vanished
    seconds later and marking the run complete always failed with "the
    worktree ... is missing". The waiting path now hands off instead of
    cleaning up (worktree and SSE listeners survive; validation's own
    `finally` removes the tree once the run is terminal), pinned by
    `RunOrchestratorManualHandoffTest`, which fails against the pre-fix
    code.

## Test results
- `mvn test` passes: **125 tests, 0 failures, 0 errors** (verified stable across
  consecutive runs; no Docker required).
  - `DiffAnalyzerTest` — 17
  - `ComparisonServiceTest` — 16 (scoring and every no-winner guard)
  - `TestOutputParserTest` — 13
  - `CommandSplitterTest` — 15 (security boundary: no shell interpretation)
  - `GitWorktreeServiceTest` — 14 (real temporary Git repositories)
  - `ProcessExecutorTest` - 15 (real child processes: timeout, cancellation,
    output cap, environment isolation, argv fidelity, no null env values)
  - `RepositoryValidatorTest` — 13 (path traversal and allow-list refusals)
  - `ExperimentServiceTest` — 6 (configuration reconciliation on update,
    run-before-experiment ordering on delete)
  - `OpenAiCompatibleProviderTest` — 7
  - `OpenCodeProviderEventParsingTest` — 4
- `mvn verify -Pintegration` passes: **148 tests, 0 failures, 0 errors**
  (125 unit + 23 integration; requires Docker for Testcontainers).
  - `ApiIntegrationTest` - 23 (real HTTP against a real PostgreSQL container:
    envelope and error codes for every failure mode, allow-list refusals,
    pagination limits, report/comparison guards, export filenames, 415
    media-type refusal, run reads with runs present, health and OpenAPI)
  - `RunServiceTest` - 3 (launch/retry submission is deferred to after the
    transaction commits, a refused submission fails the run)
  - `RunOrchestratorManualHandoffTest` - 2 (a run waiting for its operator
    keeps its worktree and log listeners; terminal runs still clean up —
    verified to fail against the pre-fix code)
- Fixture verified by direct execution: tests exit 1 on the seeded bug
  (6 tests, 1 failure), build exits 0, lint exits 0 with 2 warnings.

## Remaining tasks
See `IMPLEMENTATION_PLAN.md` milestones M1–M7.
