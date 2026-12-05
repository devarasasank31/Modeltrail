package com.modeltrial.provider.opencode;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OpenCodeProviderEventParsingTest {

    @Test
    @DisplayName("step_finish events accumulate input and output tokens")
 void accumulatesTokens() {
        long[] in = {0};
        long[] out = {0};
        double[] cost = {0};
        boolean[] errored = {false};
        String[] error = {null};

        OpenCodeProvider.parseEvent(
                "{\"type\":\"step_finish\",\"part\":{\"type\":\"step-finish\","
                        + "\"cost\":0.01,\"tokens\":{\"input\":4011,\"output\":56}}}",
                in, out, cost, errored, error);
        OpenCodeProvider.parseEvent(
                "{\"type\":\"step_finish\",\"part\":{\"cost\":0.005,"
                        + "\"tokens\":{\"input\":100,\"output\":20}}}",
                in, out, cost, errored, error);

        assertThat(in[0]).isEqualTo(4111L);
        assertThat(out[0]).isEqualTo(76L);
        assertThat(cost[0]).isCloseTo(0.015, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(errored[0]).isFalse();
    }

    @Test
    @DisplayName("an error event is recorded with its message")
    void recordsErrorEvent() {
        long[] in = {0};
        long[] out = {0};
        double[] cost = {0};
        boolean[] errored = {false};
        String[] error = {null};

        OpenCodeProvider.parseEvent(
                "{\"type\":\"error\",\"error\":{\"type\":\"provider.no-route\","
                        + "\"message\":\"Model unavailable: bogus/x\"}}",
                in, out, cost, errored, error);

        assertThat(errored[0]).isTrue();
        assertThat(error[0]).isEqualTo("Model unavailable: bogus/x");
    }

    @Test
    @DisplayName("non-JSON lines and unrelated events are ignored")
    void ignoresUnrelatedLines() {
        long[] in = {0};
        long[] out = {0};
        double[] cost = {0};
        boolean[] errored = {false};
        String[] error = {null};

        OpenCodeProvider.parseEvent("", in, out, cost, errored, error);
        OpenCodeProvider.parseEvent("plain text output", in, out, cost, errored, error);
        OpenCodeProvider.parseEvent("{\"type\":\"text\",\"part\":{\"text\":\"hi\"}}",
                in, out, cost, errored, error);

        assertThat(in[0]).isZero();
        assertThat(out[0]).isZero();
        assertThat(errored[0]).isFalse();
        assertThat(error[0]).isNull();
    }

    @Test
    @DisplayName("cost is only read when explicitly present")
    void costOnlyWhenPresent() {
        long[] in = {0};
        long[] out = {0};
        double[] cost = {0};
        boolean[] errored = {false};
        String[] error = {null};

        OpenCodeProvider.parseEvent(
                "{\"type\":\"step_finish\",\"tokens\":{\"input\":1,\"output\":2}}",
                in, out, cost, errored, error);

        assertThat(cost[0]).isZero();
        assertThat(in[0]).isEqualTo(1L);
    }
}
