package com.quiz.quiz;

import com.quiz.quiz.RunAutopilot.Step;
import com.quiz.quiz.RunRepository.Due;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/** B21: when the autopilot opens a lap or ends a quiz (the rule alone, no database). */
class RunAutopilotRuleTest {

    static final Duration GRACE = Duration.ofMinutes(1);
    static final Duration IDLE = Duration.ofMinutes(30);
    static final Instant T = Instant.parse("2026-12-08T10:00:00Z");

    /** A 2-lap run whose lap {@code lap} opened at T, check-in closing at T + closeAfter s, a 90 s lap. */
    static Due due(int lap, long closeAfter, int present, int finished, Instant lastAnswer) {
        return new Due(1, 2, lap, T, T.plusSeconds(closeAfter), 90, present, finished, lastAnswer, false);
    }

    static Step at(Due due, long secondsAfterT) {
        return RunAutopilot.decide(due, T.plusSeconds(secondsAfterT), GRACE, IDLE);
    }

    @Test
    void nothingOpensWhileCheckInIsOpenEvenIfEveryoneIsDone() {
        assertThat(at(due(1, 600, 3, 3, null), 599)).isEqualTo(Step.NONE);
        assertThat(at(due(1, 600, 3, 3, null), 600)).isEqualTo(Step.UNLOCK);
    }

    @Test
    void theNextLapOpensWhenEveryoneCheckedInHasFinished() {
        assertThat(at(due(1, 0, 3, 2, null), 10)).isEqualTo(Step.NONE);
        assertThat(at(due(1, 0, 3, 3, null), 10)).isEqualTo(Step.UNLOCK);
    }

    @Test
    void orAtTheLatestOneMinuteAfterTheLapsQuestionTime() {
        // 90 s of questions + 60 s grace from when the lap opened
        assertThat(at(due(1, 0, 3, 1, null), 149)).isEqualTo(Step.NONE);
        assertThat(at(due(1, 0, 3, 1, null), 150)).isEqualTo(Step.UNLOCK);
    }

    @Test
    void theTimeCountsFromCheckInClosingWhenThatIsLater() {
        // lap 1 opened at T, check-in closed at T + 600: the deadline is 600 + 90 + 60
        assertThat(at(due(1, 600, 3, 1, null), 749)).isEqualTo(Step.NONE);
        assertThat(at(due(1, 600, 3, 1, null), 750)).isEqualTo(Step.UNLOCK);
    }

    @Test
    void withNobodyCheckedInOnlyTheTimeCounts() {
        assertThat(at(due(1, 0, 0, 0, null), 100)).isEqualTo(Step.NONE);
        assertThat(at(due(1, 0, 0, 0, null), 150)).isEqualTo(Step.UNLOCK);
    }

    @Test
    void afterTheLastLapTheQuizEndsByTheSameRule() {
        assertThat(at(due(2, 0, 2, 2, null), 5)).isEqualTo(Step.END_LAST_LAP);
        assertThat(at(due(2, 0, 2, 1, null), 150)).isEqualTo(Step.END_LAST_LAP);
        assertThat(at(due(2, 0, 2, 1, null), 30)).isEqualTo(Step.NONE);
    }

    @Test
    void aQuizIdleForThirtyMinutesAfterCheckInEnds() {
        // a very long lap (2 hours of questions), so only idleness can end it
        Due longLap = new Due(1, 2, 1, T, T, 7200, 3, 1, T.plusSeconds(300), false);
        assertThat(RunAutopilot.decide(longLap, T.plusSeconds(300 + 1799), GRACE, IDLE)).isEqualTo(Step.NONE);
        assertThat(RunAutopilot.decide(longLap, T.plusSeconds(300 + 1800), GRACE, IDLE)).isEqualTo(Step.END_IDLE);
        Due noAnswers = new Due(1, 2, 1, T, T, 7200, 3, 0, null, false);
        assertThat(RunAutopilot.decide(noAnswers, T.plusSeconds(1800), GRACE, IDLE)).isEqualTo(Step.END_IDLE);
    }

    @Test
    void b56TheAutopilotNeverStartsAQuizAndEndsOneNeverStartedOnceIdle() {
        Due notStarted = new Due(1, 2, 0, T, T, 90, 3, 3, null, false);
        assertThat(RunAutopilot.decide(notStarted, T.plusSeconds(600), Duration.ofMinutes(1), Duration.ofMinutes(30)))
                .isEqualTo(RunAutopilot.Step.NONE);
        assertThat(RunAutopilot.decide(notStarted, T.plusSeconds(31 * 60), Duration.ofMinutes(1), Duration.ofMinutes(30)))
                .isEqualTo(RunAutopilot.Step.END_IDLE);
    }

    @Test
    void b56WithLecturerLapsTheAutopilotOpensNoLapButStillEndsAfterTheLastOne() {
        Duration grace = Duration.ofMinutes(1);
        Duration idle = Duration.ofMinutes(30);
        Due allDoneLap1 = new Due(1, 2, 1, T, T, 90, 3, 3, T.plusSeconds(60), true);
        assertThat(RunAutopilot.decide(allDoneLap1, T.plusSeconds(100), grace, idle)).isEqualTo(RunAutopilot.Step.NONE);
        Due allDoneLast = new Due(1, 2, 2, T, T, 90, 3, 3, T.plusSeconds(60), true);
        assertThat(RunAutopilot.decide(allDoneLast, T.plusSeconds(100), grace, idle))
                .isEqualTo(RunAutopilot.Step.END_LAST_LAP);
        assertThat(RunAutopilot.decide(allDoneLap1, T.plusSeconds(60 + 31 * 60), grace, idle))
                .isEqualTo(RunAutopilot.Step.END_IDLE);
    }
}
