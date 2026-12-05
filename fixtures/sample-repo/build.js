'use strict';

/**
 * Build step for the fixture repository.
 *
 * There is nothing to compile, so "building" means verifying the module loads
 * and its public API is intact. Prints a success line ModelTrial can capture.
 */

const path = require('path');

let calc;
try {
  calc = require(path.join(__dirname, 'src', 'calc.js'));
} catch (error) {
  console.error('Build failed: could not load src/calc.js');
  console.error(error && error.message ? error.message : String(error));
  process.exit(1);
}

const required = ['add', 'subtract', 'multiply'];
const missing = required.filter((name) => typeof calc[name] !== 'function');

if (missing.length > 0) {
  console.error(`Build failed: missing export(s): ${missing.join(', ')}`);
  process.exit(1);
}

console.log('Build succeeded: src/calc.js exports ' + required.join(', '));
process.exit(0);
