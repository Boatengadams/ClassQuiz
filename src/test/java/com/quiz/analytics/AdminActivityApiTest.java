package com.quiz.analytics;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.AuditService;
import com.quiz.common.AuditService.Actor;
import com.quiz.common.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B62: the admin's activity log and live monitor. */
class AdminActivityApiTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;
    @Autowired AuditService audit;

    private JsonNode body(org.springframework.test.web.servlet.ResultActions r) throws Exception {
        return mapper.readTree(r.andReturn().getResponse().getContentAsString());
    }

    @Test
    void anAdminReadsTheLogNewestFirstWithNamesAndFiltersAndTheReadingIsRecorded() throws Exception {
        String admin = TestAuth.adminBearer(jwt, jdbc);
        long lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b62"), "pw-123456789");
        String tag = "b62-" + UUID.randomUUID();
        audit.record(new Actor("LECTURER", String.valueOf(lecturerId)), "attendance.manual", tag, "In class",
                Map.of("status", "present"));
        audit.record(Actor.SYSTEM, "quiz_run.auto_end", tag, null, Map.of("reason", "idle"));

        JsonNode page = body(mvc.perform(get("/admin/activity").param("target", tag).header("Authorization", admin))
                .andExpect(status().isOk()));
        assertThat(page.get("items").size()).isEqualTo(2);
        JsonNode newest = page.get("items").get(0);
        assertThat(newest.get("action").asString()).isEqualTo("quiz_run.auto_end");
        assertThat(newest.get("actorType").asString()).isEqualTo("SYSTEM");
        JsonNode manual = page.get("items").get(1);
        assertThat(manual.get("actorName").isNull()).isFalse();
        assertThat(manual.get("reason").asString()).isEqualTo("In class");
        assertThat(manual.get("details").get("status").asString()).isEqualTo("present");

        // a prefix filter, and paging
        JsonNode prefixed = body(mvc.perform(get("/admin/activity").param("target", tag).param("action", "attendance.")
                .header("Authorization", admin)).andExpect(status().isOk()));
        assertThat(prefixed.get("items").size()).isEqualTo(1);
        JsonNode first = body(mvc.perform(get("/admin/activity").param("target", tag).param("limit", "1")
                .header("Authorization", admin)).andExpect(status().isOk()));
        assertThat(first.get("nextCursor").isNull()).isFalse();
        JsonNode second = body(mvc.perform(get("/admin/activity").param("target", tag).param("limit", "1")
                .param("cursor", first.get("nextCursor").asString()).header("Authorization", admin)));
        assertThat(second.get("items").get(0).get("action").asString()).isEqualTo("attendance.manual");

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'admin.activity_viewed'",
                Integer.class)).isGreaterThanOrEqualTo(4);
        mvc.perform(get("/admin/activity").param("from", "26-12-2026").header("Authorization", admin))
                .andExpect(status().isBadRequest());
    }

    @Test
    void onlyAdminsSeeTheLogAndTheLiveMonitor() throws Exception {
        String lecturer = TestAuth.bearer(jwt, TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b62l"),
                "pw-123456789"), "LECTURER");
        mvc.perform(get("/admin/activity").header("Authorization", lecturer)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/live").header("Authorization", lecturer)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/live")).andExpect(status().isUnauthorized());
    }

    @Test
    void theLiveMonitorListsLecturesWithCheckInOpen() throws Exception {
        String admin = TestAuth.adminBearer(jwt, jdbc);
        long lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b62m"), "pw-123456789");
        String code = "LM" + (System.nanoTime() % 100_000);
        jdbc.update("INSERT INTO courses (code, title, term, created_by) VALUES (?, 'Live course', '2026/27', ?)", code,
                lecturerId);
        jdbc.update("INSERT INTO venues (name, area) VALUES (?, ST_PolygonFromText("
                + "'POLYGON((-1.573 6.674, -1.572 6.674, -1.572 6.675, -1.573 6.674))', 4326))", "Hall " + code);
        jdbc.update("INSERT INTO lecture_sessions (course_id, venue_id, code, opened_by, opens_at, closes_at) VALUES "
                + "((SELECT id FROM courses WHERE code = ?), (SELECT id FROM venues WHERE name = ?), 'LMLMLM', ?, "
                + "NOW(3) - INTERVAL 1 MINUTE, NOW(3) + INTERVAL 9 MINUTE)", code, "Hall " + code, lecturerId);
        JsonNode live = body(mvc.perform(get("/admin/live").header("Authorization", admin)).andExpect(status().isOk()));
        JsonNode mine = null;
        for (JsonNode l : live) {
            if (code.equals(l.get("courseCode").asString())) {
                mine = l;
            }
        }
        assertThat(mine).isNotNull();
        assertThat(mine.get("checkInOpen").asBoolean()).isTrue();
        assertThat(mine.get("venueName").asString()).isEqualTo("Hall " + code);
        assertThat(mine.get("quiz").isNull()).isTrue();
    }
}
