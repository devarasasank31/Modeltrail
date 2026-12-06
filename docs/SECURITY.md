# Security

## Read this first

**ModelTrial executes code. That is its function.** It runs build, test and lint
commands from a repository, and it runs whatever an AI model writes into that
repository. Anyone who can reach the API can cause code to run on the host.

This release therefore has three hard rules:

1. The API **binds to loopback only** (`127.0.0.1:8080`) by default.
2. There is **no authentication** in this release — do not expose the API to a
   network you do not control.
3. Repositories the engine may touch are restricted to an **allow-listed root**.

If you need to expose ModelTrial, put an authenticating reverse proxy in front
of it and change `MODELTRIAL_BIND_ADDRESS` deliberately, not by accident.

---

## Threat model

### Assets

| Asset | Why it matters |
|-------|----------------|
| Host filesystem | Reading or deleting files outside the repository |
| Host processes | Running arbitrary commands with the server's privileges |
| Database | Corrupting benchmark results |
| Provider credentials | API keys are directly valuable |
| Benchmark integrity | A tampered result is worse than no result |

### Adversaries

| Adversary | Capability assumed |
|-----------|-------------------|
| **Malicious repository** | Controls the contents of a repository added as an experiment, including build scripts |
| **Malicious model output** | Controls the code an automated provider writes into the worktree |
| **Local network peer** | Can reach ports on this machine |
| **Malicious API client** | Can send arbitrary HTTP requests to the API |
| **Log reader** | Can read stored run logs and reports |

An attacker who already has a shell on the machine is out of scope: they can
already do everything ModelTrial can.

---

## Mitigations

### 1. Repository path allow-listing

`RepositoryValidator` is the primary defence against arbitrary file access. A
path is accepted only if **all** of these hold:

- it is absolute (a relative path is refused);
- it exists and is a directory;
- it contains a `.git` directory (so a random system directory cannot be used);
- after `normalize()` it still resolves inside one of
  `MODELTRIAL_ALLOWED_REPO_ROOTS`.

Normalisation happens **before** the containment check, so `..` traversal is
neutralised rather than detected. Containment uses `Path.startsWith`, not string
prefix comparison — `/allowed-extra` is not inside `/allowed`, and
`/work-evil` is not inside `/work`.

An empty allow-list rejects everything and names the setting to fix, so a
misconfigured deployment fails closed with an actionable message.

### 2. No shell, ever

`ProcessExecutor` runs commands through `ProcessBuilder` with an explicit
argument array. There is no `sh -c`, no `cmd.exe /c`.

`CommandSplitter` exists only to turn a configured command *string* into that
array, and it handles quoting for grouping alone:

| Input | Result |
|-------|--------|
| `run --x ; rm -rf /` | `["run", "--x", ";", "rm", "-rf", "/"]` — five literal arguments |
| `grep "a\|b" file` | `["grep", "a\|b", "file"]` — the pipe is inside data |
| `echo "unterminated` | `IllegalArgumentException` — never guessed |

Shell-only constructs (`&&`, `>`, backticks, `$()`) are *detected* and reported
so an operator can see that their command will not do what they expect, but they
are never interpreted.

A test asserts this end to end by passing metacharacters to `node` and reading
back `process.argv`: whatever the program prints is exactly what the executor
handed over.

### 3. Process isolation and containment

| Control | Behaviour |
|---------|-----------|
| **Environment** | The child environment is cleared, then allow-listed variables are added (`PATH`, `SYSTEMROOT`, `COMSPEC`). Host variables such as `MAVEN_OPTS` do not leak — asserted by a test. |
| **Working directory** | Always a worktree under `MODELTRIAL_WORK_ROOT`. |
| **Timeout** | Per-run and per-command deadlines; expiry tree-kills the child and its descendants. |
| **Output cap** | Captured output is truncated at `MODELTRIAL_MAX_OUTPUT_BYTES` and flagged as truncated, so a chatty child cannot exhaust memory. |
| **Concurrency cap** | `MODELTRIAL_MAX_CONCURRENT_RUNS` bounds parallel work. |
| **Privilege** | The container runs as a non-root system user (`modeltrial`) precisely because it executes untrusted code. |

### 4. Worktree isolation

Runs happen in `git worktree add --detach`, never in the repository's own
working copy. Consequences:

- the user's current branch, index and uncommitted changes are untouched;
- each model starts from an identical detached commit;
- no branch is created or moved in the user's repository;
- `git worktree prune` runs before re-creating a worktree so stale metadata
  cannot corrupt a retry.

Cleanup refuses any path that does not resolve inside the work root, so a
crafted `worktreePath` cannot be used to delete arbitrary directories.

### 5. Credential handling

| Rule | How it is enforced |
|------|--------------------|
| No secret in the repository | `.env` is git-ignored; `.env.example` documents variable **names** only |
| No secret in the API | Provider configuration stores the *name* of an environment variable, not its value |
| No secret in responses | `/api/providers/validate` returns a masked configuration by construction |
| No secret in logs | Error handling logs a structured map that excludes environment values and connection strings |
| No secret in the database | Credential references are configuration; values are resolved at execution time from the server process environment |

### 6. Browser-facing controls

| Control | Value |
|---------|-------|
| CORS | Explicit allow-list from `MODELTRIAL_CORS_ORIGINS`; `*` is never used |
| CSRF | Disabled — the API is stateless and token-free, so there is no session to forge; this is documented rather than left implicit |
| Cookies | None issued; no session, no ambient authority |
| Clickjacking | Not applicable to a JSON API; the SPA sets no privileged cookies |
| Error details | `include-message: never`, `include-stacktrace: never` — no stack traces or internals in responses |

### 7. Data-at-rest and transport

- The database port is **not published** to the host in `docker-compose.yml`;
  only the API container reaches PostgreSQL over the internal network.
- The API port binds to `127.0.0.1`, so nothing off-machine can reach it.
- ModelTrial does not terminate TLS. If you deploy it beyond localhost, put it
  behind a TLS-terminating proxy.

---

## Known limitations

These are stated plainly rather than glossed over:

1. **No authentication or authorisation.** Any client that can reach the API has
   full control over experiments and can trigger code execution. Mitigation:
   loopback binding, or a reverse proxy with auth.
2. **The mounted repository root is read-write.** `git worktree add` writes
   metadata into `<repo>/.git/worktrees/`, so a read-only mount breaks worktree
   creation. The engine never writes to tracked files, but a malicious *model*
   could modify files inside its own worktree — that is the point of the
   exercise, and it is contained there.
3. **Worktrees share the repository's object store.** A run cannot corrupt the
   user's branches, but a pathological repository could still affect performance.
4. **Manual provider trusts the human.** A run marked complete by a person is
   recorded as completed with whatever that person did; ModelTrial cannot verify
   work it did not observe beyond running the validation commands afterwards.
5. **Output is retained.** Raw test output and logs are stored for later
   inspection and may contain whatever the executed code printed. Treat the
   database as sensitive if the repository is.

---

## Reporting a vulnerability

Open a private security advisory on the repository, or email the maintainers.
Please include the version, the configuration, and reproduction steps. Do not
open a public issue for an undisclosed vulnerability.
