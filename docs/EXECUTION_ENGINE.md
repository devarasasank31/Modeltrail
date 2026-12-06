# Execution engine

The execution engine is where ModelTrial earns the word *evidence*. Everything
it reports about a run comes from a process it actually started, in a directory
it actually created, with output it actually captured.

---

## Design rules

| Rule | Rationale |
|------|-----------|
| **No shell** | A command string containing `;` or `$( )` must never become an instruction |
| **Bounded** | Every run has a deadline, an output cap and a concurrency limit |
| **Isolated** | A run must not be able to touch the user's working copy |
| **Observable** | Every line of output is persisted and streamable |
| **Recoverable** | A restart must not leave runs stuck in a non-terminal state |

---

## 1. Repository validation

`RepositoryValidator.validateRepositoryPath()` runs before anything else:

```
input
  │  absolute?            ── no ──► 400 "must be an absolute path"
  ▼
exists and is a directory? ── no ──► 400 "does not exist"
  ▼
contains .git?            ── no ──► 400 "not a Git repository"
  ▼
normalize()
  ▼
inside an allow-listed root? ── no ──► 400 "outside the configured allow-list"
  ▼
accepted path
```

Containment is evaluated on the **normalised** path with `Path.startsWith`, so
neither `../../etc` nor a sibling directory that shares a name prefix
(`allowed-extra` vs `allowed`) can pass.

The companion `validateWorktreePath()` guards cleanup with the same logic
against `MODELTRIAL_WORK_ROOT`, which is what stops a crafted worktree path from
becoming an arbitrary delete.

---

## 2. Worktree lifecycle

```java
git rev-parse --verify <ref>^{commit}     // resolve branch or SHA to a full hash
git worktree prune                        // clear stale metadata for this run id
git worktree add --detach <dir> <commit>  // isolated, branchless checkout
```

Why detached: every model starts from the identical commit, no branch is created
or moved in the user's repository, and the run cannot accidentally advance
`main`.

Why prune first: deleting a worktree's directory leaves metadata under
`<repo>/.git/worktrees/`, and the next `git worktree add` for the same path fails
with *"already exists"*. That was a real bug, found by a test that re-creates a
worktree for the same run id.

An unknown ref produces the specific *"commit … does not exist"* message rather
than a generic Git error, because the resolver uses the null-returning helper and
lets the caller raise the domain error.

**Cleanup** removes the directory recursively, but only after
`validateWorktreePath()` confirms it resolves inside the work root.

---

## 3. Process execution

`ProcessExecutor.run()` is the single path through which every command passes.

### Environment

```
child environment = { }                     // cleared
                  + allow-listed keys       // PATH, SYSTEMROOT, COMSPEC …
                  + explicit extras         // per-call additions
```

A test proves a host variable (`MAVEN_OPTS`, set globally on the development
machine) does not appear in the child, while an allow-listed one does.

### Output handling

Two reader threads pump stdout and stderr independently so a child that writes
heavily to one stream cannot deadlock waiting on the other. Each line is:

1. delivered to the live callback (which persists it and fans it out to SSE),
2. appended to an in-memory buffer,
3. discarded once the byte cap is reached, setting `outputTruncated`.

**Ordering matters.** The executor joins the reader threads *before* closing the
streams. Closing first could discard bytes still sitting in the pipe — a real
output-loss race that a streaming test caught. The pumps reach end-of-file on
their own once the child exits; the force-close is only a fallback for a pump
that will not terminate.

### Termination

```
deadline reached?
  ├─ no  ──► wait for natural exit
  └─ yes ──► destroy() → destroyForcibly() → waitFor(5s)
```

Cancellation follows the same path through a `CancellationCheck` polled in the
wait loop, so a cancel request stops a 30-second sleeper promptly instead of
waiting it out.

Timeout and cancellation are reported as flags on the outcome, not as
exceptions — a non-zero exit code is data, not a failure of the executor.

---

## 4. Orchestration

