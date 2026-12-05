package com.modeltrial.evaluation;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * Best-effort parser for common test-runner output formats.
 *
 * <p>Supported, in priority order:</p>
 * <ol>
 *   <li><b>JUnit XML</b> — embedded in the output, e.g. Surefire/Failsafe or a
 *       runner that prints its report file</li>
 *   <li><b>Maven Surefire / Gradle</b> — {@code Tests run: N, Failures: N, ...}</li>
 *   <li><b>Jest / Vitest</b> — {@code Tests: N passed, N failed} and the
 *       {@code Test Suites} summary</li>
 * </ol>
 *
 * <p>If nothing matches, the caller keeps the raw output and the result is
 * {@link ParsedTestResults.Status#UNPARSED}. Numbers are only ever returned when
 * they were actually read from output.</p>
 */
@Component
public class TestOutputParser {

    // ---- JUnit XML ----

    private static final Pattern JUNIT_TESTSUITES = Pattern.compile(
            "<testsuites[^>]*\\btests\\s*=\\s*\"(\\d+)\"[^>]*\\bfailures\\s*=\\s*\"(\\d+)\""
                    + "(?:[^>]*\\berrors\\s*=\\s*\"(\\d+)\")?"
                    + "(?:[^>]*\\bskipped\\s*=\\s*\"(\\d+)\")?"
                    + "(?:[^>]*\\btime\\s*=\\s*\"([0-9.]+)\")?",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern JUNIT_TESTSUITES_TOTAL = Pattern.compile(
            "<testsuite\\b[^>]*\\btests\\s*=\\s*\"(\\d+)\"[^>]*\\bfailures\\s*=\\s*\"(\\d+)\"[^>]*",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern JUNIT_TESTCASE_TIME = Pattern.compile(
            "<testcase\\b[^>]*\\btime\\s*=\\s*\"([0-9.]+)\"",
            Pattern.CASE_INSENSITIVE);

    // ---- Maven / Gradle summary line ----

    private static final Pattern MAVEN_SUMMARY = Pattern.compile(
            "Tests run:\\s*(\\d+),\\s*Failures:\\s*(\\d+),\\s*Errors:\\s*(\\d+)"
                    + "(?:,\\s*Skipped:\\s*(\\d+))?(?:,\\s*Time elapsed:\\s*([0-9.hms]+))?",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern MAVEN_BARE = Pattern.compile(
            "Tests run:\\s*(\\d+),\\s*Failures:\\s*(\\d+),\\s*Skipped:\\s*(\\d+)",
            Pattern.CASE_INSENSITIVE);

    // ---- Jest / Vitest ----

    private static final Pattern JEST_TESTS = Pattern.compile(
            "Tests:\\s*(?:(\\d+) failed,\\s*)?(?:(\\d+) skipped,\\s*)?"
                    + "(?:(\\d+) todo,\\s*)?(?:(\\d+) passed)?",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern JEST_SUMMARY_LINE = Pattern.compile(
            "^\\s*Tests:\\s+.*$", Pattern.MULTILINE | Pattern.CASE_INSENSITIVE);

    private static final Pattern VITEST_FAILED = Pattern.compile(
            "Test Files\\s+.*?\\|\\s*(\\d+) failed", Pattern.CASE_INSENSITIVE);

    /**
     * Parses {@code output}.
     *
     * @param output       combined test-command output, may be null
     * @param exitCode     exit code of the test command, may be null
     * @param configured   whether a test command was configured at all
     * @param ran          whether the test command actually executed
     */
    public ParsedTestResults parse(String output, Integer exitCode,
                                   boolean configured, boolean ran) {
        if (!configured) {
            return ParsedTestResults.notConfigured();
        }
        if (!ran) {
            return ParsedTestResults.notRun();
        }
        if (output == null || output.isBlank()) {
            return ParsedTestResults.unparsed();
        }

        ParsedTestResults junit = parseJUnitXml(output);
        if (junit != null) {
            return junit;
        }

        ParsedTestResults maven = parseMavenSummary(output);
        if (maven != null) {
            return maven;
        }

        ParsedTestResults jest = parseJestSummary(output);
        if (jest != null) {
            return jest;
        }

        return ParsedTestResults.unparsed();
    }

    /** JUnit XML embedded anywhere in the output. */
    ParsedTestResults parseJUnitXml(String output) {
        int xmlStart = indexOfIgnoreCase(output, "<testsuites");
        int singleStart = xmlStart < 0 ? indexOfIgnoreCase(output, "<testsuite") : -1;
        if (xmlStart < 0 && singleStart < 0) {
            return null;
        }
        int start = xmlStart >= 0 ? xmlStart : singleStart;

        Matcher suites = JUNIT_TESTSUITES.matcher(output);
        if (suites.find(start)) {
            int tests = parseInt(suites.group(1));
            int failures = parseInt(suites.group(2));
            int errors = suites.group(3) == null ? 0 : parseInt(suites.group(3));
            int skipped = suites.group(4) == null ? 0 : parseInt(suites.group(4));
            Long time = parseSeconds(suites.group(5));
            return build(tests, failures + errors, skipped, time, "junit-xml");
        }

        // Fall back to summing individual <testsuite> elements.
        // NOTE: find(int) resets the matcher to that index on every call, so the
        // search position must be advanced manually or the loop never terminates.
        Matcher suite = JUNIT_TESTSUITES_TOTAL.matcher(output);
        int tests = 0;
        int failures = 0;
        boolean found = false;
        int searchFrom = start;
        while (suite.find(searchFrom)) {
            found = true;
            tests += parseInt(suite.group(1));
            failures += parseInt(suite.group(2));
            int next = suite.end();
            searchFrom = Math.max(next, searchFrom + 1);
        }
        if (!found) {
            return null;
        }
        return build(tests, failures, 0, null, "junit-xml");
    }

    /** Maven Surefire / Gradle style summary. */
    ParsedTestResults parseMavenSummary(String output) {
        Matcher maven = MAVEN_SUMMARY.matcher(output);
        int tests = 0;
        int failed = 0;
        int errors = 0;
        int skipped = 0;
        boolean found = false;
        Long duration = null;

        while (maven.find()) {
            found = true;
            tests += parseInt(maven.group(1));
            failed += parseInt(maven.group(2));
            errors += maven.group(3) == null ? 0 : parseInt(maven.group(3));
            if (maven.group(4) != null) {
                skipped += parseInt(maven.group(4));
            }
            if (duration == null && maven.group(5) != null) {
                duration = parseMavenDuration(maven.group(5));
            }
        }

        if (found) {
            return build(tests, failed + errors, skipped, duration, "maven-surefire");
        }

        Matcher bare = MAVEN_BARE.matcher(output);
        while (bare.find()) {
            found = true;
            tests += parseInt(bare.group(1));
            failed += parseInt(bare.group(2));
            skipped += parseInt(bare.group(3));
        }
        return found ? build(tests, failed, skipped, null, "maven-surefire") : null;
    }

    /** Jest / Vitest summary block. */
    ParsedTestResults parseJestSummary(String output) {
        Matcher summary = JEST_SUMMARY_LINE.matcher(output);
        if (!summary.find()) {
            return null;
        }
        String line = summary.group();
        Matcher jest = JEST_TESTS.matcher(line);
        if (!jest.find()) {
            return null;
        }
        Integer failed = jest.group(1) == null ? null : parseInt(jest.group(1));
        Integer skipped = jest.group(2) == null ? null : parseInt(jest.group(2));
        Integer passed = jest.group(4) == null ? null : parseInt(jest.group(4));

        if (failed == null && passed == null && skipped == null) {
            return null;
        }
        int failedValue = failed == null ? 0 : failed;
        int skippedValue = skipped == null ? 0 : skipped;
        int passedValue = passed == null ? 0 : passed;
        int total = failedValue + skippedValue + passedValue;
        if (total == 0) {
            return null;
        }
        return build(total, failedValue, skippedValue, null, "jest");
    }

    // ---- helpers ----

    private static ParsedTestResults build(int tests, int failed, int skipped,
                                           Long durationMs, String parser) {
        int failedValue = Math.max(0, failed);
        int skippedValue = Math.max(0, skipped);
        int passed = tests - failedValue - skippedValue;
        if (passed < 0) {
            passed = 0;
        }
        return new ParsedTestResults(tests, passed, failedValue, skippedValue,
                durationMs, ParsedTestResults.Status.PARSED, parser);
    }

    private static int parseInt(String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private static Long parseSeconds(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return (long) (Double.parseDouble(value) * 1000);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Parses Maven's {@code 1m 30s}, {@code 45.3s} or {@code 2m} durations. */
    static Long parseMavenDuration(String value) {
        if (value == null || value.isBlank()) return null;
        String text = value.trim().toLowerCase();
        long millis = 0;
        boolean matched = false;

        Matcher minutes = Pattern.compile("(\\d+)m").matcher(text);
        while (minutes.find()) {
            millis += Long.parseLong(minutes.group(1)) * 60_000;
            matched = true;
        }
        Matcher seconds = Pattern.compile("([0-9.]+)s").matcher(text);
        while (seconds.find()) {
            millis += (long) (Double.parseDouble(seconds.group(1)) * 1000);
            matched = true;
        }
        if (!matched) {
            try {
                return (long) (Double.parseDouble(text) * 1000);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return millis;
    }

    private static int indexOfIgnoreCase(String haystack, String needle) {
        return haystack.toLowerCase().indexOf(needle.toLowerCase());
    }

    /** Extracts all JUnit XML report files referenced by an output, for callers
     *  that want to read the report from disk instead. */
    public static List<String> findReportPaths(String output) {
        List<String> paths = new ArrayList<>();
        if (output == null) return paths;
        Matcher matcher = Pattern.compile("(?i)([\\w./\\\\:-]+TEST-[^\\s\"'<>]+\\.xml)").matcher(output);
        while (matcher.find()) {
            paths.add(matcher.group(1));
        }
        return paths;
    }
}
