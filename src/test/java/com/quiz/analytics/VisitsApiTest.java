package com.quiz.analytics;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B54: visits, navigation and clicks. Only this class makes these events; each test starts without any. */
class VisitsApiTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;
    @Autowired DailyTotals totals;
    @Autowired VisitQueries visitQueries;

    String admin;
    LocalDate day;

    @BeforeEach
    @AfterEach
    void noVisits() {
        visitQueries.forget();   // B54: answers are reused for 5 minutes; each test asks about its own views
        jdbc.update("DELETE FROM analytics_events WHERE name IN ('screen.view', 'ui.click')");
        jdbc.update("DELETE FROM analytics_daily WHERE name IN ('screen.view', 'ui.click', '_visits')");
        admin = TestAuth.adminBearer(jwt, jdbc);
        day = LocalDate.now(ZoneOffset.UTC).minusDays(60);
    }

    static String newId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    static List<String> ids(int n) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(newId());
        }
        return out;
    }

    Instant at(String time) {
        return Instant.parse(day + "T" + time + "Z");
    }

    void event(String id, String name, Instant at, String screen, String code, String device, boolean installed) {
        jdbc.update("INSERT INTO analytics_events (analytics_id, session_id, name, at, screen, code, device_class, os, "
                + "browser, installed, app_version) VALUES (?, ?, ?, ?, ?, ?, ?, 'android', 'chrome', ?, 'test')",
                id, "b54-" + UUID.randomUUID(), name, Timestamp.from(at), screen, code, device, installed);
    }

    void view(String id, Instant at, String screen) {
        event(id, "screen.view", at, screen, null, "phone", false);
    }

    JsonNode visits(String query) throws Exception {
        return mapper.readTree(body(query));
    }

    String body(String query) throws Exception {
        return mvc.perform(get("/admin/health/visits" + query).header("Authorization", admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    String onDay() {
        return "?from=" + day + "&to=" + day;
    }

    // ---- collecting -------------------------------------------------------------------------------------------

    private Map<String, Object> sent(String name, String screen, String code) {
        Map<String, Object> e = new HashMap<>(Map.of("name", name, "at", Instant.now().toString(),
                "courseId", "7", "lectureSessionId", "42", "durationMs", 5));
        if (screen != null) {
            e.put("screen", screen);
        }
        if (code != null) {
            e.put("code", code);
        }
        return e;
    }

    @Test
    void onlyListedClicksAndNamedScreensAreKeptWithoutCourseOrLecture() throws Exception {
        String lecturer = TestAuth.bearer(jwt, TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b54"),
                "pw-123456789"), "LECTURER");
        Map<String, Object> batch = Map.of("sessionId", "session-b54", "appVersion", "1.0", "device",
                Map.of("class", "phone", "os", "android", "browser", "chrome", "installed", false), "events",
                List.of(sent("screen.view", "lecturer/courses/id", "answer_b"), sent("screen.view", null, null),
                        sent("screen.view", "pg1234567", null), sent("screen.view", "lecturer/courses/12", null),
                        sent("ui.click", "quiz/question", "lap.unlock"), sent("ui.click", "quiz/question", "answer_b"),
                        sent("ui.click", "quiz/question", null)));
        mvc.perform(post("/analytics/events").header("Authorization", lecturer)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(batch)))
                .andExpect(status().isNoContent());
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT name, screen, code, course_id, lecture_session_id, "
                + "duration_ms FROM analytics_events WHERE name IN ('screen.view', 'ui.click') ORDER BY name");
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsEntry("screen", "lecturer/courses/id").containsEntry("code", null);
        assertThat(rows.get(1)).containsEntry("code", "lap.unlock").containsEntry("screen", null);
        assertThat(rows).allSatisfy(r -> assertThat(r).containsEntry("course_id", null)
                .containsEntry("lecture_session_id", null).containsEntry("duration_ms", null));
    }

    @Test
    void theClickAndScreenListsAreTheContracts() throws Exception {
        assertThat(EventNames.CLICKS).containsExactlyInAnyOrder(contractList("AnalyticsClickName"));
        assertThat(EventNames.SCREENS).containsExactlyInAnyOrder(contractList("AnalyticsScreenName"));
    }

    private static String[] contractList(String schema) throws Exception {
        String yaml = java.nio.file.Files.readString(java.nio.file.Path.of("api/openapi.yaml"));
        String list = yaml.substring(yaml.indexOf("    " + schema + ":"));
        list = list.substring(list.indexOf("enum: [") + 7);
        return list.substring(0, list.indexOf(']')).split(", ");
    }

    // ---- visits -----------------------------------------------------------------------------------------------

    @Test
    void onlyAdminsMayLookAndTheFiltersAreChecked() throws Exception {
        String lecturer = TestAuth.bearer(jwt, TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b54"),
                "pw-123456789"), "LECTURER");
        mvc.perform(get("/admin/health/visits")).andExpect(status().isUnauthorized());
        mvc.perform(get("/admin/health/visits").header("Authorization", lecturer)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/health/visits?device=tv").header("Authorization", admin))
                .andExpect(status().isBadRequest());
        JsonNode empty = visits(onDay());
        assertThat(empty.get("visits").get("value").asInt()).isZero();
        assertThat(empty.get("viewsPerVisit").isNull()).isTrue();
        assertThat(empty.get("days").size()).isEqualTo(1);
        assertThat(empty.get("screens").size()).isZero();
    }

    @Test
    void aGapOf30MinutesStartsANewVisit() throws Exception {
        for (String id : ids(5)) {
            view(id, at("10:00:00"), "check-in");
            view(id, at("10:29:59.999"), "quiz/question");   // just under 30 minutes: the same visit
            view(id, at("10:59:59.999"), "quiz/results");    // exactly 30 minutes: a new one
        }
        JsonNode v = visits(onDay());
        assertThat(v.get("visits").get("value").asInt()).isEqualTo(10);
        assertThat(v.get("people").get("value").asInt()).isEqualTo(5);
        assertThat(v.get("views").get("value").asInt()).isEqualTo(15);
        assertThat(v.get("viewsPerVisit").asDouble()).isEqualTo(1.5);
        assertThat(v.get("nextScreens").size()).isEqualTo(1);
        assertThat(v.get("nextScreens").get(0).get("from").asString()).isEqualTo("check-in");
        assertThat(v.get("nextScreens").get(0).get("to").asString()).isEqualTo("quiz/question");
        assertThat(v.get("nextScreens").get(0).get("count").get("value").asInt()).isEqualTo(5);
        Map<String, JsonNode> screens = new HashMap<>();
        v.get("screens").forEach(s -> screens.put(s.get("screen").asString(), s));
        assertThat(screens.get("check-in").get("medianMs").asInt()).isEqualTo(1_799_999);
        assertThat(screens.get("check-in").get("endedVisits").get("value").asInt()).isZero();
        assertThat(screens.get("quiz/question").get("medianMs").isNull()).isTrue();
        assertThat(screens.get("quiz/question").get("endedVisits").get("value").asInt()).isEqualTo(5);
        assertThat(screens.get("quiz/results").get("endedVisits").get("value").asInt()).isEqualTo(5);
    }

    @Test
    void aVisitOverMidnightBelongsToTheDayItStarted() throws Exception {
        for (String id : ids(5)) {
            view(id, at("23:50:00"), "check-in");
            view(id, at("23:50:00").plusSeconds(1200), "quiz/question");   // 00:10 the next day
        }
        LocalDate next = day.plusDays(1);
        JsonNode both = visits("?from=" + day + "&to=" + next);
        assertThat(both.get("visits").get("value").asInt()).isEqualTo(5);
        assertThat(both.get("days").get(0).get("events").get("value").asInt()).isEqualTo(5);
        assertThat(both.get("days").get(1).get("events").get("value").asInt()).isZero();
        // the second day alone has the views, but neither the visit nor its end
        JsonNode second = visits("?from=" + next + "&to=" + next);
        assertThat(second.get("visits").get("value").asInt()).isZero();
        assertThat(second.get("views").get("value").asInt()).isEqualTo(5);
        assertThat(second.get("viewsPerVisit").isNull()).isTrue();
        assertThat(second.get("screens").get(0).get("endedVisits").get("value").asInt()).isZero();
        totals.write(next);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM analytics_daily WHERE day = ? AND name = '_visits' "
                + "AND events = 0 AND accounts = 0", Integer.class, next)).isOne();
        // the first day alone knows that the visit went on
        JsonNode first = visits(onDay()).get("screens").get(0);
        assertThat(first.get("endedVisits").get("value").asInt()).isZero();
        assertThat(first.get("medianMs").asInt()).isEqualTo(1_200_000);
    }

    @Test
    void twoDevicesAtOnceAreOneVisitAndAReloadIsNotANextScreen() throws Exception {
        for (String id : ids(5)) {
            event(id, "screen.view", at("09:00:00"), "check-in", null, "phone", true);
            event(id, "screen.view", at("09:01:00"), "check-in", null, "desktop", false);
        }
        JsonNode v = visits(onDay());
        assertThat(v.get("visits").get("value").asInt()).isEqualTo(5);
        assertThat(v.get("nextScreens").size()).isZero();
        assertThat(visits(onDay() + "&device=desktop").get("viewsPerVisit").asDouble()).isEqualTo(1.0);
        assertThat(visits(onDay() + "&installed=true").get("people").get("value").asInt()).isEqualTo(5);
        assertThat(visits(onDay() + "&device=tablet").get("people").get("value").asInt()).isZero();
    }

    @Test
    void aVisitStillGoingOnHasNotEnded() throws Exception {
        for (String id : ids(5)) {
            view(id, Instant.now().minusSeconds(5), "check-in");
        }
        JsonNode screens = visits("").get("screens");
        assertThat(screens.get(0).get("views").get("value").asInt()).isEqualTo(5);
        assertThat(screens.get(0).get("endedVisits").get("value").asInt()).isZero();
    }

    @Test
    void everyGroupOfFewerThan5AccountsIsHiddenAndNoIdIsReturned() throws Exception {
        List<String> four = ids(4);
        for (String id : four) {
            view(id, at("09:00:00"), "check-in");
            view(id, at("09:01:00"), "profile");
            view(id, at("09:02:00"), "check-in");
            event(id, "ui.click", at("09:00:30"), "check-in", "tab.profile", "phone", false);
            event(id, "ui.click", at("09:00:40"), "check-in", "tab.profile", "phone", false);
        }
        String body = body(onDay());
        four.forEach(id -> assertThat(body).doesNotContain(id));
        JsonNode v = mapper.readTree(body);
        assertThat(v.get("viewsPerVisit").isNull()).isTrue();
        v.get("screens").forEach(s -> assertThat(s.get("medianMs").isNull()).isTrue());
        List<JsonNode> counts = new ArrayList<>(List.of(v.get("visits"), v.get("people"), v.get("views"),
                v.get("days").get(0).get("events")));
        v.get("screens").forEach(s -> counts.addAll(List.of(s.get("views"), s.get("accounts"))));
        v.get("nextScreens").forEach(n -> counts.add(n.get("count")));
        v.get("clicks").forEach(c -> counts.addAll(List.of(c.get("count"), c.get("accounts"))));
        assertThat(counts).hasSize(4 + 4 + 2 + 2).allSatisfy(c -> {
            assertThat(c.get("fewerThan5").asBoolean()).isTrue();
            assertThat(c.get("value").isNull()).isTrue();
        });

        // a fifth person on one screen shows that screen only (asked again at once: past the 5-minute reuse)
        view(newId(), at("12:00:00"), "check-in");
        visitQueries.forget();
        JsonNode five = visits(onDay());
        assertThat(five.get("people").get("value").asInt()).isEqualTo(5);
        assertThat(five.get("screens").get(0).get("views").get("value").asInt()).isEqualTo(10);   // B54: 9 → 10
        assertThat(five.get("screens").get(0).get("medianMs").isNull()).isTrue();
        assertThat(five.get("screens").get(1).get("views").get("fewerThan5").asBoolean()).isTrue();
    }

    @Test
    void clicksAreCountedPerButton() throws Exception {
        for (String id : ids(6)) {
            event(id, "ui.click", at("09:00:00"), "check-in", "checkin.submit", "phone", false);
            event(id, "ui.click", at("09:05:00"), "check-in", "checkin.submit", "phone", false);
            event(id, "ui.click", at("09:05:00"), "check-in", "tab.profile", "phone", false);
        }
        JsonNode clicks = visits(onDay()).get("clicks");
        assertThat(clicks.get(0).get("name").asString()).isEqualTo("checkin.submit");
        // B54: rounded to the nearest 5: 12 → 10, 6 → 5
        assertThat(clicks.get(0).get("count").get("value").asInt()).isEqualTo(10);
        assertThat(clicks.get(0).get("accounts").get("value").asInt()).isEqualTo(5);
        assertThat(clicks.get(1).get("count").get("value").asInt()).isEqualTo(5);
    }

    // ---- totals, overview and the busiest hours ---------------------------------------------------------------

    @Test
    void theOverviewComparesVisitsWithTheUsualOnlyWhereTheyWereMeasured() throws Exception {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        day = today.minusDays(7);
        for (String id : ids(6)) {
            view(id, at("10:00:00"), "check-in");
            view(id, at("15:00:00"), "check-in");
            view(id, Instant.now().minusMillis(10), "check-in");
        }
        totals.write(day);
        assertThat(jdbc.queryForMap("SELECT events, accounts FROM analytics_daily WHERE day = ? AND name = '_visits'",
                day)).containsEntry("events", 12).containsEntry("accounts", 6);
        // a day with events but no visits counts as 0; a day before the first recorded view has no row: left out
        view(newId(), today.minusDays(15).atTime(9, 0).toInstant(ZoneOffset.UTC), "check-in");
        LocalDate none = today.minusDays(14);
        LocalDate before = today.minusDays(21);
        for (LocalDate d : List.of(none, before)) {
            event(newId(), "app.open", d.atTime(9, 0).toInstant(ZoneOffset.UTC), null, null, "phone", false);
            totals.write(d);
        }
        assertThat(jdbc.queryForObject("SELECT events FROM analytics_daily WHERE day = ? AND name = '_visits'",
                Integer.class, none)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM analytics_daily WHERE day = ? AND name = '_visits'",
                Integer.class, before)).isZero();
        mvc.perform(get("/admin/health/overview").header("Authorization", admin))
                // B54: 6 rounds to 5 (a 0-visit day with no accounts behind it still counts in the usual)
                .andExpect(jsonPath("$.metrics[?(@.key == 'visits')].usual").value(hasItem(5.0)))
                .andExpect(jsonPath("$.metrics[?(@.key == 'visits')].today").value(hasItem(5.0)));
    }

    @Test
    void theBusiestHoursLeaveViewsAndClicksOut() throws Exception {
        for (String id : ids(5)) {
            view(id, at("03:00:00"), "check-in");
            event(id, "ui.click", at("03:00:00"), "check-in", "checkin.submit", "phone", false);
            event(id, "app.open", at("04:00:00"), null, null, "phone", false);
        }
        mvc.perform(get("/admin/health/devices" + onDay()).header("Authorization", admin))
                .andExpect(jsonPath("$.hourly[?(@.hour == 3)]").isEmpty())
                .andExpect(jsonPath("$.hourly[?(@.hour == 4)].events.value").value(hasItem(5)));
    }

    // ---- B54: rounding, the 5-minute reuse and one scan at a time -----------------------------------------------

    @Test
    void viewsPerVisitComesFromTheRoundedCounts() throws Exception {
        // 7 accounts with 3 views each in one visit: exactly 21 / 7 = 3.0, but shown as 20 views / 5 visits = 4.0,
        // so the ratio gives neither exact number back
        for (String id : ids(7)) {
            view(id, at("09:00:00"), "check-in");
            view(id, at("09:01:00"), "profile");
            view(id, at("09:02:00"), "check-in");
        }
        JsonNode v = visits(onDay());
        assertThat(v.get("visits").get("value").asLong()).isEqualTo(5);
        assertThat(v.get("views").get("value").asLong()).isEqualTo(20);
        assertThat(v.get("viewsPerVisit").asDouble()).isEqualTo(4.0);
    }

    /** A clock for the cache that the test moves on. */
    static final class FakeTicker implements com.github.benmanes.caffeine.cache.Ticker {
        final java.util.concurrent.atomic.AtomicLong nanos = new java.util.concurrent.atomic.AtomicLong();

        @Override
        public long read() {
            return nanos.get();
        }
    }

    HealthFilter onDayFilter(String device) {
        return HealthFilter.parse(day.toString(), day.toString(), null, null, device, null, day.plusDays(60));
    }

    @Test
    void theSameFiltersGiveTheSameAnswerFor5Minutes() {
        FakeTicker ticker = new FakeTicker();
        VisitQueries queries = new VisitQueries(jdbc, ticker);
        for (String id : ids(5)) {
            view(id, at("09:00:00"), "check-in");
        }
        Instant now = Instant.now();
        assertThat(queries.visits(onDayFilter(null), now).people().value()).isEqualTo(5);
        for (String id : ids(5)) {
            view(id, at("10:00:00"), "check-in");
        }
        // within 5 minutes: the first answer again
        ticker.nanos.addAndGet(java.time.Duration.ofMinutes(4).toNanos());
        assertThat(queries.visits(onDayFilter(null), now).people().value()).isEqualTo(5);
        // other filters are their own answer
        assertThat(queries.visits(onDayFilter("phone"), now).people().value()).isEqualTo(10);
        // after 5 minutes: worked out again
        ticker.nanos.addAndGet(java.time.Duration.ofMinutes(1).toNanos() + 1);
        assertThat(queries.visits(onDayFilter(null), now).people().value()).isEqualTo(10);
    }

    /** Counts the screen-view scans running at once, each held open a moment so others would overlap it. */
    static final class CountingJdbc extends JdbcTemplate {
        final java.util.concurrent.atomic.AtomicInteger running = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger most = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger scans = new java.util.concurrent.atomic.AtomicInteger();

        CountingJdbc(JdbcTemplate real) {
            super(real.getDataSource());
        }

        @Override
        public void query(org.springframework.jdbc.core.PreparedStatementCreator psc,
                          org.springframework.jdbc.core.RowCallbackHandler rch) {
            scans.incrementAndGet();
            most.accumulateAndGet(running.incrementAndGet(), Math::max);
            try {
                Thread.sleep(150);
                super.query(psc, rch);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                running.decrementAndGet();
            }
        }
    }

    @Test
    void onlyOneScanRunsAtATimeAndWaitersReuseItsAnswer() throws Exception {
        for (String id : ids(5)) {
            view(id, at("09:00:00"), "check-in");
        }
        CountingJdbc counting = new CountingJdbc(jdbc);
        VisitQueries queries = new VisitQueries(counting, new FakeTicker());
        Instant now = Instant.now();
        List<java.util.concurrent.Callable<Long>> asks = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            String device = i % 2 == 0 ? null : "phone";   // two different filters, three requests each
            asks.add(() -> queries.visits(onDayFilter(device), now).people().value());
        }
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            for (var answer : pool.invokeAll(asks)) {
                assertThat(answer.get()).isEqualTo(5);
            }
        }
        assertThat(counting.most.get()).isOne();     // never two scans at once
        assertThat(counting.scans.get()).isEqualTo(2);   // one per filter: the waiters used its answer
    }
}
