package com.quiz.ai;

import com.quiz.ai.DraftParser.Draft;
import com.quiz.ai.QuestionGenerator.Prompt;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** B20: the server's quality check on drafts, fitting them to laps, and the prompt's new parts. */
class QualityCheckTest {

    private static Draft draft(int lap, String text, String... options) {
        List<String> o = options.length == 4 ? List.of(options) : List.of("w", "x", "y", "z");
        return new Draft(lap, "T", text, o, "A", "E");
    }

    @Test
    void dropsAllOrNoneOfTheAboveAndSimilarGiveaways() {
        List<Draft> kept = QualityCheck.keepGood(List.of(
                draft(1, "Which costs are fixed for a bakery in Kumasi?", "Rent", "Flour", "All of the above", "Eggs"),
                draft(1, "Which is a variable cost for a bakery?", "Rent", "Flour", "None of these", "Loan interest"),
                draft(1, "Which pair is right for the bakery's costs?", "Rent", "Flour", "Both A and B", "Salary"),
                draft(1, "Which cost rises with each loaf baked?", "Rent", "Flour", "Insurance", "Licence")),
                List.of());
        assertThat(kept).extracting(Draft::text).containsExactly("Which cost rises with each loaf baked?");
    }

    @Test
    void dropsRepeatsOfTheQuizAndOfEachOtherButNotShortDifferentQuestions() {
        List<String> existing = List.of("A trader in Makola buys 40 bags of rice at GH₵ 300 each. What is the total cost?");
        List<Draft> kept = QualityCheck.keepGood(List.of(
                // the existing question, reworded slightly (same words)
                draft(1, "A trader in Makola buys 40 bags of rice at GH₵ 300 each; what is the total cost?"),
                draft(1, "What does a firm's break-even point tell its manager about sales?"),
                draft(2, "What does a firm's break-even point tell the manager about sales?"),
                draft(2, "Question 1"),
                draft(2, "Question 2")),
                existing);
        assertThat(kept).extracting(Draft::text).containsExactly(
                "What does a firm's break-even point tell its manager about sales?", "Question 1", "Question 2");
        assertThat(QualityCheck.keepGood(List.of(draft(1, "Existing"), draft(1, "Fresh")), List.of("existing")))
                .extracting(Draft::text).containsExactly("Fresh");
    }

    @Test
    void withoutPerLapKeepsTheFirstCountInTheirOwnLaps() {
        List<Draft> drafts = List.of(draft(2, "a"), draft(1, "b"), draft(2, "c"));
        assertThat(QualityCheck.fit(drafts, 2, 2, null)).extracting(Draft::lap).containsExactly(2, 1);
    }

    @Test
    void withPerLapEveryLapGetsExactlyThatMany() {
        List<Draft> drafts = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            drafts.add(draft(1, "q" + i));     // the model put them all in lap 1
        }
        List<Draft> fitted = QualityCheck.fit(drafts, 6, 3, 2);
        assertThat(fitted).extracting(Draft::lap).containsExactly(1, 1, 2, 2, 3, 3);
        assertThat(fitted).extracting(Draft::text).containsExactly("q0", "q1", "q2", "q3", "q4", "q5");
        // too few: the early laps fill first
        assertThat(QualityCheck.fit(drafts.subList(0, 3), 4, 2, 2)).extracting(Draft::lap).containsExactly(1, 1, 2);
    }

    @Test
    void asksForAFewExtra() {
        assertThat(QualityCheck.extra(1)).isEqualTo(2);
        assertThat(QualityCheck.extra(8)).isEqualTo(2);
        assertThat(QualityCheck.extra(12)).isEqualTo(3);
        assertThat(QualityCheck.extra(20)).isEqualTo(5);
    }

    @Test
    void thePromptCarriesTheStyleThePerLapCountAndTheQuestionsNotToRepeat() {
        Prompt p = PromptBuilder.build(new PromptBuilder.Request(new PromptBuilder.Course("BS 101", "Costs", null),
                "topic", "Break-even", 8, "medium", 2, false, "calculation", 3, List.of("Old question one", "Old two")));
        assertThat(p.system()).contains("all of the above").contains("common mistakes").contains("cedis");
        assertThat(p.user()).contains("Write 8 questions").contains("Write 3 for each of laps 1 to 2")
                .contains("Style: every question needs a short calculation")
                .contains("<existing>\n- Old question one\n- Old two\n</existing>")
                .doesNotContain("real-world business situation");
        Prompt mixed = PromptBuilder.build(new PromptBuilder.Request(new PromptBuilder.Course("BS 101", "Costs", null),
                "topic", "Break-even", 4, "easy", 2, true, null, null, List.of()));
        assertThat(mixed.user()).contains("Style: a mix of").contains("Spread them as evenly")
                .doesNotContain("<existing>");
    }

    @Test
    void theRewritePromptCarriesTheQuestionAndTheMode() {
        PromptBuilder.Rewrite base = new PromptBuilder.Rewrite(new PromptBuilder.Course("BS 101", "Costs", null),
                "harder", "What is a fixed cost?", List.of("Rent", "Flour", "Eggs", "Sugar"), "A", "Rent stays.",
                "Fixed costs", true, List.of("Another question"));
        Prompt harder = PromptBuilder.rewrite(base);
        assertThat(harder.user()).contains("<question>\nWhat is a fixed cost?\nA) Rent\nB) Flour")
                .contains("Correct: A").contains("Write 1 harder question").contains("- Another question");
        Prompt easier = PromptBuilder.rewrite(new PromptBuilder.Rewrite(base.course(), "easier", base.text(),
                base.options(), "A", null, null, false, List.of()));
        assertThat(easier.user()).contains("Write 1 easier question").doesNotContain("Explanation:");
        assertThat(PromptBuilder.rewrite(new PromptBuilder.Rewrite(base.course(), "rewrite", base.text(),
                base.options(), "A", null, null, false, List.of())).user()).contains("Write 1 better question");
    }
}
