package com.quiz.quiz;

import com.quiz.ai.PlainText;

/**
 * Cleans lecturer text before it is stored: markup removed with the OWASP sanitizer ({@link PlainText}), control
 * characters removed (line breaks kept in blocks) and trimmed. Text is always sent as JSON and shown as text,
 * never as HTML.
 */
final class Text {

    private Text() {
    }

    static String line(String value) {
        return PlainText.clean(value).replaceAll("\\p{Cntrl}", " ").strip().replaceAll(" {2,}", " ");
    }

    static String block(String value) {
        return PlainText.clean(value).replace("\r\n", "\n").replaceAll("[\\p{Cntrl}&&[^\n\t]]", "").strip();
    }

    static String lineOrNull(String value) {
        return value == null || value.isBlank() ? null : line(value);
    }

    static String blockOrNull(String value) {
        return value == null || value.isBlank() ? null : block(value);
    }
}
