'use strict';

/**
 * Minimal calculator used as the benchmark subject.
 *
 * The `add` function intentionally contains a bug (it concatenates instead of
 * adding when either operand is a string), which is the task a model is asked
 * to fix. Tests below assert the *correct* behaviour, so a correct fix turns the
 * suite green.
 */

function add(a, b) {
  // BUG: string concatenation leaks in even when both operands are numbers
  // that arrived as strings. The correct behaviour is numeric addition.
  return a + b;
}

function subtract(a, b) {
  return a - b;
}

function multiply(a, b) {
  return a * b;
}

module.exports = { add, subtract, multiply };
