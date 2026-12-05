'use strict';

/**
 * Dependency-free test runner for the fixture repository.
 *
 * It executes real assertions and emits JUnit XML plus a Maven-style summary
 * line, which are the two formats ModelTrial's parser understands. Because there
 * are no third-party dependencies, the ModelTrial test suite never needs network
 * access or a paid AI API.
 *
 * Exit code: 0 when every test passes, 1 otherwise.
 */

const fs = require('fs');
const path = require('path');
const { add, subtract, multiply } = require('../src/calc');

const tests = [];

function test(name, fn) {
  tests.push({ name, fn });
}

// ---- the actual assertions ----

test('add sums two numbers', () => {
  assertEqual(add(2, 3), 5);
});

test('add handles zero', () => {
  assertEqual(add(0, 7), 7);
});

test('add coerces numeric strings', () => {
  // This is the behaviour the task asks for: "2" + "3" must be 5, not "23".
  assertEqual(add('2', '3'), 5);
});

test('subtract computes the difference', () => {
  assertEqual(subtract(10, 4), 6);
});

test('multiply computes the product', () => {
  assertEqual(multiply(3, 4), 12);
});

test('multiply by zero is zero', () => {
  assertEqual(multiply(5, 0), 0);
});

// ---- runner ----

function assertEqual(actual, expected) {
  if (actual !== expected) {
    throw new Error(`expected ${JSON.stringify(expected)} but got ${JSON.stringify(actual)}`);
  }
}

function run() {
  const results = [];
  const startedAt = Date.now();

  for (const item of tests) {
    const start = process.hrtime.bigint();
    try {
      item.fn();
      results.push({ name: item.name, status: 'passed', ms: elapsed(start) });
    } catch (error) {
      results.push({
        name: item.name,
        status: 'failed',
        ms: elapsed(start),
        message: error && error.message ? error.message : String(error),
      });
    }
  }

  const durationMs = Date.now() - startedAt;
  const passed = results.filter((r) => r.status === 'passed').length;
  const failed = results.length - passed;

  writeJUnitReport(results, durationMs);

  // Maven-style summary, which ModelTrial parses when JUnit XML is absent.
  console.log(`Tests run: ${results.length}, Failures: ${failed}, Errors: 0, Skipped: 0, Time elapsed: ${(durationMs / 1000).toFixed(2)} s`);

  for (const result of results) {
    console.log(`${result.status === 'passed' ? '  OK   ' : '  FAIL '} ${result.name}`);
    if (result.message) {
      console.log(`         ${result.message}`);
    }
  }

  process.exit(failed > 0 ? 1 : 0);
}

function elapsed(start) {
  return Number(process.hrtime.bigint() - start) / 1e6;
}

function writeJUnitReport(results, durationMs) {
  const dir = path.join(__dirname, '..', 'reports');
  fs.mkdirSync(dir, { recursive: true });

  const cases = results
    .map((r) => {
      const time = ((r.ms || 0) / 1000).toFixed(3);
      if (r.status === 'passed') {
        return `    <testcase name="${escapeXml(r.name)}" classname="FixtureTest" time="${time}"/>`;
      }
      return [
        `    <testcase name="${escapeXml(r.name)}" classname="FixtureTest" time="${time}">`,
        `      <failure message="${escapeXml(r.message || 'failed')}">${escapeXml(r.message || '')}</failure>`,
        '    </testcase>',
      ].join('\n');
    })
    .join('\n');

  const xml = [
    '<?xml version="1.0" encoding="UTF-8"?>',
    `<testsuites name="fixture" tests="${results.length}" failures="${results.filter((r) => r.status === 'failed').length}" errors="0" skipped="0" time="${(durationMs / 1000).toFixed(3)}">`,
    '  <testsuite name="FixtureTest">',
    cases,
    '  </testsuite>',
    '</testsuites>',
    '',
  ].join('\n');

  fs.writeFileSync(path.join(dir, 'TEST-fixture.xml'), xml, 'utf8');
}

function escapeXml(value) {
  return String(value)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

run();
