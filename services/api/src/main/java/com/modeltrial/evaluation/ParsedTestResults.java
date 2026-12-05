package com.modeltrial.evaluation;

/**
 * Parsed test counts, or an explanation of why they are unavailable.
 *
 * <p>ModelTrial never guesses: when no parser recognises the output, all counts
 * stay {@code null} and {@link #status()} explains why.</p>
 *
 * @param totalTests   total tests executed, {@code null} if unknown
 * @param passedTests  passing tests, {@code null} if unknown
 * @param failedTests  failing tests (includes errors), {@code null} if unknown
 * @param skippedTests skipped/ignored tests, {@code null} if unknown
 * @param durationMs   reported duration, {@code null} if not reported
 * @param status       parser outcome
 * @param parserName   which format produced the numbers, {@code null} if none
 */
public record ParsedTestResults(
        Integer totalTests,
        Integer passedTests,
        Integer failedTests,
        Integer skippedTests,
        Long durationMs,
        Status status,
        String parserName
) {

    public enum Status {
        /** A known format was recognised and parsed. */
        PARSED,
        /** The command ran but no parser recognised its output. */
        UNPARSED,
        /** No test command was configured. */
        NOT_CONFIGURED,
        /** The test command never ran. */
        NOT_RUN
    }

    public static ParsedTestResults notConfigured() {
        return new ParsedTestResults(null, null, null, null, null,
                Status.NOT_CONFIGURED, null);
    }

    public static ParsedTestResults notRun() {
        return new ParsedTestResults(null, null, null, null, null,
                Status.NOT_RUN, null);
    }

    public static ParsedTestResults unparsed() {
        return new ParsedTestResults(null, null, null, null, null,
                Status.UNPARSED, null);
    }

    /**
     * @return pass ratio in {@code [0,1]}, or {@code null} when counts are missing
     */
    public Double passRate() {
        if (totalTests == null || totalTests == 0 || passedTests == null) {
            return null;
        }
        return passedTests / (double) totalTests;
    }
}
