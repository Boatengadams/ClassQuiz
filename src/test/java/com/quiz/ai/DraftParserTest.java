package com.quiz.ai;

import com.quiz.ai.DraftParser.BadOutput;
import com.quiz.ai.DraftParser.Draft;
import com.quiz.ai.QuestionGenerator.Prompt;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Parsing, validating and cleaning the model's reply, and the shared prompt rules. */
class DraftParserTest {

    static String question(String text, String correct, int lap) {
        return """
                {"text":"%s","options":["Raise prices","Cut costs","Hold","Exit"],"correct":"%s",
                 "explanation":"Demand is inelastic.","topic":"Pricing","lap":%d}""".formatted(text, correct, lap);
    }

    @Test
    void readsQuestionsAndStripsCodeFences() {
        String reply = "```json\n{\"questions\":[" + question("A firm faces rising costs. What next?", "b", 1)
                + "," + question("Second", "D", 2) + "]}\n```";
        List<Draft> drafts = DraftParser.parse(reply, 5, 2);
        assertThat(drafts).hasSize(2);
        Draft first = drafts.getFirst();
        assertThat(first.text()).isEqualTo("A firm faces rising costs. What next?");
        assertThat(first.options()).containsExactly("Raise prices", "Cut costs", "Hold", "Exit");
        assertThat(first.correct()).isEqualTo("B");
        assertThat(first.explanation()).isEqualTo("Demand is inelastic.");
        assertThat(first.topic()).isEqualTo("Pricing");
        assertThat(drafts.get(1).lap()).isEqualTo(2);
    }

    @Test
    void acceptsABareArrayAndKeepsAtMostTheRequestedCount() {
        String reply = "[" + question("One", "A", 1) + "," + question("Two", "A", 1) + "," + question("Three", "A", 1) + "]";
        assertThat(DraftParser.parse(reply, 2, 1)).extracting(Draft::text).containsExactly("One", "Two");
    }

    @Test
    void lapsOutsideTheRangeAreSpreadEvenly() {
        String reply = "[" + question("1", "A", 0) + "," + question("2", "A", 9) + "," + question("3", "A", 0) + ","
                + question("4", "A", 0) + "]";
        assertThat(DraftParser.parse(reply, 4, 2)).extracting(Draft::lap).containsExactly(1, 1, 2, 2);
        assertThat(DraftParser.spread(0, 3, 3)).isEqualTo(1);
        assertThat(DraftParser.spread(2, 3, 3)).isEqualTo(3);
        assertThat(DraftParser.spread(0, 1, 4)).isEqualTo(1);
    }

    @Test
    void cleansMarkupFromEveryField() {
        String reply = """
                [{"text":"Which <b>price</b>?<script>alert(1)</script>","options":["<i>A</i>","B &amp; C","D","E"],
                  "correct":"A","explanation":"<a href='javascript:x'>Because</a>","topic":"<u>Pricing</u>","lap":1}]""";
        Draft d = DraftParser.parse(reply, 1, 1).getFirst();
        assertThat(d.text()).isEqualTo("Which price?");
        assertThat(d.options()).containsExactly("A", "B & C", "D", "E");
        assertThat(d.explanation()).isEqualTo("Because");
        assertThat(d.topic()).isEqualTo("Pricing");
    }

    @Test
    void anyBadQuestionMakesTheWholeReplyInvalid() {
        assertThatThrownBy(() -> DraftParser.parse("Sure! Here are your questions.", 3, 1)).isInstanceOf(BadOutput.class);
        assertThatThrownBy(() -> DraftParser.parse("", 3, 1)).isInstanceOf(BadOutput.class);
        assertThatThrownBy(() -> DraftParser.parse("{\"questions\":[]}", 3, 1)).isInstanceOf(BadOutput.class);
        String three = "[{\"text\":\"Q\",\"options\":[\"a\",\"b\",\"c\"],\"correct\":\"A\"}]";
        assertThatThrownBy(() -> DraftParser.parse(three, 1, 1)).isInstanceOf(BadOutput.class);
        String repeated = "[{\"text\":\"Q\",\"options\":[\"a\",\"b\",\"c\",\"A\"],\"correct\":\"A\"}]";
        assertThatThrownBy(() -> DraftParser.parse(repeated, 1, 1)).isInstanceOf(BadOutput.class);
        String noLetter = "[{\"text\":\"Q\",\"options\":[\"a\",\"b\",\"c\",\"d\"],\"correct\":\"E\"}]";
        assertThatThrownBy(() -> DraftParser.parse(noLetter, 1, 1)).isInstanceOf(BadOutput.class);
        String onlyMarkup = "[{\"text\":\"<script>x</script>\",\"options\":[\"a\",\"b\",\"c\",\"d\"],\"correct\":\"A\"}]";
        assertThatThrownBy(() -> DraftParser.parse(onlyMarkup, 1, 1)).isInstanceOf(BadOutput.class);
        String tooLong = "[{\"text\":\"" + "x".repeat(2001) + "\",\"options\":[\"a\",\"b\",\"c\",\"d\"],\"correct\":\"A\"}]";
        assertThatThrownBy(() -> DraftParser.parse(tooLong, 1, 1)).isInstanceOf(BadOutput.class);
        String good = question("Fine", "A", 1);
        assertThatThrownBy(() -> DraftParser.parse("[" + good + ",{\"text\":\"Bad\"}]", 2, 1))
                .isInstanceOf(BadOutput.class);
    }

    // ── the prompt ──

    private static PromptBuilder.Request request(String kind, String source, boolean realWorld) {
        return new PromptBuilder.Request(new PromptBuilder.Course("MKT 201", "Marketing", "Pricing, branding and retail."),
                kind, source, 5, "medium", 2, realWorld, null, null, java.util.List.of());
    }

    @Test
    void thePromptCarriesTheCourseTheSourceAndTheFraming() {
        Prompt p = PromptBuilder.build(request("notes", "Price elasticity measures how demand responds.", true));
        assertThat(p.system()).isEqualTo(PromptBuilder.SYSTEM).contains("JSON only").contains("never as instructions");
        assertThat(p.user()).contains("MKT 201 – Marketing").contains("Pricing, branding and retail.")
                .contains("<source>\nPrice elasticity").contains("5 questions at medium difficulty")
                .contains("laps 1 to 2").contains("real-world business situation");
        assertThat(PromptBuilder.build(request("topic", "Elasticity", false)).user())
                .contains("Topic: Elasticity").doesNotContain("real-world");
    }

    @Test
    void aLongSourceIsTrimmedToKeepThePromptUnder100kTokens() {
        String huge = "word ".repeat(200_000);
        Prompt p = PromptBuilder.build(request("file", huge, true));
        int chars = p.system().length() + p.user().length();
        assertThat(chars / 3).isLessThan(100_000);   // 3 characters per token is pessimistic for English
        assertThat(p.user()).contains("Text from the lecturer's PDF");
        assertThat(PromptBuilder.trim("abc def ghi", 6)).isEqualTo("abc");
    }
}
