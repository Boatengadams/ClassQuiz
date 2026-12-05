package com.quiz.attendance;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The in-memory match of identical raw check-in points. */
class SamePointsTest {

    @Test
    void matchesOnlyTheExactPointInTheSameSessionFromAnotherStudent() {
        SamePoints points = new SamePoints();
        assertThat(points.record(1, 10, 6.6744123, -1.5725876)).isEmpty();
        // the same student again (a retry) is not a match
        assertThat(points.record(1, 10, 6.6744123, -1.5725876)).isEmpty();
        // another student at the identical point
        assertThat(points.record(1, 11, 6.6744123, -1.5725876)).contains(10L);
        // a third one is matched to the first
        assertThat(points.record(1, 12, 6.6744123, -1.5725876)).contains(10L);
        // a different session, or a point that differs only past the 3rd decimal, is not
        assertThat(points.record(2, 11, 6.6744123, -1.5725876)).isEmpty();
        assertThat(points.record(1, 13, 6.6744124, -1.5725876)).isEmpty();
        // -0.0 and 0.0 are the same point
        assertThat(points.record(3, 20, 0.0, 5.0)).isEmpty();
        assertThat(points.record(3, 21, -0.0, 5.0)).contains(20L);
    }
}
