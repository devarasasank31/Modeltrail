'use strict';

/**
 * Lint step for the fixture repository.
 *
 * Performs a handful of real static checks and reports findings in a shape
 * ModelTrial can count: one line per finding plus an ESLint-style summary.
 * Exits 1 when any error-severity finding exists.
 */

const fs = require('fs');
const path = require('path');

const findings = [];

function walk(dir) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      walk(full);
    } else if (entry.name.endsWith('.js')) {
      lintFile(full);
    }
  }
}

function lintFile(file) {
  const relative = path.relative(path.join(__dirname), file).replace(/\\/g, '/');
  const lines = fs.readFileSync(file, 'utf8').split(/\r?\n/);

  lines.forEach((line, index) => {
    const number = index + 1;

    if (/^\s*var\s+/.test(line)) {
      findings.push({ severity: 'warning', file: relative, line: number, rule: 'no-var', message: 'Unexpected var, use let or const instead.' });
    }
    if (/[^=!<>]==[^=]/.test(line) && !/===/.test(line) && !/!==/.test(line)) {
      findings.push({ severity: 'warning', file: relative, line: number, rule: 'eqeqeq', message: 'Expected === and instead saw ==.' });
    }
    if (/\t/.test(line)) {
      findings.push({ severity: 'error', file: relative, line: number, rule: 'no-tabs', message: 'Unexpected tab character.' });
    }
    if (line.length > 120) {
      findings.push({ severity: 'warning', file: relative, line: number, rule: 'max-len', message: 'Line is longer than 120 characters.' });
    }
  });
}

walk(path.join(__dirname, 'src'));
walk(path.join(__dirname, 'test'));

for (const finding of findings) {
  console.log(`${finding.file}:${finding.line}:${finding.line} ${finding.severity} ${finding.rule} ${finding.message}`);
}

const errors = findings.filter((f) => f.severity === 'error').length;
const warnings = findings.filter((f) => f.severity === 'warning').length;

if (findings.length === 0) {
  console.log('Lint passed: no problems found');
  process.exit(0);
}

console.log(`${findings.length} problems (${errors} errors, ${warnings} warnings)`);
process.exit(errors > 0 ? 1 : 0);
