# API reference

Base URL: `http://127.0.0.1:8080` (loopback by default).

Every response uses the same envelope. There are no bare payloads and no bare
error bodies.

```jsonc
// success
{ "success": true, "data": …, "meta": { "timestamp": "…", "page": { … } } }

// failure
{
  "success": false,
  "error": {
    "code": "VALIDATION_FAILED",
    "message": "Field 'name' is required.",
    "path": "/api/experiments",
    "fieldErrors": [ { "field": "name", "message": "Field 'name' is required." } ]
  }
}
```

Interactive documentation is served at `/swagger-ui.html` and the OpenAPI
document at `/api-docs`.

---

## Status codes

| Code | Meaning |
|------|---------|
| `200` | Success |
| `201` | Created (includes a `Location` header) |
| `204` | Deleted — no body |
| `400` | Validation failure, malformed request, or an operation the engine refuses (for example a comparison with no runs) |
| `403` | The requested repository is outside the allow-listed roots |
| `404` | Resource does not exist |
| `405` | The HTTP method is not supported on this endpoint |
| `409` | Conflicting state (for example launching a non-draft experiment) |
| `415` | The request's `Content-Type` is not one this endpoint consumes |
| `500` | Unexpected server error — reported without a stack trace |

### Error codes

`error.code` is stable and safe to branch on; `error.message` is for humans and
may change.

| Code | Status | Raised when |
|------|--------|-------------|
| `VALIDATION_FAILED` | 400 | Bean validation rejected the request; `fieldErrors` names each field |
| `BAD_REQUEST` | 400 | The controller refused the request (missing required field, no model configuration selected) |
| `MALFORMED_REQUEST` | 400 | The body could not be parsed, or a query/path parameter could not be converted |
| `FORBIDDEN` | 403 | Repository path failed validation or fell outside the allow-list |
| `NOT_FOUND` | 404 | No such experiment, run or report |
| `METHOD_NOT_ALLOWED` | 405 | Unsupported HTTP method |
| `CONFLICT` | 409 | Duplicate experiment name, or an operation the current status forbids |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | The request's `Content-Type` is not consumed by this endpoint |
| `INTERNAL_ERROR` | 500 | Unexpected failure; the cause is logged server-side only |

`UNEXPECTED_RESPONSE`, `UNKNOWN_ERROR` and `DOWNLOAD_FAILED` are produced by the
frontend client, not the API, when a response cannot be interpreted as an
envelope.

---

## Health

### `GET /api/health`

Used by the Docker health check and the frontend status pill.

```json
{
  "success": true,
  "data": {
    "status": "UP",
    "timestamp": "2026-12-05T19:20:00Z",
    "version": "0.1.0-SNAPSHOT",
    "database": "UP",
    "allowedRepositoryRoots": 1,
    "maxConcurrentRuns": 2
  }
}
```

Reports non-sensitive facts only: never connection strings, environment values
or filesystem paths.

---

## Dashboard

### `GET /api/dashboard/stats`

Aggregates computed from persisted data only — the frontend never sums raw
runs, so dashboard figures and report figures always agree.

```jsonc
{
  "totalExperiments": 3,
  "completedExperiments": 2,
  "runningExperiments": 0,
  "totalRuns": 6,
  "successfulRuns": 4,
  "failedRuns": 2,
  "averageTestPassRate": 0.83,        // null when no run parsed test output
  "testPassRateSampleSize": 4,
  "averageDurationMs": 12400,         // null when nothing completed
  "durationSampleSize": 4,
  "topModels": [ { "provider": "opencode", "modelIdentifier": "…", "displayName": "…", "runCount": 3 } ],
  "recentExperiments": [ … ],
  "latestResults": [ … ]
}
```

---

## Experiments

### `GET /api/experiments`

List with server-side filtering. `meta.page` carries the totals.

| Query | Type | Notes |
|-------|------|-------|
| `search` | string | Matches name and task title |
| `status` | enum | `DRAFT`, `RUNNING`, `COMPLETED`, `FAILED`, `ARCHIVED` |
| `from` / `to` | ISO-8601 instant | Created-at range |
| `page` | int | Zero-based, default `0` |
| `size` | int | Default `20`, clamped to `100` |