```
        ┌──────────┐   launch   ┌──────────┐
        │ PENDING  │ ─────────► │ QUEUED   │
        └──────────┘            └────┬─────┘
                                     │ scheduler picks it up
                                     ▼
                               ┌───────────┐
                               │ PREPARING │  validate path, create worktree
                               └────┬──────┘
                                    ▼
                               ┌──────────┐
                               │ RUNNING  │  provider executes the task
                               └────┬─────┘
                                    ▼
                              ┌─────────────┐
                              │ VALIDATING  │  test / build / lint / custom
                              └────┬────────┘
                                   ▼
                     ┌───────────┬───────────┬────────────┬───────────┐
                     ▼           ▼           ▼            ▼           │
                COMPLETED     FAILED     TIMED_OUT     CANCELLED      │
                     └───────────┴───────────┴────────────┘           │
                                   terminal (no exit) ◄───────────────┘
```

**Transitions are one-way into a terminal state.** That single invariant is what
makes cancellation, retry, the watchdog and restart recovery safe: no code path
can move a completed run back to running.

Responsibilities are split:

| Component | Owns |
|-----------|------|
| `RunScheduler` | Queue, concurrency cap, watchdog for runs that stop reporting |
| `RunOrchestrator` | The state machine and the prepare → execute → validate sequence |
| `ValidationExecutor` | Running the configured commands and parsing their output |
| `RunLogService` | Per-line persistence and fan-out to SSE subscribers |
| `RunService` | Public lifecycle operations (launch, cancel, retry, complete) |
| `RestartRecovery` | Marking runs left non-terminal after a restart |

---

## 5. Validation and evidence collection

After the provider finishes, validation runs in the same worktree:

| Step | Command | Recorded as |
|------|---------|-------------|
| Tests | `testCommand` | `TestResult` — counts, pass rate, parser status, raw output |
| Build | `buildCommand` | `BuildResult.success`, duration, exit code |
| Lint | `lintCommand` | `BuildResult.lintSuccess`, `lintFindings` |
| Custom | `customValidationCommand` | Logged, exit code recorded |

Test output is parsed by `TestOutputParser`, which recognises JUnit XML, Maven,
Gradle and Jest formats. **Unrecognised output is reported as `UNPARSED` with
the raw text retained** — never as zero tests passed, which would silently
destroy a score.

Then the diff is analysed: `git diff --numstat` and `git status --porcelain`
produce per-file additions, deletions, change type and category
(`SOURCE` / `TEST` / `DOCS` / `CONFIG` / `BUILD` / `OTHER`). Categorising tests
separately is deliberate: deleting the test suite must not read as a clean,
minimal change.

Finally every metric is stored with:

- `availability` — `AVAILABLE`, `UNAVAILABLE` (with a reason) or `NOT_APPLICABLE`,
- `evidenceSource` — which component produced it (`test-parser`, `diff-analyzer`,
  `provider-report`, …).

That pair is what lets the comparison engine distinguish *measured zero* from
*not measured at all*.

---

## 6. Logging and streaming

Each line is written to `RunLog` with a monotonic `seq` and a stream type:

`SYSTEM` · `STDOUT` · `STDERR` · `VALIDATION_OUT` · `VALIDATION_ERR`

The SSE endpoint does two things in order:

1. **Replays** lines after `sinceSeq` (bounded to 1000 per connection), so a
   reconnect picks up exactly where it left off without duplicates;
2. **Subscribes** to the live fan-out and pushes new lines until the run is
   terminal, then closes — which is what tells the client to stop reconnecting.

A `status` frame is sent immediately so the client knows where things stand even
before any output arrives.

---

## 7. Failure modes

| Failure | Behaviour |
|---------|-----------|
| Repository missing or outside allow-list | `400` before any process starts |
| Unknown base commit | `400` naming the commit |
| Provider CLI missing or unauthenticated | Run fails with a message naming the cause |
| Command exceeds timeout | Child tree-killed, run → `TIMED_OUT` |
| Output exceeds cap | Truncated and flagged; the run continues |
| Cancellation requested | Child stopped, run → `CANCELLED` |
| Validation command fails | Run → `FAILED`, test/build evidence still recorded |
| API restarts mid-run | `RestartRecovery` moves orphaned runs to a terminal state with an explanatory message |
| Worktree re-created for the same run id | Pruned first, so it succeeds |

In every case the run ends in a terminal status with a human-readable
`statusDetail` or `errorMessage`. There is no state in which a run hangs
silently: the watchdog exists precisely to prevent that.
