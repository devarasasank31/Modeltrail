package com.modeltrial.evaluation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TestOutputParserTest {

    private final TestOutputParser parser = new TestOutputParser();

    @Test
    @DisplayName("no configured test command is reported as NOT_CONFIGURED")
    void notConfigured() {
        var result = parser.parse("anything", 0, false, true);

        assertThat(result.status()).isEqualTo(ParsedTestResults.Status.NOT_CONFIGURED);
        assertThat(result.totalTests()).isNull();
        assertThat(result.passRate()).isNull();
    }

    @Test
    @DisplayName("a configured command that never ran is NOT_RUN")
    void notRun() {
        var result = parser.parse(null, null, true, false);

        assertThat(result.status()).isEqualTo(ParsedTestResults.Status.NOT_RUN);
        assertThat(result.totalTests()).isNull();
    }

    @Test
    @DisplayName("unrecognised output keeps raw evidence and reports UNPARSED")
    void unparsedOutput() {
        var result = parser.parse("Everything seems fine, trust me", 0, true, true);

        assertThat(result.status()).isEqualTo(ParsedTestResults.Status.UNPARSED);
        assertThat(result.totalTests()).isNull();
        assertThat(result.passedTests()).isNull();
        assertThat(result.parserName()).isNull();
    }

    @Test
    @DisplayName("parses a JUnit testsuites document including errors")
    void parsesJUnitXml() {
        String xml = """
                <?xml version="1.0"?>
                <testsuites name="all" tests="10" failures="1" errors="2" skipped="1" time="4.25">
                  <testsuite name="ExampleTest"/>
                </testsuites>
                """;

        var result = parser.parse("Build output\n" + xml, 1, true, true);

        assertThat(result.status()).isEqualTo(ParsedTestResults.Status.PARSED);
        assertThat(result.parserName()).isEqualTo("junit-xml");
        assertThat(result.totalTests()).isEqualTo(10);
        assertThat(result.failedTests()).isEqualTo(3);   // failures + errors
        assertThat(result.passedTests()).isEqualTo(6);
        assertThat(result.skippedTests()).isEqualTo(1);
        assertThat(result.durationMs()).isEqualTo(4250L);
    }

    @Test
    @DisplayName("sums multiple testsuite elements when no testsuites wrapper exists")
    void sumsMultipleSuites() {
        String xml = """
                <testsuite tests="4" failures="0"></testsuite>
                <testsuite tests="6" failures="2"></testsuite>
                """;

        var result = parser.parse(xml, 1, true, true);

        assertThat(result.status()).isEqualTo(ParsedTestResults.Status.PARSED);
        assertThat(result.totalTests()).isEqualTo(10);
        assertThat(result.failedTests()).isEqualTo(2);
        assertThat(result.passedTests()).isEqualTo(8);
    }

    @Test
    @DisplayName("parses Maven Surefire summary lines and sums repeated blocks")
    void parsesMavenSurefire() {
        String output = """
                [INFO] Running com.example.AlphaTest
                [INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.5 s
                [INFO] Running com.example.BetaTest
                [INFO] Tests run: 5, Failures: 1, Errors: 1, Skipped: 2, Time elapsed: 1.2 s
                [INFO] Tests run: 8, Failures: 1, Errors: 1, Skipped: 2, Time elapsed: 1.7 s
                """;

        var result = parser.parse(output, 1, true, true);

        assertThat(result.status()).isEqualTo(ParsedTestResults.Status.PARSED);
        assertThat(result.parserName()).isEqualTo("maven-surefire");
        // Per-suite lines plus the final total line: the parser sums what it reads.
        assertThat(result.totalTests()).isEqualTo(16);
        assertThat(result.failedTests()).isEqualTo(4);
        assertThat(result.skippedTests()).isEqualTo(4);
    }

    @Test
    @DisplayName("parses the short Maven form with skipped but no errors")
    void parsesMavenBareForm() {
        String output = "[INFO] Tests run: 12, Failures: 3, Skipped: 1";

        var result = parser.parse(output, 1, true, true);

        assertThat(result.status()).isEqualTo(ParsedTestResults.Status.PARSED);
        assertThat(result.totalTests()).isEqualTo(12);
        assertThat(result.failedTests()).isEqualTo(3);
        assertThat(result.skippedTests()).isEqualTo(1);
        assertThat(result.passedTests()).isEqualTo(8);
    }

    @Test
    @DisplayName("parses Jest summary with failures listed first")
    void parsesJestSummary() {
        String output = """
                Test Suites: 1 failed, 3 passed, 4 total
                Tests:       2 failed, 1 skipped, 20 passed, 23 total
                """;

        var result = parser.parse(output, 1, true, true);

        assertThat(result.status()).isEqualTo(ParsedTestResults.Status.PARSED);
        assertThat(result.parserName()).isEqualTo("jest");
        assertThat(result.totalTests()).isEqualTo(23);
        assertThat(result.failedTests()).isEqualTo(2);
        assertThat(result.skippedTests()).isEqualTo(1);
        assertThat(result.passedTests()).isEqualTo(20);
    }

    @Test
    @DisplayName("parses an all-green Jest summary")
    void parsesJestAllGreen() {
        String output = "Tests: 15 passed, 15 total";

        var result = parser.parse(output, 0, true, true);

        assertThat(result.totalTests()).isEqualTo(15);
        assertThat(result.passedTests()).isEqualTo(15);
        assertThat(result.failedTests()).isZero();
        assertThat(result.passRate()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("pass rate is null when counts are unavailable")
    void passRateNullWhenUnknown() {
        assertThat(parser.parse("nope", 0, true, true).passRate()).isNull();
        assertThat(ParsedTestResults.notConfigured().passRate()).isNull();
    }

    @Test
    @DisplayName("a test command that failed before producing output stays UNPARSED")
    void failedWithoutOutput() {
        var result = parser.parse("", 1, true, true);

        assertThat(result.status()).isEqualTo(ParsedTestResults.Status.UNPARSED);
        assertThat(result.totalTests()).isNull();
    }

    @Test
    @DisplayName("JUnit XML wins over summary text when both are present")
    void junitTakesPrecedence() {
        String output = """
                Tests run: 99, Failures: 99, Errors: 0, Skipped: 0
                <testsuites tests="4" failures="1" errors="0" skipped="0" time="1.0"/>
                """;

        var result = parser.parse(output, 1, true, true);

        assertThat(result.parserName()).isEqualTo("junit-xml");
        assertThat(result.totalTests()).isEqualTo(4);
    }

    @Test
    @DisplayName("parseMavenDuration understands m and s units")
    void parsesMavenDurations() {
        assertThat(TestOutputParser.parseMavenDuration("1m 30s")).isEqualTo(90_000L);
        assertThat(TestOutputParser.parseMavenDuration("45.3s")).isEqualTo(45_300L);
        assertThat(TestOutputParser.parseMavenDuration("2m")).isEqualTo(120_000L);
        assertThat(TestOutputParser.parseMavenDuration("nonsense")).isNull();
    }
}
