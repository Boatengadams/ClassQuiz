package com.quiz.analytics;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B41 against MariaDB: pseudonymous usage events, the share switch, deletion, purge and API timing. */
class AnalyticsApiTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;
    @Autowired AnalyticsAccounts accounts;
    @Autowired ApiTimings timings;

    long studentId;
    String student;
    long lecturerId;
    String lecturer;

    @BeforeEach
    void setUp() {
        String index = "9" + UUID.randomUUID().toString().replaceAll("[^0-9]", "").substring(0, 6);
        jdbc.update("INSERT INTO students (index_number, google_sub, display_name, linked_at) VALUES (?, ?, 'Ama', NOW(3))",
                index, "sub-" + index);
        studentId = jdbc.queryForObject("SELECT id FROM students WHERE index_number = ?", Long.class, index);
        student = "Bearer " + jwt.issue(String.valueOf(studentId), "STUDENT", "STUDENT", true).value();
        lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b41"), "pw-123456789");
        lecturer = TestAuth.bearer(jwt, lecturerId, "LECTURER");
    }

    private Map<String, Object> event(String name) {
        Map<String, Object> e = new HashMap<>();
        e.put("name", name);
        e.put("at", Instant.now().toString());
        return e;
    }

    private Map<String, Object> batch(List<Map<String, Object>> events) {
        Map<String, Object> device = new HashMap<>(Map.of("class", "phone", "os", "android", "osMajor", 14,
                "browser", "chrome", "browserMajor", 131, "installed", true));
        return new HashMap<>(Map.of("sessionId", "sess-" + UUID.randomUUID().toString().substring(0, 8),
                "device", device, "appVersion", "1.4.0", "events", events));
    }

    private ResultActions send(String token, Object body) throws Exception {
        return mvc.perform(post("/analytics/events").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    private int events(String ownerType, long ownerId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM analytics_events e JOIN analytics_ids a "
                + "ON a.analytics_id = e.analytics_id WHERE a.owner_type = ? AND a.owner_id = ?", Integer.class,
                ownerType, ownerId);
    }

    @Test
    void eventsAreStoredAgainstARandomIdOnlyAndUnknownNamesAreDropped() throws Exception {
        Map<String, Object> refused = event("student.checkin_refused");
        refused.put("code", "gps_accuracy_too_low");
        refused.put("screen", "checkin");
        refused.put("lectureSessionId", "42");
        Map<String, Object> lcp = event("vitals.lcp");
        lcp.put("durationMs", 1830);
        send(student, batch(List.of(refused, lcp, event("student.made_up")))).andExpect(status().isNoContent());

        assertThat(events("STUDENT", studentId)).isEqualTo(2);
        String analyticsId = jdbc.queryForObject("SELECT analytics_id FROM analytics_ids WHERE owner_type = 'STUDENT' "
                + "AND owner_id = ?", String.class, studentId);
        assertThat(analyticsId).matches("[0-9a-f]{32}");
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM analytics_events WHERE analytics_id = ? "
                + "AND name = 'student.checkin_refused'", analyticsId);
        assertThat(row.get("code")).isEqualTo("gps_accuracy_too_low");
        assertThat(row.get("lecture_session_id")).isEqualTo(42L);
        assertThat(row.get("os")).isEqualTo("android");
        assertThat(row.get("installed")).isEqualTo(true);
        // the event table has no column that could hold the account, a name or a location
        List<String> columns = jdbc.queryForList("SELECT LOWER(column_name) FROM information_schema.columns "
                + "WHERE table_schema = DATABASE() AND table_name = 'analytics_events'", String.class);
        assertThat(columns).containsExactlyInAnyOrder("id", "analytics_id", "session_id", "name", "at", "received_at",
                "screen", "code", "duration_ms", "course_id", "lecture_session_id", "device_class", "os", "os_major",
                "browser", "browser_major", "installed", "app_version");
        // the same account keeps one ID
        send(student, batch(List.of(event("app.open")))).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM analytics_ids WHERE owner_type = 'STUDENT' "
                + "AND owner_id = ?", Integer.class, studentId)).isOne();
    }

    @Test
    void personalDataCantBeSlippedIn() throws Exception {
        for (String field : List.of("indexNumber", "studentName", "email", "latitude", "userAgent", "ip", "answer", "score")) {
            Map<String, Object> e = event("app.open");
            e.put(field, "x");
            send(student, batch(List.of(e))).andExpect(status().isBadRequest());
            Map<String, Object> b = batch(List.of(event("app.open")));
            b.put(field, "x");
            send(student, b).andExpect(status().isBadRequest());
        }
        Map<String, Object> device = new HashMap<>(Map.of("class", "phone", "os", "android", "browser", "chrome",
                "installed", true, "userAgent", "Mozilla/5.0 (Linux; Android 14)"));
        Map<String, Object> withAgent = batch(List.of(event("app.open")));
        withAgent.put("device", device);
        send(student, withAgent).andExpect(status().isBadRequest());
        // free text and emails don't fit the screen and code fields
        for (String text : List.of("Ama Owusu", "ama@uni.test", "Was late, bus broke down")) {
            Map<String, Object> e = event("screen.error");
            e.put("code", text);
            send(student, batch(List.of(e))).andExpect(status().isBadRequest());
        }
        Map<String, Object> course = event("app.open");
        course.put("courseId", "BS201");
        send(student, batch(List.of(course))).andExpect(status().isBadRequest());
        assertThat(events("STUDENT", studentId)).isZero();
    }

    @Test
    void batchesAreBoundedAndOldOrFutureEventsDropped() throws Exception {
        List<Map<String, Object>> many = new ArrayList<>();
        for (int i = 0; i < 51; i++) {
            many.add(event("app.open"));
        }
        send(student, batch(many)).andExpect(status().isBadRequest());
        send(student, batch(List.of())).andExpect(status().isBadRequest());
        Map<String, Object> old = event("app.open");
        old.put("at", Instant.now().minus(5, ChronoUnit.DAYS).toString());
        Map<String, Object> future = event("app.open");
        future.put("at", Instant.now().plus(1, ChronoUnit.HOURS).toString());
        Map<String, Object> garbled = event("app.open");
        garbled.put("at", "yesterday");
        send(student, batch(List.of(old, future, garbled))).andExpect(status().isNoContent());
        assertThat(events("STUDENT", studentId)).isZero();
    }

    @Test
    void sharingIsOnByDefaultAndOffStoresNothing() throws Exception {
        mvc.perform(get("/auth/me").header("Authorization", student)).andExpect(status().isOk())
                .andExpect(jsonPath("$.shareUsage").value(true));
        mvc.perform(get("/auth/me").header("Authorization", lecturer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.shareUsage").value(true));

        mvc.perform(put("/analytics/settings").header("Authorization", student).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"shareUsage\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.shareUsage").value(false))
                .andExpect(jsonPath("$.role").value("STUDENT"));
        send(student, batch(List.of(event("app.open")))).andExpect(status().isNoContent());
        assertThat(events("STUDENT", studentId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'analytics.settings' "
                + "AND target = ? AND details LIKE '%\"shareUsage\":false%'", Integer.class,
                "student:" + studentId)).isOne();

        mvc.perform(put("/analytics/settings").header("Authorization", student).contentType(MediaType.APPLICATION_JSON)
                .content("{\"shareUsage\":true}")).andExpect(jsonPath("$.shareUsage").value(true));
        send(student, batch(List.of(event("app.open")))).andExpect(status().isNoContent());
        assertThat(events("STUDENT", studentId)).isOne();

        // a lecturer's switch is their own
        mvc.perform(put("/analytics/settings").header("Authorization", lecturer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"shareUsage\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.shareUsage").value(false))
                .andExpect(jsonPath("$.role").value("LECTURER"));
        send(lecturer, batch(List.of(event("lecturer.lecture_opened")))).andExpect(status().isNoContent());
        assertThat(events("LECTURER", lecturerId)).isZero();
        mvc.perform(get("/auth/me").header("Authorization", student)).andExpect(jsonPath("$.shareUsage").value(true));
    }

    @Test
    void signedOutCallersAreRefusedAndBatchesAreRateLimited() throws Exception {
        mvc.perform(post("/analytics/events").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(batch(List.of(event("app.open")))))).andExpect(status().isUnauthorized());
        mvc.perform(put("/analytics/settings").contentType(MediaType.APPLICATION_JSON).content("{\"shareUsage\":false}"))
                .andExpect(status().isUnauthorized());
        for (int i = 0; i < 30; i++) {
            send(lecturer, batch(List.of(event("app.open")))).andExpect(status().isNoContent());
        }
        send(lecturer, batch(List.of(event("app.open"))))
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("rate_limited"));
    }

    @Test
    void unlinkingAStudentDeletesTheirEventsAndAnalyticsId() throws Exception {
        send(student, batch(List.of(event("app.open"), event("student.checkin_ok")))).andExpect(status().isNoContent());
        assertThat(events("STUDENT", studentId)).isEqualTo(2);
        mvc.perform(post("/admin/students/" + studentId + "/unlink").header("Authorization", TestAuth.adminBearer(jwt, jdbc))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("password", TEST_ADMIN_PASSWORD))))
                .andExpect(status().isOk());
        assertThat(events("STUDENT", studentId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM analytics_ids WHERE owner_type = 'STUDENT' AND owner_id = ?",
                Integer.class, studentId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'student.unlink' AND target = ? "
                + "AND JSON_VALUE(details, '$.usageEventsRemoved') = '2'", Integer.class, "student:" + studentId)).isOne();
    }

    @Test
    void rawEventsAndTimingsOlderThanTheCutOffArePurged() throws Exception {
        send(student, batch(List.of(event("app.open")))).andExpect(status().isNoContent());
        jdbc.update("UPDATE analytics_events e JOIN analytics_ids a ON a.analytics_id = e.analytics_id "
                + "SET e.received_at = NOW(3) - INTERVAL 91 DAY WHERE a.owner_type = 'STUDENT' AND a.owner_id = ?", studentId);
        send(student, batch(List.of(event("app.open")))).andExpect(status().isNoContent());
        jdbc.update("INSERT INTO api_timings (route, method, minute, status_class, requests, total_ms, max_ms) "
                + "VALUES ('/old', 'GET', NOW() - INTERVAL 91 DAY, 2, 1, 5, 5)");
        accounts.purgeBefore(Instant.now().minus(90, ChronoUnit.DAYS));
        assertThat(events("STUDENT", studentId)).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM api_timings WHERE route = '/old'", Integer.class)).isZero();
    }

    @Test
    void apiTimeIsCountedPerRouteTemplateWithoutAnyAccount() throws Exception {
        timings.flush();
        mvc.perform(get("/courses/12345678").header("Authorization", lecturer)).andExpect(status().isNotFound());
        mvc.perform(get("/courses/87654321").header("Authorization", lecturer)).andExpect(status().isNotFound());
        timings.flush();
        Map<String, Object> row = jdbc.queryForMap("SELECT SUM(requests) AS n, SUM(le_50 + le_100 + le_250 + le_500 "
                + "+ le_1000 + le_2500 + over_2500) AS b FROM api_timings WHERE route = '/courses/{courseId}' "
                + "AND method = 'GET' AND status_class = 4");
        assertThat(((Number) row.get("n")).longValue()).isGreaterThanOrEqualTo(2);
        assertThat(((Number) row.get("b")).longValue()).isEqualTo(((Number) row.get("n")).longValue());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM api_timings WHERE route LIKE '%12345678%'",
                Integer.class)).isZero();
    }

    @Test
    void aStudentWhoLinkedEarlierAcceptsTheNewNoticeOnce() throws Exception {
        jdbc.update("UPDATE students SET consent_version = '2026-12-push' WHERE id = ?", studentId);
        mvc.perform(get("/auth/me").header("Authorization", student))
                .andExpect(jsonPath("$.consentVersion").value("2026-12-push"));
        mvc.perform(put("/analytics/settings").header("Authorization", student).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"shareUsage\":true,\"consentVersion\":\"2026-12-usage\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.consentVersion").value("2026-12-usage"))
                .andExpect(jsonPath("$.shareUsage").value(true));
        assertThat(jdbc.queryForObject("SELECT consent_version FROM students WHERE id = ?", String.class, studentId))
                .isEqualTo("2026-12-usage");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'student.consent_accepted' "
                + "AND target = ?", Integer.class, "student:" + studentId)).isOne();
        // a lecturer's consentVersion is ignored (lecturers have no student notice)
        mvc.perform(put("/analytics/settings").header("Authorization", lecturer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"shareUsage\":true,\"consentVersion\":\"2026-12-usage\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.consentVersion").doesNotExist());
        mvc.perform(put("/analytics/settings").header("Authorization", student).contentType(MediaType.APPLICATION_JSON)
                .content("{\"shareUsage\":true,\"consentVersion\":\"" + "v".repeat(21) + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void removingATaDeletesTheirEvents() throws Exception {
        String taEmail = TestAuth.uniqueEmail("b41ta");
        jdbc.update("INSERT INTO lecturers (email, password_hash, display_name, role, lecturer_id) "
                + "VALUES (?, 'x', 'TA', 'TA', ?)", taEmail, lecturerId);
        long taId = jdbc.queryForObject("SELECT id FROM lecturers WHERE email = ?", Long.class, taEmail);
        send(TestAuth.bearer(jwt, taId, "TA"), batch(List.of(event("lecturer.lecture_opened"))))
                .andExpect(status().isNoContent());
        assertThat(events("LECTURER", taId)).isOne();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/assistants/" + taId)
                .header("Authorization", lecturer)).andExpect(status().isNoContent());
        assertThat(events("LECTURER", taId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM analytics_ids WHERE owner_type = 'LECTURER' "
                + "AND owner_id = ?", Integer.class, taId)).isZero();
    }

    @Test
    void aTokenFromBeforeAnUnlinkCantCreateEventsAgain() throws Exception {
        send(student, batch(List.of(event("app.open")))).andExpect(status().isNoContent());
        mvc.perform(post("/admin/students/" + studentId + "/unlink").header("Authorization", TestAuth.adminBearer(jwt, jdbc))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("password", TEST_ADMIN_PASSWORD))))
                .andExpect(status().isOk());
        // the student's access token is still unexpired
        send(student, batch(List.of(event("app.open"))))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("unauthenticated"));
        mvc.perform(put("/analytics/settings").header("Authorization", student).contentType(MediaType.APPLICATION_JSON)
                .content("{\"shareUsage\":false}")).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM analytics_ids WHERE owner_type = 'STUDENT' AND owner_id = ?",
                Integer.class, studentId)).isZero();
    }

    @Test
    void anOddHttpMethodIsCountedAsOtherAndDoesntBreakTheMinute() throws Exception {
        timings.flush();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(
                org.springframework.http.HttpMethod.valueOf("VERYLONGMETHOD"), "/courses")
                .header("Authorization", lecturer));
        mvc.perform(get("/courses/55555555").header("Authorization", lecturer)).andExpect(status().isNotFound());
        timings.flush();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM api_timings WHERE method = 'OTHER'", Integer.class))
                .isPositive();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM api_timings WHERE method = 'VERYLONGMETHOD'",
                Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM api_timings WHERE route = '/courses/{courseId}' "
                + "AND method = 'GET'", Integer.class)).isPositive();
    }
}
