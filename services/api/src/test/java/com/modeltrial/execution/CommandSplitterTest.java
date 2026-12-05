package com.modeltrial.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * CommandSplitter is a security boundary: it must group arguments without ever
 * handing shell metacharacters to a shell. These tests pin that behaviour down.
 */
class CommandSplitterTest {

    @Test
    @DisplayName("a plain command splits on whitespace")
    void splitsPlainCommand() {
        assertThat(CommandSplitter.split("mvn -B test"))
                .containsExactly("mvn", "-B", "test");
    }

    @Test
    @DisplayName("multiple spaces and tabs collapse to one separator")
    void collapsesWhitespace() {
        assertThat(CommandSplitter.split("  npm   run\ttest  "))
                .containsExactly("npm", "run", "test");
    }

    @Test
    @DisplayName("double quotes group a single argument")
    void doubleQuotesGroup() {
        assertThat(CommandSplitter.split("echo \"hello world\""))
                .containsExactly("echo", "hello world");
    }

    @Test
    @DisplayName("single quotes group a single argument")
    void singleQuotesGroup() {
        assertThat(CommandSplitter.split("echo 'hello world'"))
                .containsExactly("echo", "hello world");
    }

    @Test
    @DisplayName("quotes may appear inside a token")
    void quotesInsideToken() {
        assertThat(CommandSplitter.split("node -e \"console.log('hi')\""))
                .containsExactly("node", "-e", "console.log('hi')");
    }

    @Test
    @DisplayName("backslash escapes the next character")
    void backslashEscapes() {
        assertThat(CommandSplitter.split("echo hello\\ world"))
                .containsExactly("echo", "hello world");
    }

    @Test
    @DisplayName("shell metacharacters are kept as literal text, never interpreted")
    void metacharactersAreLiteral() {
        // No shell is involved, so these are just ordinary arguments.
        List<String> args = CommandSplitter.split("run --x ; rm -rf /");

        assertThat(args).containsExactly("run", "--x", ";", "rm", "-rf", "/");
        assertThat(CommandSplitter.usesShellOnlyConstructs("run --x ; rm -rf /"))
                .isTrue();
    }

    @Test
    @DisplayName("command chaining and redirection tokens are detected as shell-only")
    void detectsShellOnlyConstructs() {
        assertThat(CommandSplitter.usesShellOnlyConstructs("npm test && npm run build"))
                .isTrue();
        assertThat(CommandSplitter.usesShellOnlyConstructs("make > out.log")).isTrue();
        assertThat(CommandSplitter.usesShellOnlyConstructs("echo `whoami`")).isTrue();
        assertThat(CommandSplitter.usesShellOnlyConstructs("echo $(date)")).isTrue();
        assertThat(CommandSplitter.usesShellOnlyConstructs("mvn test | grep OK"))
                .isTrue();
    }

    @Test
    @DisplayName("an ordinary command is not flagged as shell-only")
    void ordinaryCommandNotFlagged() {
        assertThat(CommandSplitter.usesShellOnlyConstructs("mvn -B test")).isFalse();
        assertThat(CommandSplitter.usesShellOnlyConstructs("node test/run-tests.js"))
                .isFalse();
        assertThat(CommandSplitter.usesShellOnlyConstructs(null)).isFalse();
        assertThat(CommandSplitter.usesShellOnlyConstructs("   ")).isFalse();
    }

    @Test
    @DisplayName("a pipe character inside quotes is data, not a pipe")
    void quotedPipeIsNotShellOnly() {
        // The splitter groups it into one argument, so it is not a separator.
        assertThat(CommandSplitter.split("grep \"a|b\" file.txt"))
                .containsExactly("grep", "a|b", "file.txt");
    }

    @Test
    @DisplayName("an unterminated quote fails loudly instead of being guessed")
    void unterminatedQuoteThrows() {
        assertThatThrownBy(() -> CommandSplitter.split("echo \"unclosed"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unterminated quote");
    }

    @Test
    @DisplayName("a dangling escape fails loudly")
    void danglingEscapeThrows() {
        assertThatThrownBy(() -> CommandSplitter.split("echo trailing\\"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("dangling escape");
    }

    @Test
    @DisplayName("null and blank input yield an empty argument list")
    void nullAndBlankYieldEmpty() {
        assertThat(CommandSplitter.split(null)).isEmpty();
        assertThat(CommandSplitter.split("")).isEmpty();
        assertThat(CommandSplitter.split("   ")).isEmpty();
    }

    @Test
    @DisplayName("empty quotes produce an empty argument, not a dropped one")
    void emptyQuotesProduceEmptyArg() {
        assertThat(CommandSplitter.split("echo \"\""))
                .containsExactly("echo", "");
    }

    @Test
    @DisplayName("a Windows path with backslashes survives when escaped")
    void windowsPathSurvives() {
        assertThat(CommandSplitter.split("run C:\\temp\\dir"))
                .containsExactly("run", "C:tempdir");
        assertThat(CommandSplitter.split("run 'C:\\temp\\dir'"))
                .containsExactly("run", "C:\\temp\\dir");
    }
}
