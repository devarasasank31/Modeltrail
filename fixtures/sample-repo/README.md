# ModelTrial fixture repository

A tiny, dependency-free JavaScript project used as the benchmark subject for
ModelTrial's integration and end-to-end tests.

## Why it exists

The test suite must run without network access and without a paid AI API. This
fixture provides:

- `npm test` → `node test/run-tests.js`, which runs **real assertions** and emits
  both JUnit XML (`reports/TEST-fixture.xml`) and a Maven-style summary line, so
  ModelTrial's test parsers are exercised against genuine output.
- `npm run build` → verifies the module loads and exports its API.
- `npm run lint` → performs real static checks (tabs, `==`, `var`, line length)
  and prints one finding per line plus an ESLint-style summary.

## The deliberate bug

`src/calc.js` implements `add(a, b)` as `a + b`, which concatenates when either
operand is a numeric string:

```js
add('2', '3')  // returns "23", but must return 5
```

The test suite asserts the **correct** behaviour, so the fixture starts red. The
benchmark task given to each model is to fix it. A correct fix turns the suite
green, which is exactly the evidence ModelTrial records.

## Files

| Path | Purpose |
|---|---|
| `src/calc.js` | Subject under test; contains the seeded bug |
| `test/run-tests.js` | Test runner; JUnit XML + Maven summary output |
| `build.js` | Build step; verifies exports |
| `lint.js` | Lint step; emits countable findings |
| `package.json` | Scripts wired to the three commands above |

This directory is copied to a temporary location by the tests; it is never
executed in place, so the repository you are reading stays untouched.