Returns `ExperimentSummary[]`: id, name, task title, status, repository path,
model count, run count, completed run count and timestamps.

### `POST /api/experiments`

Creates an experiment. Returns `201` with a `Location` header.

```jsonc
{
  "name": "Fix calculator rounding",
  "description": "Optional",
  "taskTitle": "Make add() round to two decimals",
  "taskDescription": "The test suite fails. Fix the implementation without changing the tests.",
  "repositoryPath": "/repos/sample-repo",
  "baseBranch": "HEAD",
  "baseCommit": null,                  // pin a commit for an identical start
  "testCommand": "node test/run-tests.js",
  "buildCommand": "node build.js",
  "lintCommand": "node lint.js",
  "customValidationCommand": null,
  "maxExecutionTimeMs": 900000,
  "maxOutputBytes": 5242880,
  "executionConsent": true,
  "modelConfigurations": [
    { "provider": "manual", "modelIdentifier": "human-baseline", "displayName": "Human" }
  ]
}
```

Required: `name`, `taskTitle`, `repositoryPath`, at least one model
configuration, and `executionConsent: true`. Blank optional fields are stored as
`null`, never as an empty string.

### `GET /api/experiments/{id}`

Full `ExperimentResponse`: configuration, model list, per-run summaries and
`runCount`.

### `PUT /api/experiments/{id}`

Same body as create. Replaces the model configuration list wholesale.

### `DELETE /api/experiments/{id}`

`204` on success. Removes the experiment and its runs.

### `POST /api/experiments/{id}/duplicate`

Optional `?name=`. Returns `201` with the copy's `Location`.

---

## Runs

### `POST /api/experiments/{id}/runs`

Queues one run per configured model and returns `RunDetail[]`.

### `GET /api/experiments/{id}/runs`

All runs for an experiment, oldest first.

### `GET /api/runs/{id}`

```jsonc
{
  "id": 12,
  "experimentId": 3,
  "experimentName": "Fix calculator rounding",
  "provider": "opencode",
  "modelIdentifier": "anthropic/claude-sonnet-4",
  "displayName": "Claude Sonnet 4",
  "status": "COMPLETED",
  "attempt": 1,
  "baselineCommit": "1f2e3d…",
  "resultCommit": "9a8b7c…",
  "durationMs": 41200,
  "exitCode": 0,
  "cancelRequested": false,
  "tests":   { "totalTests": 6, "passedTests": 5, "failedTests": 1, "passRate": 0.833, "parserStatus": "PARSED" },
  "build":   { "success": true, "exitCode": 0, "lintFindings": 2 },
  "changes": [ { "filePath": "src/calc.js", "changeType": "MODIFIED", "additions": 4, "deletions": 1, "category": "SOURCE" } ],
  "metrics": [ { "metricName": "test_pass_rate", "metricValue": 0.833, "availability": "AVAILABLE", "evidenceSource": "test-parser" } ]
}
```

`status` is one of `PENDING`, `QUEUED`, `PREPARING`, `RUNNING`, `VALIDATING`,
`COMPLETED`, `FAILED`, `TIMED_OUT`, `CANCELLED`. The last four are terminal.

### `POST /api/runs/{id}/cancel`

Requests cancellation. Returns the updated run; `cancelRequested` becomes
`true` immediately and the status settles to `CANCELLED` once the child process
is gone.

### `POST /api/runs/{id}/retry`

Creates a **new attempt** for the same model configuration. The failed run is
left intact as history.

### `POST /api/runs/{id}/complete`

Body: `{ "notes": "…" }`. For a manual-provider run, records that a human
finished the task and moves the run to a terminal state.

### `GET /api/runs/{id}/logs`

| Query | Type | Notes |
|-------|------|-------|
| `stream` | enum | `SYSTEM`, `STDOUT`, `STDERR`, `VALIDATION_OUT`, `VALIDATION_ERR` |
| `search` | string | Case-insensitive substring match |
| `page` / `size` | int | Default `0` / `200`, `size` clamped to `500` |

```jsonc
{
  "data": {
    "lines": [ { "id": 91, "seq": 12, "stream": "STDOUT", "message": "…", "timestamp": "…" } ],
    "total": 340, "page": 0, "size": 200
  }
}
```

