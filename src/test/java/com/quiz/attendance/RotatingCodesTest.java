package com.quiz.attendance;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** B55: the rotating code for each interval. */
class RotatingCodesTest {

    static final Instant OPEN = Instant.parse("2026-12-25T09:00:00Z");

    @Test
    void theSameSecretAndIntervalAlwaysGiveTheSameSixLetterCode() {
        String code = RotatingCodes.code("secret-one", 3);
        assertThat(code).matches("^[A-HJKMNP-Z2-9]{6}$").isEqualTo(RotatingCodes.code("secret-one", 3));
        assertThat(RotatingCodes.code("secret-two", 3)).isNotEqualTo(code);
    }

    @Test
    void eachIntervalHasItsOwnCode() {
        Set<String> codes = new HashSet<>();
        for (long slot = 0; slot < 200; slot++) {
            codes.add(RotatingCodes.code("secret-one", slot));
        }
        assertThat(codes).hasSizeGreaterThan(195);
    }

    @Test
    void slotsAndChangesCountWholeIntervalsFromTheOpening() {
        assertThat(RotatingCodes.slot(OPEN, 60, OPEN.minusSeconds(5))).isZero();
        assertThat(RotatingCodes.slot(OPEN, 60, OPEN.plusSeconds(59))).isZero();
        assertThat(RotatingCodes.slot(OPEN, 60, OPEN.plusSeconds(60))).isEqualTo(1);
        assertThat(RotatingCodes.changesAt(OPEN, 60, OPEN.plusSeconds(61))).isEqualTo(OPEN.plusSeconds(120));
    }

    @Test
    void theCurrentAndPreviousCodesAreAcceptedAndTheFewBeforeThemAreExpired() {
        Instant at = OPEN.plusSeconds(5 * 30 + 1);   // slot 5
        String s = "secret-one";
        assertThat(RotatingCodes.accepts(s, OPEN, 30, at, RotatingCodes.code(s, 5))).isTrue();
        assertThat(RotatingCodes.accepts(s, OPEN, 30, at, RotatingCodes.code(s, 4))).isTrue();
        assertThat(RotatingCodes.accepts(s, OPEN, 30, at, RotatingCodes.code(s, 3))).isFalse();
        assertThat(RotatingCodes.expired(s, OPEN, 30, at, RotatingCodes.code(s, 3))).isTrue();
        assertThat(RotatingCodes.expired(s, OPEN, 30, at, RotatingCodes.code(s, 0))).isTrue();
        assertThat(RotatingCodes.expired(s, OPEN, 30, at, RotatingCodes.code(s, 4))).isFalse();
        assertThat(RotatingCodes.expired(s, OPEN, 30, OPEN.plusSeconds(10 * 30), RotatingCodes.code(s, 0))).isFalse();
    }
}
