package com.quiz.analytics;

import com.quiz.analytics.HealthDtos.Count;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** B54: counts rounded to the nearest 5, and alerts that follow the same rules. No database. */
class HealthRoundingTest {

    @Test
    void countsRoundToTheNearest5WithHalfWayUp() {
        assertThat(HealthDtos.rounded(0)).isZero();
        assertThat(HealthDtos.rounded(5)).isEqualTo(5);
        assertThat(HealthDtos.rounded(6)).isEqualTo(5);
        assertThat(HealthDtos.rounded(7)).isEqualTo(5);
        assertThat(HealthDtos.rounded(8)).isEqualTo(10);
        assertThat(HealthDtos.rounded(12)).isEqualTo(10);
        assertThat(HealthDtos.rounded(13)).isEqualTo(15);
        assertThat(HealthDtos.rounded(1_002)).isEqualTo(1_000);
        assertThat(HealthDtos.rounded((Double) null)).isNull();
        assertThat(HealthDtos.rounded(12.5)).isEqualTo(15.0);
        assertThat(HealthDtos.rounded(6.0)).isEqualTo(5.0);
    }

    @Test
    void aShownCountIsAlwaysAMultipleOf5AndASmallGroupStaysHidden() {
        assertThat(Count.of(0, 0)).isEqualTo(new Count(0L, false));
        assertThat(Count.of(12, 3)).isEqualTo(new Count(null, true));
        assertThat(Count.of(4, 4)).isEqualTo(new Count(null, true));
        assertThat(Count.of(5, 5)).isEqualTo(new Count(5L, false));
        assertThat(Count.of(6, 6)).isEqualTo(new Count(5L, false));
        assertThat(Count.of(23, 9)).isEqualTo(new Count(25L, false));
        for (long v = 0; v < 200; v++) {
            assertThat(Count.of(v, 5).value() % 5).isZero();
        }
    }

    @Test
    void subtractingTwoAnswersNoLongerRevealsAHiddenGroup() {
        // 13 people overall and 10 on phones: the 3 others used to show as 13 - 10 = 3
        long all = Count.of(13, 13).value();
        long phones = Count.of(10, 10).value();
        assertThat(all - phones).isEqualTo(5);   // 15 - 10: not the 3 behind it
    }

    @Test
    void anAlertNamesNoNumberWhenFewerThan5AccountsAreBehindIt() {
        String hidden = HealthMonitor.howMany(40, 3, 2, "API errors 'boom'", "", "in the last hour", "usual");
        assertThat(hidden).isEqualTo("A spike of API errors 'boom' in the last hour (fewer than 5 accounts)")
                .doesNotContain("40").doesNotContain("3");
        String shown = HealthMonitor.howMany(43, 12, 7, "API errors 'boom'", "", "in the last hour", "usual");
        assertThat(shown).isEqualTo("45 × API errors 'boom' in the last hour (usual 5)");
        String lecture = HealthMonitor.howMany(22, 4, 1, "check-in refusals", " in lecture 9", "in the last hour",
                "usual per lecture");
        assertThat(lecture).isEqualTo("A spike of check-in refusals in lecture 9 in the last hour (fewer than 5 "
                + "accounts)");
    }
}
