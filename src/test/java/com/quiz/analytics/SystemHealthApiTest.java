package com.quiz.analytics;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * B42: System health. Each test works on its own day in the past, so other tests' events (sent "now") don't mix in.
 */
class SystemHealthApiTest extends MariaDbTestBase {

    private static final AtomicLong IDS = new AtomicLong(0xB42_000_000L);

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired HealthMonitor monitor;
    @Autowired DailyTotals totals;
    @Autowired PushOutcomes pushes;

    String admin;
    String lecturer;
    LocalDate today;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM health_alerts");
        jdbc.update("DELETE FROM health_alert_pushes");
        jdbc.update("DELETE FROM health_checks");
        pushes.clear();
        admin = TestAuth.adminBearer(jwt, jdbc);
        lecturer = TestAuth.bearer(jwt, TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b42"), "pw-123456789"),
                "LECTURER");
        today = LocalDate.now(ZoneOffset.UTC);
    }

    // ---- helpers ----------------------------------------------------------------------------------------------

    static String newId() {
        return String.format("%032x", IDS.incrementAndGet());
    }

    void event(String id, String name, Instant at, String code, String screen, Integer ms, Long lecture,
               String device) {
        jdbc.update("INSERT INTO analytics_events (analytics_id, session_id, name, at, screen, code, duration_ms, "
                + "lecture_session_id, device_class, os, os_major, browser, browser_major, installed, app_version) "
                + "VALUES (?, 'b42-session', ?, ?, ?, ?, ?, ?, ?, 'android', 14, 'chrome', 131, FALSE, 'test')",
                id, name, Timestamp.from(at), screen, code, ms, lecture, device);
    }

    void events(int accounts, String name, Instant at, String code) {
        for (int i = 0; i < accounts; i++) {
            event(newId(), name, at, code, "checkin", null, null, "phone");
        }
    }

    Instant noon(LocalDate day) {
        return day.atTime(12, 0).toInstant(ZoneOffset.UTC);
    }

    String range(LocalDate day) {
        return "?from=" + day + "&to=" + day;
    }

    // ---- access and privacy -----------------------------------------------------------------------------------

    @Test
    void onlyAdminsSeeSystemHealth() throws Exception {
        for (String path : List.of("overview", "funnels", "difficulties", "speed", "devices", "visits", "alerts")) {
            mvc.perform(get("/admin/health/" + path)).andExpect(status().isUnauthorized());
            mvc.perform(get("/admin/health/" + path).header("Authorization", lecturer))
                    .andExpect(status().isForbidden());
            mvc.perform(get("/admin/health/" + path).header("Authorization", admin)).andExpect(status().isOk());
        }
    }

    @Test
    void groupsOfFewerThan5AccountsAreHiddenAndIdsNeverReturned() throws Exception {
        LocalDate day = today.minusDays(40);
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            String id = newId();
            ids.add(id);
            event(id, "student.checkin_refused", noon(day), "outside_venue_b42", "checkin", null, null, "phone");
        }
        String body = mvc.perform(get("/admin/health/difficulties" + range(day)).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].code").value("outside_venue_b42"))
                .andExpect(jsonPath("$.items[0].events.value").doesNotExist())
                .andExpect(jsonPath("$.items[0].events.fewerThan5").value(true))
                .andExpect(jsonPath("$.items[0].accounts.fewerThan5").value(true))
                .andReturn().getResponse().getContentAsString();
        for (String id : ids) {
            assertThat(body).doesNotContain(id);
        }
        event(newId(), "student.checkin_refused", noon(day), "outside_venue_b42", "checkin", null, null, "phone");
        mvc.perform(get("/admin/health/difficulties" + range(day)).header("Authorization", admin))
                .andExpect(jsonPath("$.items[0].events.value").value(5))
                .andExpect(jsonPath("$.items[0].events.fewerThan5").value(false))
                .andExpect(jsonPath("$.items[0].screen").value("checkin"))
                .andExpect(jsonPath("$.items[0].trend[0].day").value(day.toString()))
                .andExpect(jsonPath("$.items[0].trend[0].events.value").value(5));
        // the same small group is hidden on the devices page too
        mvc.perform(get("/admin/health/devices?from=" + today.minusDays(41) + "&to=" + today.minusDays(41))
                        .header("Authorization", admin))
                .andExpect(jsonPath("$.activeAccounts.value").value(0));
    }

    @Test
    void funnelsCountAccountsPerStepWithTheDropOff() throws Exception {
        LocalDate day = today.minusDays(42);
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            ids.add(newId());
        }
        for (int i = 0; i < 10; i++) {
            event(ids.get(i), "student.linked", noon(day), null, null, null, null, "phone");
        }
        for (int i = 0; i < 8; i++) {
            event(ids.get(i), "student.passkey_added", noon(day), null, null, null, null, "phone");
            event(ids.get(i), "student.checkin_ok", noon(day), null, null, null, 4242L, "phone");
        }
        for (int i = 0; i < 6; i++) {
            event(ids.get(i), "quiz.lap_loaded", noon(day), "lap1", null, null, null, "phone");
            event(ids.get(i), "quiz.lap_loaded", noon(day), "lap2", null, null, null, "phone");
        }
        for (int i = 0; i < 2; i++) {
            event(ids.get(i), "quiz.results_seen", noon(day), null, null, null, null, "phone");
        }
        mvc.perform(get("/admin/health/funnels" + range(day)).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.funnels[0].name").value("student"))
                .andExpect(jsonPath("$.funnels[0].steps[0].accounts.value").value(10))
                .andExpect(jsonPath("$.funnels[0].steps[0].dropOffPercent").doesNotExist())
                // B54: 10 → 8 is shown as 10 → 10 (8 rounds to 10), so no drop-off
                .andExpect(jsonPath("$.funnels[0].steps[1].accounts.value").value(10))
                .andExpect(jsonPath("$.funnels[0].steps[1].dropOffPercent").value(0.0))
                .andExpect(jsonPath("$.funnels[0].steps[3].accounts.value").value(5))   // 6 rounds to 5
                .andExpect(jsonPath("$.funnels[0].steps[4].accounts.fewerThan5").value(true))
                .andExpect(jsonPath("$.funnels[0].steps[4].dropOffPercent").doesNotExist())
                .andExpect(jsonPath("$.funnels[1].name").value("lecturer"))
                .andExpect(jsonPath("$.funnels[1].steps[0].accounts.value").value(0));
        // filters: phones only keeps them; desktops only has none
        mvc.perform(get("/admin/health/funnels" + range(day) + "&device=desktop").header("Authorization", admin))
                .andExpect(jsonPath("$.funnels[0].steps[0].accounts.value").value(0));
        mvc.perform(get("/admin/health/funnels" + range(day) + "&lectureSessionId=4242&installed=false")
                        .header("Authorization", admin))
                .andExpect(jsonPath("$.funnels[0].steps[2].accounts.value").value(10))   // B54: 8 → 10
                .andExpect(jsonPath("$.funnels[0].steps[0].accounts.value").value(0));
    }

    @Test
    void filtersAreChecked() throws Exception {
        for (String query : List.of("?from=" + today.minusDays(91), "?to=" + today.plusDays(1),
                "?from=" + today + "&to=" + today.minusDays(1), "?from=yesterday", "?device=tv",
                "?courseId=abc", "?lectureSessionId=-1")) {
            mvc.perform(get("/admin/health/funnels" + query).header("Authorization", admin))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("validation_failed"));
        }
        mvc.perform(get("/admin/health/speed?from=" + today.minusDays(90)).header("Authorization", admin))
                .andExpect(status().isOk());
    }

    @Test
    void speedHasVitalsPerDeviceApiTimePerRouteAndSlowestScreens() throws Exception {
        LocalDate day = today.minusDays(43);
        for (int i = 1; i <= 10; i++) {
            event(newId(), "vitals.lcp", noon(day), null, "lecturer/courses/id", i * 100, null, "phone");
        }
        for (int i = 1; i <= 3; i++) {
            event(newId(), "vitals.lcp", noon(day), null, "admin", 9000, null, "desktop");
        }
        Timestamp minute = Timestamp.from(noon(day));
        jdbc.update("INSERT INTO api_timings (route, method, minute, status_class, requests, total_ms, max_ms, le_50, "
                + "le_100, le_250, le_500, le_1000, le_2500, over_2500) VALUES ('/b42/{id}', 'GET', ?, 2, 100, 9000, "
                + "3000, 50, 40, 0, 0, 0, 0, 10)", minute);
        mvc.perform(get("/admin/health/speed" + range(day)).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vitals[?(@.deviceClass == 'phone')].p50").value(hasItem(550)))
                .andExpect(jsonPath("$.vitals[?(@.deviceClass == 'phone')].samples.value").value(hasItem(10)))
                // 3 desktop accounts: hidden, with no timings
                .andExpect(jsonPath("$.vitals[?(@.deviceClass == 'desktop')].samples.fewerThan5").value(hasItem(true)))
                .andExpect(jsonPath("$.vitals[?(@.deviceClass == 'desktop')].p95").value(hasItem((Object) null)))
                .andExpect(jsonPath("$.routes[?(@.route == '/b42/{id}')].p50Ms").value(hasItem(50)))
                .andExpect(jsonPath("$.routes[?(@.route == '/b42/{id}')].p95Ms").value(hasItem(3000)))
                .andExpect(jsonPath("$.slowestScreens[0].screen").value("lecturer/courses/id"))
                .andExpect(jsonPath("$.slowestScreens.length()").value(1));
    }

    @Test
    void devicesShowFamiliesInstalledShareAndUtcHours() throws Exception {
        LocalDate day = today.minusDays(44);
        for (int i = 0; i < 6; i++) {
            event(newId(), "app.open", day.atTime(9, 30).toInstant(ZoneOffset.UTC), null, null, null, null, "phone");
        }
        mvc.perform(get("/admin/health/devices" + range(day)).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.os[0].name").value("android"))
                .andExpect(jsonPath("$.os[0].accounts.value").value(5))   // B54: 6 rounds to 5
                .andExpect(jsonPath("$.browsers[0].name").value("chrome"))
                .andExpect(jsonPath("$.installed[0].name").value("browser"))
                .andExpect(jsonPath("$.activeAccounts.value").value(5))
                .andExpect(jsonPath("$.hourly[0].weekday").value(day.getDayOfWeek().getValue()))
                .andExpect(jsonPath("$.hourly[0].hour").value(9))
                .andExpect(jsonPath("$.hourly[0].events.value").value(5));
    }

    // ---- daily totals and overview ----------------------------------------------------------------------------

    @Test
    void overviewComparesTodayWithTheMedianOfTheLast4SameWeekdays() throws Exception {
        int[] counts = {10, 20, 30, 40};
        for (int w = 0; w < 4; w++) {
            LocalDate d = today.minusDays(7L * (w + 1));
            events(counts[w], "student.checkin_ok", noon(d).minus(Duration.ofHours(4)), null);
            totals.write(d);
        }
        assertThat(jdbc.queryForObject("SELECT events FROM analytics_daily WHERE day = ? AND name = "
                + "'student.checkin_ok' AND device_class = 'all'", Integer.class, today.minusDays(7))).isEqualTo(10);
        assertThat(jdbc.queryForObject("SELECT accounts FROM analytics_daily WHERE day = ? AND name = '_active'",
                Integer.class, today.minusDays(28))).isGreaterThanOrEqualTo(40);
        mvc.perform(get("/admin/health/overview").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.date").value(today.toString()))
                .andExpect(jsonPath("$.metrics.length()").value(7))
                .andExpect(jsonPath("$.metrics[?(@.key == 'checkIns')].usual").value(hasItem(25.0)))
                .andExpect(jsonPath("$.metrics[?(@.key == 'uptimePercent')]").exists());
        // rewriting a day replaces it
        totals.write(today.minusDays(7));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM analytics_daily WHERE day = ? AND name = "
                + "'student.checkin_ok' AND device_class = 'all'", Integer.class, today.minusDays(7))).isOne();
    }

    @Test
    void theUsualLeavesOutADayWithFewerThan5AccountsBehindIt() throws Exception {
        // B54: 10, 20, 2 (two accounts) and 30 check-ins on the last 4 same weekdays; the 2-account day is left
        // out, so the usual is the median of 10, 20 and 30 (20), not of all four (15)
        int[] counts = {10, 20, 2, 30};
        // the overview always reads the same 4 weekdays, which the test above uses too: start and end without them
        clearCheckInsOnTheLast4Weekdays();
        try {
            for (int w = 0; w < 4; w++) {
                LocalDate d = today.minusDays(7L * (w + 1));
                events(counts[w], "student.checkin_ok", noon(d).minus(Duration.ofHours(4)), null);
                totals.write(d);
            }
            mvc.perform(get("/admin/health/overview").header("Authorization", admin))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.metrics[?(@.key == 'checkIns')].usual").value(hasItem(20.0)));
        } finally {
            clearCheckInsOnTheLast4Weekdays();
        }
    }

    private void clearCheckInsOnTheLast4Weekdays() {
        for (int w = 1; w <= 4; w++) {
            LocalDate d = today.minusDays(7L * w);
            jdbc.update("DELETE FROM analytics_events WHERE name = 'student.checkin_ok' AND at >= ? AND at < ?",
                    java.sql.Timestamp.from(d.atStartOfDay(ZoneOffset.UTC).toInstant()),
                    java.sql.Timestamp.from(d.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant()));
            totals.write(d);
        }
    }

    @Test
    void totalsAreKept400DaysAndChecks90() {
        jdbc.update("INSERT INTO analytics_daily (day, name, code, device_class, events, accounts) VALUES "
                + "(?, 'app.open', '', 'all', 1, 1), (?, 'app.open', '', 'all', 1, 1)",
                today.minusDays(401), today.minusDays(399));
        monitor.record(Instant.now().minus(Duration.ofDays(91)), true, 1);
        monitor.record(Instant.now().minus(Duration.ofDays(89)), true, 1);
        totals.purge(Instant.now());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM analytics_daily WHERE day = ?", Integer.class,
                today.minusDays(401))).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM analytics_daily WHERE day = ?", Integer.class,
                today.minusDays(399))).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM health_checks", Integer.class)).isOne();
    }

    // ---- alert rules ------------------------------------------------------------------------------------------

    List<String> openKeys(String rule) {
        return jdbc.queryForList("SELECT alert_key FROM health_alerts WHERE rule = ? AND cleared_at IS NULL",
                String.class, rule);
    }

    @Test
    void aSpikeAt3TimesTheUsualFiresAndClearsAndIsPushedOnce() {
        Instant now = noon(today.minusDays(50));
        events(12, "api.error", now.minus(Duration.ofMinutes(30)), "boom_b42");
        assertThat(monitor.evaluate(now)).contains("spike");
        assertThat(openKeys("spike")).containsExactly("api.error:boom_b42");
        // still firing 5 minutes later: the same alert, not pushed again
        assertThat(monitor.evaluate(now.plus(Duration.ofMinutes(5)))).doesNotContain("spike");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM health_alerts", Integer.class)).isOne();
        // another code 10 minutes later opens a new alert, but the rule pushed under an hour ago
        events(15, "api.error", now.plus(Duration.ofMinutes(5)), "other_b42");
        assertThat(monitor.evaluate(now.plus(Duration.ofMinutes(10)))).doesNotContain("spike");
        assertThat(openKeys("spike")).contains("api.error:other_b42");
        // two hours on, nothing fires: both close
        monitor.evaluate(now.plus(Duration.ofHours(2)));
        assertThat(openKeys("spike")).isEmpty();
        // over an hour after the last push, a new spike is pushed again
        events(11, "screen.error", now.plus(Duration.ofMinutes(150)), "late_b42");
        assertThat(monitor.evaluate(now.plus(Duration.ofMinutes(160)))).contains("spike");
    }

    @Test
    void aSpikeNeedsTheMinimumAnd3TimesTheUsual() {
        Instant now = noon(today.minusDays(51));
        events(9, "api.error", now.minus(Duration.ofMinutes(10)), "few_b42");   // under 10
        for (int week = 1; week <= 4; week++) {   // usual 5 for this hour: 12 < 15
            events(5, "api.error", now.minus(Duration.ofDays(7L * week)).minus(Duration.ofMinutes(10)), "usual_b42");
        }
        events(12, "api.error", now.minus(Duration.ofMinutes(10)), "usual_b42");
        monitor.evaluate(now);
        assertThat(openKeys("spike")).isEmpty();
        events(3, "api.error", now.minus(Duration.ofMinutes(5)), "usual_b42");   // 15 = 3 × 5
        monitor.evaluate(now);
        assertThat(openKeys("spike")).containsExactly("api.error:usual_b42");
    }

    @Test
    void oneLecturesRefusalsCanSpike() {
        Instant now = noon(today.minusDays(52));
        for (int i = 0; i < 10; i++) {
            String code = "c" + i + "_b42";   // spread over codes, so only the lecture rule fires
            event(newId(), "student.checkin_refused", now.minus(Duration.ofMinutes(20)), code, "checkin", null,
                    777_042L, "phone");
        }
        monitor.evaluate(now);
        assertThat(openKeys("spike")).containsExactly("lecture:777042");
    }

    void timing(Instant minute, int requests, int slow) {
        jdbc.update("INSERT INTO api_timings (route, method, minute, status_class, requests, total_ms, max_ms, le_50, "
                + "le_100, le_250, le_500, le_1000, le_2500, over_2500) VALUES ('/b42', 'GET', ?, 2, ?, 0, 900, ?, 0, "
                + "0, 0, ?, 0, 0)", Timestamp.from(minute), requests, requests - slow, slow);
    }

    @Test
    void slowApiNeedsP95Over500MsInEachOfTheLast5Minutes() {
        Instant now = noon(today.minusDays(53)).plusSeconds(20);
        Instant end = now.truncatedTo(ChronoUnit.MINUTES);
        for (int i = 2; i <= 5; i++) {
            timing(end.minus(Duration.ofMinutes(i)), 20, 10);
        }
        timing(end.minus(Duration.ofMinutes(1)), 20, 0);   // one quick minute: no alert
        monitor.evaluate(now);
        assertThat(openKeys("slow_api")).isEmpty();
        jdbc.update("UPDATE api_timings SET le_50 = 10, le_1000 = 10 WHERE route = '/b42' AND minute = ?",
                Timestamp.from(end.minus(Duration.ofMinutes(1))));
        assertThat(monitor.evaluate(now)).contains("slow_api");
        assertThat(openKeys("slow_api")).containsExactly("api");
    }

    @Test
    void healthChecksAlertOnTwoFailuresOrAGap() throws Exception {
        Instant now = Instant.now();
        monitor.record(now.minus(Duration.ofMinutes(5)), false, 1500);
        monitor.record(now, true, 3);
        monitor.evaluate(now);
        assertThat(openKeys("health_check")).isEmpty();
        monitor.record(now.plusSeconds(1), false, 2000);
        monitor.record(now.plusSeconds(2), false, 2000);
        assertThat(monitor.evaluate(now.plusSeconds(3))).contains("health_check");
        assertThat(openKeys("health_check")).containsExactly("database");
        mvc.perform(get("/admin/health/alerts").header("Authorization", admin))
                .andExpect(jsonPath("$[0].rule").value("health_check"))
                .andExpect(jsonPath("$[0].key").value("database"))
                .andExpect(jsonPath("$[0].active").value(true));
        // the server was down for 30 minutes
        monitor.record(now.plus(Duration.ofMinutes(30)), true, 2);
        monitor.evaluate(now.plus(Duration.ofMinutes(30)));
        assertThat(openKeys("health_check")).containsExactly("gap");
        // the real check records a passing row
        monitor.check(now.plus(Duration.ofMinutes(35)));
        assertThat(jdbc.queryForObject("SELECT ok FROM health_checks ORDER BY checked_at DESC LIMIT 1",
                Boolean.class)).isTrue();
        monitor.evaluate(now.plus(Duration.ofMinutes(35)));
        assertThat(openKeys("health_check")).isEmpty();
    }

    @Test
    void pushFailuresOver20PercentOfAtLeast20Sends() {
        Instant now = noon(today.minusDays(54));
        pushes.record(now.minus(Duration.ofMinutes(10)), 17, 2);   // 19 sends: too few
        monitor.evaluate(now);
        assertThat(openKeys("push_failures")).isEmpty();
        pushes.record(now.minus(Duration.ofMinutes(9)), 1, 0);   // 20 sends, 10 %: fine
        monitor.evaluate(now);
        assertThat(openKeys("push_failures")).isEmpty();
        pushes.record(now.minus(Duration.ofMinutes(8)), 0, 4);   // 6 of 24 = 25 %
        assertThat(monitor.evaluate(now)).contains("push_failures");
        // over an hour later the sends have aged out
        monitor.evaluate(now.plus(Duration.ofMinutes(70)));
        assertThat(openKeys("push_failures")).isEmpty();
    }
}