### `GET /api/runs/{id}/logs/stream` (Server-Sent Events)

| Query | Default | Notes |
|-------|---------|-------|
| `sinceSeq` | `0` | Replays only lines after this sequence, so reconnects never duplicate |
| `stream` | — | Optional stream filter |
| `search` | — | Optional substring filter |

Two named events:

```
event: status
data: {"runId":12,"status":"RUNNING","terminal":false}

event: log
id: 13
data: {"runId":12,"seq":13,"stream":"STDOUT","message":"…","timestamp":"…"}
```

A `status` frame with `terminal: true` is followed by the server closing the
stream, so the client stops reconnecting.

### `GET /api/runs/{id}/diff`

```jsonc
{
  "runId": 12,
  "baselineCommit": "1f2e3d…",
  "unifiedDiff": "diff --git a/src/calc.js …",
  "changes": [ … ],
  "available": true,
  "reason": null
}
```

When `available` is `false`, `reason` explains why — a cleaned-up worktree, a
run that never reached a baseline, or a diff that could not be computed. The
per-file `changes` remain available even then.

### `GET /api/runs/{id}/logs/raw-test-output`

On-demand only; never loaded by list queries.

```jsonc
{ "available": true, "truncated": false, "parserStatus": "PARSED", "output": "…" }
```

---

## Comparison

### `GET /api/experiments/{id}/comparison`

Optional `?run=1&run=2` (or `?run=1,2`) restricts the comparison to specific
runs; by default the latest attempt per model is selected.

```jsonc
{
  "experimentId": 3,
  "experimentName": "Fix calculator rounding",
  "models": [
    {
      "runId": 12, "displayName": "Claude Sonnet 4", "status": "COMPLETED",
      "attempt": 1, "score": 78.5, "rank": 1,
      "scoreNotes": ["tests 40/40", "build passed", …]
    }
  ],
  "metrics": [
    {
      "metric": "test_pass_rate", "label": "Test pass rate", "unit": "ratio",
      "direction": "higher", "comparable": true, "exclusionReason": null,
      "values": { "12": { "value": 0.833, "availability": "AVAILABLE", "display": "83.3%" } },
      "winners": [12]
    }
  ],
  "verdict": { "declared": true, "runId": 12, "displayName": "…", "reason": "…", "marginPercent": 12.4 },
  "limitations": [ "…", "…" ]
}
```

`direction` is `higher` or `lower`. `comparable: false` always carries an
`exclusionReason`, and a metric value that was never measured renders as
`"Not available"` with `value: null` — not `0`.

`verdict.declared: false` means the engine refused to name a winner; `reason`
says why (too few completed runs, too few comparable metrics, a tie, or a margin
under 1%).

---

## Reports

### `GET /api/experiments/{id}/report`

The full report as JSON: experiment summary, per-run evidence, the comparison
and an explicit `limitations` array.

### `GET /api/experiments/{id}/report/markdown`

Served as a file download. The filename is the experiment name sanitised to
`[A-Za-z0-9._-]`, with `-report.md` appended.

### `GET /api/experiments/{id}/report/json`

Same sanitisation with `-report.json`, pretty-printed.

---

## Providers

### `GET /api/providers`

```jsonc
[
  {
    "provider": "opencode",
    "displayName": "OpenCode CLI",
    "automated": true,
    "producesCodeChanges": true,
    "reportsTokenUsage": true,
    "reportsCost": true,
    "supportsLiveOutput": true,
    "notes": ["Requires an authenticated `opencode` session."]
  }
]
```

### `POST /api/providers/validate`

```jsonc
// request
{ "provider": "openai-compatible", "configuration": { "apiKeyEnvVar": "OPENAI_API_KEY" } }

// response
{
  "provider": "openai-compatible",
  "valid": false,
  "problems": ["Environment variable OPENAI_API_KEY is not set on the server."],
  "maskedConfiguration": { "apiKeyEnvVar": "OPENAI_API_KEY" }
}
```

Send configuration **references** — the name of an environment variable, a model
identifier — never a secret. The response is masked by construction: there is no
field through which a credential can be echoed back.
