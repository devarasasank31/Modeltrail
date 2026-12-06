# Benchmark methodology

This document defines what ModelTrial measures, how it scores a run, and the
conditions under which it **refuses** to declare a winner. The last part matters
most: a benchmark that always produces a ranking is not measuring anything.

---

## Principles

1. **Evidence over assertion.** A model saying "done" is not evidence. Passing
   tests is.
2. **Identical starting conditions.** Every model begins from the same detached
   commit in its own worktree.
3. **Missing is not zero.** An unmeasured metric is recorded as unavailable with
   a reason, never as `0`.
4. **Refuse when unsure.** Thin evidence produces "no winner", not a coin flip.
5. **Show the working.** Every score carries notes explaining each contribution.

---

## 1. What is measured

### 1.1 Correctness

| Metric | Source | Direction |
|--------|--------|-----------|
| `test_pass_rate` | Parsed test output | higher |
| `total_tests` | Parsed test output | — (context) |
| `failed_tests` | Parsed test output | lower |
| `build_success` | Build exit code | higher |
| `lint_findings` | Lint output | lower |

Test output is parsed from JUnit XML, Maven, Gradle or Jest formats. If the
output cannot be interpreted the parser status is `UNPARSED` and the metric is
**unavailable**, not zero — a run whose tests could not be read must not be
penalised as if every test failed, nor credited as if none did.

### 1.2 Scope of change

| Metric | Source | Direction |
|--------|--------|-----------|
| `files_changed` | `git diff --numstat` | lower |
| `insertions` | `git diff --numstat` | lower |
| `deletions` | `git diff --numstat` | lower |
| `diff_size` | insertions + deletions | lower |

Smaller is better *for equal correctness*. A tiny diff that fails the tests
scores below a larger diff that passes them — correctness is weighted first.

Files are categorised so that deleting tests cannot masquerade as a tidy change:
`SOURCE`, `TEST`, `DOCS`, `CONFIG`, `BUILD`, `OTHER`.

### 1.3 Efficiency

| Metric | Source | Direction |
|--------|--------|-----------|
| `duration_ms` | Engine timing | lower |
| `input_tokens` | Provider report | lower |
| `output_tokens` | Provider report | lower |
| `estimated_cost_usd` | Provider report | lower |

Token and cost metrics exist only if the provider reports them
(`ProviderCapabilities.reportsTokenUsage` / `reportsCost`). For the manual
provider they are **unavailable with a reason**, which excludes them from that
comparison rather than penalising the human for not being an API.

### 1.4 Completion

Whether the run reached a terminal `COMPLETED` status at all. A run that failed,
timed out or was cancelled earns no completion credit regardless of how good its
partial output looked.

---

## 2. Composite score

```
score = 0.40 · tests_pass
      + 0.20 · build_pass
      + 0.20 · completion
      + 0.10 · lint_clean
      + 0.10 · efficiency
```

Each component is normalised to `0..1` before weighting; the score is reported on
a `0..100` scale.

| Choice | Rationale |
|--------|-----------|
| Tests dominate at 40% | Correctness is the point of the task |
| Build counts 20% separately | A change that does not compile has not solved anything |
| Completion 20% | Finishing is not optional, but a fast failure is not a tie with a slow success |
| Lint 10% | Style is worth something but must never decide a contest |
| Efficiency 10% | Breaks ties between equally correct runs |

Every model's `scoreNotes` lists each contribution, so a reader can reconstruct
the number rather than trusting it.

### Normalisation

Metrics are normalised **across the runs being compared**, not against a
historical corpus. This keeps a comparison self-contained: adding a fifth model
does not change what the first four scored on their own terms.

A metric that has the same value for every candidate contributes nothing and is
marked not comparable, with the reason surfaced.

---

## 3. Winner rules

`ComparisonService` declares a winner only if **all** of these hold:

| # | Condition | Reason |
|---|-----------|--------|
| 1 | At least **two runs** reached `COMPLETED` | One run is a result, not a comparison |
| 2 | At least **three metrics** are comparable across the candidates | Otherwise the ranking rests on too little evidence |
| 3 | The top two scores differ by more than **1%** | A sub-1% gap is noise on a single run |
| 4 | The top two are **not tied** | A tie is reported as a tie |

If any condition fails, `verdict.declared` is `false` and `verdict.reason` says
which one. The report renders that reason verbatim.

Additional rules:

- **Failed runs never earn completion credit** and cannot win on their own.
- **Latest attempt per model** is the default selection, so a retry supersedes a
  failure rather than being compared against it. Explicit `?run=` parameters
  override this for deliberate head-to-heads.
- **A metric missing from any candidate is excluded** from the whole comparison,
  with `exclusionReason` naming the problem. Ranking a metric some runs did not
  report would reward the absence of data.

---

## 4. Comparability

A metric row is `comparable` only when:

1. every selected run reported it as `AVAILABLE`, and
2. it has at least two distinct values across those runs.

Otherwise:

```jsonc
{
  "metric": "estimated_cost_usd",
  "comparable": false,
  "exclusionReason": "Not reported for every run.",
  "values": { "20": { "value": null, "display": "Not available" } },
  "winners": []
}
```

`value: null` with `display: "Not available"` is the correct rendering. Writing
`0` here would mean "cost nothing", which is a different claim entirely.

---

## 5. Running a fair benchmark

### Do

- **Pin the base commit.** `baseBranch: HEAD` moves; a SHA does not.
- **Make validation deterministic.** No network, no random seeds, no clocks.
- **Run each model more than once** if the task has any stochastic element, and
  compare attempts rather than a single sample.
- **Keep the task verifiable.** A task whose success cannot be checked by a
  command produces no evidence and therefore no honest score.
- **Record the environment.** The same host, the same toolchain, the same
  timeouts.

### Don't

- **Don't let models edit the tests.** The fixture's tests are the measuring
  instrument; a model that deletes them has not passed.
- **Don't compare across different repositories or base commits.**
- **Don't read a winner out of a run with `UNPARSED` test output** — fix the
  parser coverage first.
- **Don't treat `files_changed` as a quality score on its own.** It only
  breaks ties between equally correct runs.

### Sample size

One run per model is a demonstration, not a benchmark. ModelTrial reports what
it has: with fewer than two completed runs it will not name a winner at all, and
the report states how many runs underpin every figure.

---

## 6. What ModelTrial does not claim

- **It does not measure code quality beyond what the commands check.**
  Readability, design and maintainability are invisible unless a linter or test
  encodes them.
- **It does not verify that a model's reasoning was correct** — only its
  output.
- **It does not normalise for model cost tiers.** Cost is reported, not
  weighted into a value-for-money judgement.
- **It does not guarantee reproducibility of a model's own behaviour.** The
  environment is fixed; the model may not be.
- **Single-run differences of a few percent are noise.** The 1% guard exists
  because of this, but it is a floor, not a confidence interval.

---

## 7. Worked example

Two models, one task, six tests.

| | Model A | Model B |
|---|---:|---:|
| Tests | 6/6 (100%) | 4/6 (66.7%) |
| Build | pass | pass |
| Lint findings | 0 | 7 |
| Files changed | 2 | 9 |
| Duration | 31 s | 44 s |

```
tests_pass    A 1.00 · B 0.667
build_pass    A 1.00 · B 1.00
completion    A 1.00 · B 1.00
lint_clean    A 1.00 · B 0.30
efficiency    A 1.00 · B 0.60

A = 0.40 + 0.20 + 0.20 + 0.10 + 0.10 = 1.00 → 100.0
B = 0.267 + 0.20 + 0.20 + 0.03 + 0.06 = 0.757 →  75.7
```

Margin = 24.3%, above the 1% floor, both runs completed, more than three
comparable metrics → **winner declared**, with the reason and margin stated.

Had Model B also failed to build, or had only one run completed, the verdict
would instead read *"No winner declared"* with the corresponding explanation.
