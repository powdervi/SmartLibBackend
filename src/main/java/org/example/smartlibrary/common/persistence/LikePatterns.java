package org.example.smartlibrary.common.persistence;

/**
 * Builds LIKE patterns from user input. Wildcards typed by the user are escaped so that
 * "a_b" searches for the literal text, not "a" + any char + "b".
 */
public final class LikePatterns {

    public static final char ESCAPE = '\\';

    private LikePatterns() {
    }

    public static String contains(String term) {
        return "%" + escape(term) + "%";
    }

    public static String startsWith(String term) {
        return escape(term) + "%";
    }

    private static String escape(String term) {
        return term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
