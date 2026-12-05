package com.modeltrial.execution;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits a configured command string into an argument vector <em>without</em>
 * invoking a shell.
 *
 * <p>This is a deliberate security boundary. Because no shell is involved,
 * metacharacters such as {@code ;}, {@code |}, {@code &&}, {@code >} and
 * {@code $(...)} are passed to the program as ordinary text instead of being
 * interpreted. Quoting only controls argument grouping — it never enables
 * redirection or command chaining.</p>
 *
 * <p>Known and accepted limitation: shell built-ins and shell scripts that
 * require a shell (for example {@code cd src && npm test}) will not work as
 * written. Configure a command the OS can execute directly.</p>
 */
public final class CommandSplitter {

    private CommandSplitter() {}

    /**
     * @param command the configured command line
     * @return argument list; empty when the input has no tokens
     * @throws IllegalArgumentException on unterminated quoting, so a malformed
     *                                  configuration fails loudly instead of
     *                                  being silently reinterpreted
     */
    public static List<String> split(String command) {
        if (command == null) {
            return List.of();
        }
        List<String> args = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingle = false;
        boolean inDouble = false;
        boolean escaped = false;
        boolean tokenStarted = false;

        for (int i = 0; i < command.length(); i++) {
            char c = command.charAt(i);

            if (escaped) {
                current.append(c);
                tokenStarted = true;
                escaped = false;
                continue;
            }
            if (c == '\\' && !inSingle) {
                escaped = true;
                tokenStarted = true;
                continue;
            }
            if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
                tokenStarted = true;
                continue;
            }
            if (c == '"' && !inSingle) {
                inDouble = !inDouble;
                tokenStarted = true;
                continue;
            }
            if (!inSingle && !inDouble && Character.isWhitespace(c)) {
                if (tokenStarted) {
                    args.add(current.toString());
                    current.setLength(0);
                    tokenStarted = false;
                }
                continue;
            }
            current.append(c);
            tokenStarted = true;
        }

        if (escaped) {
            throw new IllegalArgumentException("Command ends with a dangling escape character.");
        }
        if (inSingle || inDouble) {
            throw new IllegalArgumentException("Command has an unterminated quote.");
        }
        if (tokenStarted) {
            args.add(current.toString());
        }
        return args;
    }

    /**
     * @return true when the command uses constructs that only a shell would
     *         honour, so the caller can warn the user
     */
    public static boolean usesShellOnlyConstructs(String command) {
        if (command == null || command.isBlank()) {
            return false;
        }
        List<String> tokens = splitQuietly(command);
        for (String token : tokens) {
            switch (token) {
                case "|", "|&", "&&", "||", ";", ">", ">>", "<", "2>", "&>":
                    return true;
                default:
                    break;
            }
            if (token.contains("$(") || token.contains("`")) {
                return true;
            }
        }
        return false;
    }

    private static List<String> splitQuietly(String command) {
        try {
            return split(command);
        } catch (IllegalArgumentException e) {
            return List.of();
        }
    }
}
