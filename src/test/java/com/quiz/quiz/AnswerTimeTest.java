package com.quiz.quiz;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** How the server's measured window is split over the answers of one request. */
class AnswerTimeTest {

    private static List<Integer> allot(long window, Integer... claimed) {
        List<Integer> seconds = Arrays.stream(claimed).map(c -> 30).toList();
        return PlayService.allot(window, Arrays.asList(claimed), seconds);
    }

    @Test
    void honestTimesAreKept() {
        assertThat(allot(8_000, 7_600)).containsExactly(7_600);
        assertThat(allot(12_000, 5_000, 6_500)).containsExactly(5_000, 6_500);
    }

    @Test
    void shortClaimsCanTakeOffAtMostTheTolerance() {
        assertThat(allot(20_000, 300)).containsExactly(17_500);
        assertThat(allot(20_000, 300, 300)).containsExactly(300, 17_200);
    }

    @Test
    void theFloorAppliesToTheWholeRequestNotJustItsLastAnswer() {
        // 60 s on the server, two 30 s questions: claiming 300 ms on the first can't bank it
        assertThat(allot(60_000, 300, 300)).containsExactly(27_500, 30_000);
        assertThat(allot(90_000, 300, 300)).containsExactly(30_000, 30_000);
        assertThat(allot(40_000, 300, 300, 300).stream().mapToInt(Integer::intValue).sum()).isEqualTo(37_500);
    }

    @Test
    void aPauseForTheRightOrWrongPopUpCostsNothing() {
        // B22: 6 s on the question, then a 900 ms pop-up and up to 1.6 s of network before the server hears
        assertThat(allot(6_000 + 900 + 1_600, 6_000)).containsExactly(6_000);
        // anything beyond the tolerance is still the student's time
        assertThat(allot(6_000 + 900 + 2_600, 6_000)).containsExactly(7_000);
    }

    @Test
    void longClaimsAreCutToTheWindowAndTheQuestionTime() {
        assertThat(allot(5_000, 60_000)).containsExactly(5_000);
        assertThat(allot(90_000, 60_000)).containsExactly(30_000);
        assertThat(allot(200, 9_000)).containsExactly(200);
    }

    @Test
    void answersWithoutAClientTimeShareTheWindow() {
        assertThat(allot(9_000, null, null, null)).containsExactly(3_000, 3_000, 3_000);
    }

    @Test
    void classmatesNeverSeeAnIndexNumber() {
        RankingService.Entry gone = new RankingService.Entry(7, null, "PG1234567", 1, 1, 900, 1);
        assertThat(RankingService.displayFor(gone, 8)).isEqualTo("Student");
        assertThat(RankingService.displayFor(gone, 7)).isEqualTo("PG1234567");
        RankingService.Entry named = new RankingService.Entry(7, "Ama Serwaa Owusu", "PG1234567", 1, 1, 900, 1);
        assertThat(RankingService.displayFor(named, 8)).isEqualTo("Ama O.");
    }
}
