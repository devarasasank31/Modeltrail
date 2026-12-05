# ModelTrial — Implementation Plan

This document tracks milestones, dependencies and acceptance criteria for the
ModelTrial MVP. Progress is mirrored in [`PROJECT_STATUS.md`](./PROJECT_STATUS.md).

## Milestones

### M1 — Repository foundation
- Monorepo layout (`apps/web`, `services/api`, `packages/shared-types`, `infrastructure`, `docs`, `scripts`, `.github/workflows`).
- Environment configuration via `.env.example`.
- Docker Compose with PostgreSQL + health checks.
- Flyway migrations.
- GitHub Actions baseline.

**Acceptance:** `docker compose up -d db` starts PostgreSQL with a persistent
volume; migrations apply on first backend boot; CI workflow file is valid.

### M2 — Backend foundation
- Global exception handling, consistent API response envelope, health endpoints.
- `Experiment` entity + repository + service + REST API.
- Bean Validation, pagination and filtering.

**Acceptance:** create/read/update/delete/duplicate an experiment through the
REST API; validation errors return structured field errors; list endpoints
paginate.

### M3 — Provider system
- `ModelProvider` abstraction with capability reporting.
- Configuration validation (no secrets echoed).
- Manual provider, OpenAI-compatible provider, OpenCode adapter with
  capability detection.

**Acceptance:** `GET /api/providers` lists providers; `POST /api/providers/validate`
reports validity without leaking credentials; OpenCode detection reflects the
real installed CLI.

### M4 — Execution engine
- Repository validation, baseline commit capture.
- Isolated Git worktree creation and cleanup.
- Process execution with timeouts, cancellation, output caps.
- Run orchestration, log capture, status persistence, restart recovery.

**Acceptance:** two model runs for one experiment start from the same commit in
separate worktrees; a timeout produces `TIMED_OUT`; cancel produces `CANCELLED`;
logs stream live.

### M5 — Evaluation
- Git diff collection and per-file statistics.
- Test output parsing (JUnit XML, Maven, Gradle, Jest/Vitest).
- Build/lint result collection, benchmark metric persistence.
- Comparison calculations with explicit missing-data handling.

**Acceptance:** a fixture-repo run yields real file counts, insertions,
deletions, test counts and build outcome; comparison marks unavailable metrics
as unavailable.

### M6 — Frontend
- Dashboard, experiment wizard, history, live execution, log viewer,
  run detail, diff viewer, comparison, reports/export, provider settings,
  responsive layout, dark/light theme.

**Acceptance:** every screen renders real persisted data; loading, empty and
error states are covered by tests.

### M7 — Quality and delivery
- Backend integration tests, frontend unit tests, Playwright e2e.
- Documentation, Docker verification, security review, GitHub push.

**Acceptance:** test suites pass; production builds succeed; docs match
implementation.

## Dependencies

| Milestone | Depends on |
|-----------|-----------|
| M2 | M1 |
| M3 | M2 |
| M4 | M2, M3 |
| M5 | M4 |
| M6 | M2, M3, M4, M5 |
| M7 | all |

## Out of scope for MVP

- Multi-tenant auth and RBAC (single trusted local user).
- Docker-based process sandboxing (interface is provided, implementation is future work).
- Automatic publishing/pushing of generated code.
