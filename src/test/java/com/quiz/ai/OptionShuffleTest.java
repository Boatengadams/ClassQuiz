package com.quiz.ai;

import com.quiz.ai.DraftParser.Draft;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Shuffling each AI draft's options keeps the correct answer right. */
class OptionShuffleTest {

    private static Draft draft(int i) {
        return new Draft(1, "Costs", "Question " + i, List.of("right " + i, "wrong a", "wrong b", "wrong c"), "A", null);
    }

    @Test
    void theCorrectLetterFollowsItsOption() {
        SplittableRandom random = new SplittableRandom(7);
        for (int i = 0; i < 200; i++) {
            Draft d = new Draft(2, "t", "q", List.of("w1", "w2", "right", "w3"), "C", "because");
            Draft s = OptionShuffle.shuffle(d, random);
            assertThat(s.options()).containsExactlyInAnyOrderElementsOf(d.options());
            assertThat(s.options().get("ABCD".indexOf(s.correct()))).isEqualTo("right");
            assertThat(s).extracting(Draft::lap, Draft::topic, Draft::text, Draft::explanation)
                    .containsExactly(2, "t", "q", "because");
        }
    }

    @Test
    void twentyQuestionsDontAllKeepTheirOriginalOrder() {
        List<Draft> drafts = IntStream.range(0, 20).mapToObj(OptionShuffleTest::draft).toList();
        List<Draft> shuffled = OptionShuffle.shuffleAll(drafts, new SecureRandom());

        long unchanged = IntStream.range(0, 20)
                .filter(i -> shuffled.get(i).options().equals(drafts.get(i).options()))
                .count();
        assertThat(unchanged).isLessThan(20);
        // the answers no longer all sit at A
        assertThat(shuffled.stream().map(Draft::correct).distinct().count()).isGreaterThan(1);
        for (int i = 0; i < 20; i++) {
            Draft s = shuffled.get(i);
            assertThat(s.options().get("ABCD".indexOf(s.correct()))).isEqualTo("right " + i);
        }
    }

    @Test
    void everyPositionIsReachable() {
        SplittableRandom random = new SplittableRandom(1);
        var letters = IntStream.range(0, 400).mapToObj(i -> OptionShuffle.shuffle(draft(i), random).correct())
                .distinct().sorted().toList();
        assertThat(letters).containsExactly("A", "B", "C", "D");
    }
}
