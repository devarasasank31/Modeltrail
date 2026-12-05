package com.modeltrial.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OpenAiCompatibleProviderTest {

    @Test
    @DisplayName("buildRequestBody escapes prompt content so JSON stays valid")
    void buildRequestBodyEscapesContent() {
        String body = OpenAiCompatibleProvider.buildRequestBody("gpt-4o",
                "Fix \"the\" bug\nand use C:\\path");

        assertThat(body).contains("\"model\":\"gpt-4o\"");
        assertThat(body).contains("\\\"the\\\"");
        assertThat(body).contains("\\n");
        assertThat(body).contains("\\\\path");
        // No raw newline may survive inside the JSON string value.
        assertThat(body.split("\n", -1)).hasSize(1);
    }

    @Test
    @DisplayName("extractDiff finds a fenced diff block")
    void extractDiffFromFencedBlock() {
        String response = "Here is the change:\n```diff\n"
                + "diff --git a/src/App.java b/src/App.java\n"
                + "--- a/src/App.java\n"
                + "+++ b/src/App.java\n"
                + "@@ -1,3 +1,4 @@\n line\n+new\n"
                + "```\nDone.";

        String diff = OpenAiCompatibleProvider.extractDiff(response);

        assertThat(diff).startsWith("diff --git a/src/App.java");
        assertThat(diff).contains("+new");
        assertThat(diff).doesNotContain("```");
    }

    @Test
    @DisplayName("extractDiff finds an unfenced diff after prose")
    void extractDiffWithoutFence() {
        String response = "I changed the file.\n"
                + "diff --git a/x.txt b/x.txt\n"
                + "--- a/x.txt\n"
                + "+++ b/x.txt\n"
                + "@@ -1 +1 @@\n-old\n+new\n";

        assertThat(OpenAiCompatibleProvider.extractDiff(response))
                .startsWith("diff --git a/x.txt");
    }

    @Test
    @DisplayName("extractDiff returns null when the model returned no patch")
    void extractDiffReturnsNullWithoutPatch() {
        assertThat(OpenAiCompatibleProvider.extractDiff("I could not do it.")).isNull();
        assertThat(OpenAiCompatibleProvider.extractDiff("")).isNull();
        assertThat(OpenAiCompatibleProvider.extractDiff(null)).isNull();
    }

    @Test
    @DisplayName("parseResponse reads text, tokens and cost when present")
    void parseResponseReadsUsage() {
        String json = """
                {"choices":[{"message":{"role":"assistant","content":"hello \\"world\\""}}],
                 "usage":{"prompt_tokens":120,"completion_tokens":34},
                 "cost":0.0042}
                """;

        var parsed = OpenAiCompatibleProvider.parseResponse(json);

        assertThat(parsed).isNotNull();
        assertThat(parsed.text()).isEqualTo("hello \"world\"");
        assertThat(parsed.inputTokens()).isEqualTo(120L);
        assertThat(parsed.outputTokens()).isEqualTo(34L);
        assertThat(parsed.costUsd()).isEqualTo(0.0042);
    }

    @Test
    @DisplayName("parseResponse leaves usage null when the endpoint reports none")
    void parseResponseLeavesUsageNull() {
        var parsed = OpenAiCompatibleProvider.parseResponse(
                "{\"choices\":[{\"message\":{\"content\":\"plain\"}}]}");

        assertThat(parsed).isNotNull();
        assertThat(parsed.text()).isEqualTo("plain");
        assertThat(parsed.inputTokens()).isNull();
        assertThat(parsed.outputTokens()).isNull();
        assertThat(parsed.costUsd()).isNull();
    }

    @Test
    @DisplayName("parseResponse returns null for an unrecognizable payload")
    void parseResponseRejectsGarbage() {
        assertThat(OpenAiCompatibleProvider.parseResponse("not json at all")).isNull();
        assertThat(OpenAiCompatibleProvider.parseResponse(null)).isNull();
    }
}
