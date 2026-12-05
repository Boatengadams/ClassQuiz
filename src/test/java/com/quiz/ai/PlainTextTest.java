package com.quiz.ai;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The OWASP sanitizer with a text-only receiver: markup goes, text stays as typed. */
class PlainTextTest {

    @Test
    void removesScriptsAndTagsAndKeepsTheText() {
        assertThat(PlainText.clean("What is 2+2? <script>alert('x')</script>")).isEqualTo("What is 2+2? ");
        assertThat(PlainText.clean("<b>Bold</b> and <a href=\"javascript:alert(1)\">link</a>"))
                .isEqualTo("Bold and link");
        assertThat(PlainText.clean("<img src=x onerror=alert(1)>Price")).isEqualTo("Price");
        assertThat(PlainText.clean("<style>p{}</style>Margin")).isEqualTo("Margin");
    }

    @Test
    void doesNotEscapeOrdinaryText() {
        assertThat(PlainText.clean("AT&T's profit < cost & \"tax\" > 5%")).isEqualTo("AT&T's profit < cost & \"tax\" > 5%");
        assertThat(PlainText.clean("Line one\nLine two")).isEqualTo("Line one\nLine two");
        assertThat(PlainText.clean("Café – GH₵ 100")).isEqualTo("Café – GH₵ 100");
    }

    @Test
    void decodesEntitiesSoTheyAreNotStoredAsMarkup() {
        assertThat(PlainText.clean("Fish &amp; chips &lt;b&gt;")).isEqualTo("Fish & chips <b>");
    }

    @Test
    void keepsNullAndEmpty() {
        assertThat(PlainText.clean(null)).isNull();
        assertThat(PlainText.clean("")).isEmpty();
    }
}
