package com.quiz.identity;

import com.quiz.common.ApiException;
import com.quiz.common.AuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** The failed-login rules on their own, with a clock the test moves and a sleeper that only records. */
class LoginThrottleTest {

    /** A clock the test can move forward. */
    static final class MovableClock extends Clock {
        Instant now = Instant.parse("2026-12-04T09:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final MovableClock clock = new MovableClock();
    private final AuditService audit = mock(AuditService.class);
    private final List<Duration> waits = new ArrayList<>();
    private LoginThrottle throttle;

    @BeforeEach
    void setUp() {
        throttle = new LoginThrottle(clock, audit);
        throttle.sleeper = waits::add;
    }

    @Test
    void blocksAPairAfterTenFailuresUntilTheOldestLeavesTheWindow() {
        for (int i = 0; i < 9; i++) {
            throttle.beforeAttempt("a@uni.test", "1.1.1.1");
            throttle.failed("a@uni.test", "1.1.1.1");
            clock.now = clock.now.plusSeconds(10);
        }
        throttle.beforeAttempt("a@uni.test", "1.1.1.1");   // 9 failures: still allowed
        throttle.failed("a@uni.test", "1.1.1.1");

        assertThatThrownBy(() -> throttle.beforeAttempt("a@uni.test", "1.1.1.1"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.code()).isEqualTo("login_rate_limited");
                    assertThat(((Number) e.details().get("retryAfterSeconds")).longValue())
                            .isBetween(1L, LoginThrottle.WINDOW.toSeconds());
                });
        assertThatCode(() -> throttle.beforeAttempt("a@uni.test", "2.2.2.2")).doesNotThrowAnyException();
        assertThatCode(() -> throttle.beforeAttempt("b@uni.test", "1.1.1.1")).doesNotThrowAnyException();

        // 15 minutes after the first failure it drops out, and one more try is allowed
        clock.now = Instant.parse("2026-12-04T09:15:00Z");
        assertThatCode(() -> throttle.beforeAttempt("a@uni.test", "1.1.1.1")).doesNotThrowAnyException();
    }

    @Test
    void aCorrectPasswordClearsOnlyThatAddressesFailures() {
        for (int i = 0; i < 9; i++) {
            throttle.failed("a@uni.test", "1.1.1.1");
            throttle.failed("a@uni.test", "2.2.2.2");
        }
        throttle.succeeded("a@uni.test", "1.1.1.1");
        throttle.failed("a@uni.test", "1.1.1.1");
        throttle.failed("a@uni.test", "2.2.2.2");
        assertThatCode(() -> throttle.beforeAttempt("a@uni.test", "1.1.1.1")).doesNotThrowAnyException();
        assertThatThrownBy(() -> throttle.beforeAttempt("a@uni.test", "2.2.2.2")).isInstanceOf(ApiException.class);
    }

    @Test
    void slowsAnEmailDownAfterTwentyFailuresWithADoublingCappedDelayButNeverBlocks() {
        for (int i = 0; i < 19; i++) {
            throttle.failed("a@uni.test", "10.0.0." + i);   // a different address each time: no pair is blocked
        }
        assertThat(throttle.delayFor("a@uni.test", clock.now)).isZero();
        List<Long> delays = new ArrayList<>();
        for (int i = 19; i < 30; i++) {
            throttle.failed("a@uni.test", "10.0.0." + i);
            delays.add(throttle.delayFor("a@uni.test", clock.now).toSeconds());
        }
        assertThat(delays).containsExactly(1L, 2L, 4L, 8L, 16L, 30L, 30L, 30L, 30L, 30L, 30L);

        // the real lecturer, from a fresh address, is slowed but not refused
        assertThatCode(() -> throttle.beforeAttempt("a@uni.test", "192.168.1.5")).doesNotThrowAnyException();
        assertThat(waits).containsExactly(Duration.ofSeconds(30));
        // other emails are untouched
        assertThat(throttle.delayFor("b@uni.test", clock.now)).isZero();
        // and the slowdown ends once the failures leave the window
        clock.now = clock.now.plus(LoginThrottle.WINDOW).plusSeconds(1);
        assertThat(throttle.delayFor("a@uni.test", clock.now)).isZero();
    }

    @Test
    void groupsIpv6AddressesByTheirSlash64() {
        assertThat(LoginThrottle.addressGroup("2001:db8:aa:bb::1"))
                .isEqualTo(LoginThrottle.addressGroup("2001:db8:aa:bb:ffff:ffff:ffff:ffff"))
                .isEqualTo("2001:0db8:00aa:00bb::/64");
        assertThat(LoginThrottle.addressGroup("2001:db8:aa:bc::1")).isNotEqualTo("2001:0db8:00aa:00bb::/64");
        assertThat(LoginThrottle.addressGroup("192.0.2.4")).isEqualTo("192.0.2.4");
        assertThat(LoginThrottle.addressGroup(null)).isEmpty();

        for (int i = 0; i < 10; i++) {
            throttle.failed("a@uni.test", "2001:db8:aa:bb::" + Integer.toHexString(i + 1));
        }
        assertThatThrownBy(() -> throttle.beforeAttempt("a@uni.test", "2001:db8:aa:bb::beef"))
                .isInstanceOf(ApiException.class);
        assertThatCode(() -> throttle.beforeAttempt("a@uni.test", "2001:db8:aa:cc::1")).doesNotThrowAnyException();
    }

    @Test
    void writesOneAuditAlertWhenAnEmailReachesTwentyFailures() {
        for (int i = 0; i < 25; i++) {
            throttle.failed("a@uni.test", "10.0.0." + i);
        }
        verify(audit, times(1)).record(any(), eq("login.alert"), eq("email:a@uni.test"), anyString(), anyMap());
    }
}
