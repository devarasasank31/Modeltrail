# Contributing

Thanks for helping improve ModelTrial. This document covers the workflow,
conventions and checks that keep the repository honest.

---

## Development setup

```bash
# Backend — needs Java 21, Maven 3.9, and PostgreSQL for anything persistent
cd services/api
mvn test "-DskipTests=false" "-Dmaven.test.skip=false"

# Frontend — needs Node 20+
cd apps/web
npm install
npm run dev            # http://localhost:5173, proxies /api to :8080

# Full stack
cp .env.example .env
docker compose up --build
```

> The explicit `-DskipTests=false -Dmaven.test.skip=false` flags are not
> ceremony: an inherited `-DskipTests` would otherwise skip the suite silently
> and report success. CI passes them for the same reason.

---

## Workflow

The repository follows a continuous milestone loop:

1. **Implement** one coherent change.
2. **Verify** it — run the relevant tests, and a build.
3. **Update** `PROJECT_STATUS.md` so the file always reflects reality.
4. **Commit** with a message that says *why*, not just *what*.
5. **Push** immediately, so remote `main` never lags the local history.

### Commit messages

```
<type>(<scope>): <imperative summary, ≤ 72 chars>

<body: why the change was needed, what was found, how it was verified>
```

Types used here: `feat`, `fix`, `test`, `docs`, `refactor`, `chore`, `ci`.

Good:

```
fix(execution): drain process output before closing streams

Closing the reader pipes before joining the pump threads could discard
bytes still buffered in the pipe, silently losing output. Found by
ProcessExecutorTest.streamsLinesToCallback, which failed intermittently.
Now joins first and force-closes only as a fallback.
```

Bad:

```
fixed bug
updates
wip
```

Write the message to a file and use `git commit -F <file>` if the shell mangles
quotes or `$( )`.

---

## Testing

### Backend

| Suite | Command | Needs Docker? |
|-------|---------|---------------|
| Unit | `mvn test "-DskipTests=false" "-Dmaven.test.skip=false"` | no |
| Integration | `mvn verify -Pintegration "-DskipTests=false" "-Dmaven.test.skip=false"` | yes (Testcontainers) |

Unit tests must not require Docker, network access beyond Maven Central, or a
paid AI API key. They must never modify the ModelTrial repository itself —
create fixtures under `@TempDir` instead.

Tests are expected to fail when the code is wrong. Several bugs in this project
were found by tests written to pin down a promise the code was not keeping:

| Test | Bug it caught |
|------|---------------|
| `ProcessExecutorTest.streamsLinesToCallback` | Output lost by closing streams before joining readers |
| `GitWorktreeServiceTest.recreatingWorktreeReplacesOld` | Stale `.git/worktrees/` metadata broke re-creation |
| `GitWorktreeServiceTest.rejectsUnknownCommit` | Generic `GIT_ERROR` instead of a specific message |
| `TestOutputParserTest` (multi-suite) | `Matcher.find(int)` reset position, looping forever |
| `RepositoryValidatorTest.sharedPrefixSiblingIsRejected` | String-prefix allow-listing would have accepted a sibling directory |

When you fix a bug, add the test that would have caught it.

### Frontend

```bash
cd apps/web
npm run typecheck      # tsc --noEmit, strict mode
npm run build          # typecheck + production bundle
```

TypeScript runs with `strict`, `noUnusedLocals`, `noUnusedParameters` and
`noUncheckedIndexedAccess`. If you add a UI change, keep `src/api/types.ts` in
step with the Java records — that mirroring is what turns a server-side rename
into a compile error instead of a runtime `undefined`.

---

## Architecture guardrails

These are not style preferences; they are the load-bearing decisions.

1. **Never add a shell.** Commands go through `ProcessExecutor` as argv arrays.
   If you need pipes or redirection, add a feature to the engine — do not reach
   for `sh -c`.
2. **Never bypass `RepositoryValidator`.** Any new filesystem entry point must
   validate both the repository path and any worktree path it will clean up.
3. **Never write a credential to disk, a response or a log.** Configuration
   stores the *name* of an environment variable.
4. **Never render a missing metric as `0`.** Use `availability` and the
   `Not available` display string.
5. **Never declare a winner without satisfying every guard** in
   `ComparisonService`. If you add a metric, add its direction and its
   availability rules too.
6. **Terminal states are one-way.** Do not add a transition out of `COMPLETED`,
   `FAILED`, `TIMED_OUT` or `CANCELLED`.
7. **The API binds to loopback** and has no authentication. Changing either
   requires updating `docs/SECURITY.md` in the same commit.

---

## Adding a provider

Implement `ModelProvider`:

```java
public interface ModelProvider {
    String id();
    ProviderCapabilities capabilities();
    ProviderValidationResult validate(Map<String, String> configuration);
    ProviderExecutionResult execute(ProviderTask task, CancellationToken token);
}
```

Then:

1. Register it in `ProviderRegistry`.
2. Declare honest capabilities — `reportsTokenUsage: false` makes the comparison
   engine mark those metrics unavailable with a reason instead of guessing.
3. Add parsing tests for whatever event or response format it emits.
4. Document it in `README.md` and `docs/API.md`.

---

## Adding a metric

1. Record it in `RunOrchestrator` with `availability` and `evidenceSource`.
2. Give it a label, unit and direction in `ComparisonService`.
3. Decide its normalisation direction — getting this backwards inverts the
   ranking.
4. Add a test covering the available, unavailable and all-equal cases.
5. Document it in `docs/BENCHMARK_METHODOLOGY.md`.

---

## Pull requests

- One logical change per PR.
- Tests must pass locally before you push.
- Update `PROJECT_STATUS.md` in the same PR as the feature it describes.
- If a limitation is unavoidable, document it in `PROJECT_STATUS.md` under
  *Blocked / limitations* with a manual fallback. **Never describe a partial
  feature as complete.**
- Do not rewrite history on `main`, force-push, or delete branches that others
  may have fetched.

---

## Reporting bugs

Include:

- the commit hash (`git rev-parse --short HEAD`),
- what you ran and what you expected,
- the actual output, including any `statusDetail` or `errorMessage`,
- whether Docker was involved.

For a security issue, see the reporting instructions in
[SECURITY.md](SECURITY.md) instead of opening a public issue.
