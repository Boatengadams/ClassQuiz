package com.quiz.ai;

import org.owasp.html.HtmlPolicyBuilder;
import org.owasp.html.HtmlSanitizer;
import org.owasp.html.HtmlStreamEventReceiver;

import java.util.List;

/**
 * Turns lecturer or AI text into plain text with the OWASP sanitizer: every tag is removed (with the content of
 * {@code <script>} and {@code <style>}), entities are decoded, and the text itself is kept as typed. The receiver
 * collects only text events, so nothing is re-escaped ({@code AT&T} stays {@code AT&T}). Text is always sent as
 * JSON and shown as text, never as HTML; this keeps markup out of what is stored.
 */
public final class PlainText {

    private PlainText() {
    }

    public static String clean(String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        StringBuilder out = new StringBuilder(value.length());
        HtmlStreamEventReceiver textOnly = new HtmlStreamEventReceiver() {
            @Override
            public void openDocument() {
            }

            @Override
            public void closeDocument() {
            }

            @Override
            public void openTag(String elementName, List<String> attrs) {
            }

            @Override
            public void closeTag(String elementName) {
            }

            @Override
            public void text(String text) {
                out.append(text);
            }
        };
        HtmlSanitizer.sanitize(value, new HtmlPolicyBuilder().build(textOnly));
        return out.toString();
    }
}
