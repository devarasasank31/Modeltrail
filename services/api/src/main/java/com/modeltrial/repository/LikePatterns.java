package com.modeltrial.repository;

import java.util.Locale;

/**
 * Builds SQL {@code LIKE} patterns for the repository layer.
 *
 * <p>The finished pattern is passed to a query as a plain parameter instead of
 * being assembled inside the query with {@code concat()}. Wrapping a nullable
 * String parameter in {@code concat()} makes Hibernate bind it without a usable
 * type, and PostgreSQL then rejects the expression as {@code lower(bytea)} —
 * which failed the ordinary, unfiltered experiment and run-log list requests
 * with a 500. Building the pattern here keeps the bound parameter a String
 * throughout.</p>
 *
 * <p>Callers do not escape {@code %} or {@code _}: in a search box those
 * characters only ever broaden the match, so they cannot be used to narrow or
 * exclude results. The needle is lowercased here and the column is lowercased
 * in the query, which makes the match case-insensitive on both sides.</p>
 */
public final class LikePatterns {

    private LikePatterns() {
    }

    /**
     * Wraps {@code needle} in wildcards for a "contains" match.
     *
     * @param needle raw input, possibly null or blank
     * @return a complete, lowercased pattern, or {@code null} when there is
     *         nothing to match (the caller keeps its "no filter" branch)
     */
    public static String of(String needle) {
        if (needle == null || needle.isBlank()) {
            return null;
        }
        return "%" + needle.trim().toLowerCase(Locale.ROOT) + "%";
    }
}
