package com.quiz.reporting;

/**
 * Formula injection: a spreadsheet treats a cell starting with {@code = + - @}, tab or carriage return as a
 * formula. Such text is prefixed with {@code '} so it is shown as text. Applied to every text cell of every export.
 */
final class CellSafe {

    private CellSafe() {
    }

    static String text(String value) {
        if (value == null || value.isEmpty()) {
            return value == null ? "" : value;
        }
        char first = value.charAt(0);
        return first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r'
                ? "'" + value : value;
    }
}
