# ModelTrial — Project Status

Last updated: 2026-12-05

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

### In progress
- Provider system (abstraction, manual / OpenAI-compatible / OpenCode adapters).
- Execution engine (worktrees, process execution, orchestration).
- Evaluation engine (diff, test parsing, metrics, comparison).
- Frontend application.
- Docker Compose and CI.

### Not started
- Reports and export.
- End-to-end tests.

### Blocked / limitations
- Docker Desktop must be running for Testcontainers integration tests and for
  `docker compose up`. Unit tests do not require Docker.
- No paid AI API key is required or used by the standard test suite.

## Known issues
- None recorded yet.

## Test results
- `mvn compile` passes.
- Unit/integration test results are recorded here as they land.

## Remaining tasks
See `IMPLEMENTATION_PLAN.md` milestones M1–M7.
