package com.quiz.common;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B63: limits the admin changes without a deploy. Every test puts its setting back (the database is shared). */
class AppSettingsApiTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;

    private ResultActions set(String bearer, String name, Object value) throws Exception {
        return mvc.perform(put("/admin/settings/" + name).header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("value", value, "reason", "Testing the setting"))));
    }

    @Test
    void anAdminSeesEverySettingWithItsDefaultAndRangeAndChangesOneInsideIt() throws Exception {
        String admin = TestAuth.adminBearer(jwt, jdbc);
        JsonNode list = mapper.readTree(mvc.perform(get("/admin/settings").header("Authorization", admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(list.size()).isEqualTo(AppSettings.Setting.values().length);
        JsonNode accuracy = null;
        for (JsonNode n : list) {
            if (n.get("name").asString().equals("checkin_max_accuracy_m")) {
                accuracy = n;
            }
        }
        assertThat(accuracy.get("defaultValue").asInt()).isEqualTo(50);
        assertThat(accuracy.get("min").asInt()).isEqualTo(10);

        set(admin, "checkin_max_accuracy_m", 5).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("setting_out_of_range")).andExpect(jsonPath("$.details.min").value(10));
        set(admin, "no_such_setting", 5).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("setting_not_found"));
        try {
            set(admin, "checkin_max_accuracy_m", 70).andExpect(status().isOk())
                    .andExpect(jsonPath("$.value").value(70)).andExpect(jsonPath("$.defaultValue").value(50))
                    .andExpect(jsonPath("$.updatedBy").isNotEmpty());
            assertThat(jdbc.queryForObject("SELECT details FROM audit_log WHERE action = 'settings.changed' "
                    + "AND target = 'setting:checkin_max_accuracy_m' ORDER BY id DESC LIMIT 1", String.class))
                    .contains("\"old\"", "50", "70");
        } finally {
            set(admin, "checkin_max_accuracy_m", 50).andExpect(status().isOk());
        }
    }

    @Test
    void aChangedDefaultIsUsedByTheNextLecture() throws Exception {
        String admin = TestAuth.adminBearer(jwt, jdbc);
        long lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b63"), "pw-123456789");
        String lecturer = TestAuth.bearer(jwt, lecturerId, "LECTURER");
        String code = "ST" + (System.nanoTime() % 100_000);
        jdbc.update("INSERT INTO courses (code, title, term, created_by) VALUES (?, 'Settings', '2026/27', ?)", code,
                lecturerId);
        TestAuth.teach(jdbc, code);
        jdbc.update("INSERT INTO venues (name, area) VALUES (?, ST_PolygonFromText("
                + "'POLYGON((-1.573 6.674, -1.572 6.674, -1.572 6.675, -1.573 6.674))', 4326))", "Hall " + code);
        long courseId = jdbc.queryForObject("SELECT id FROM courses WHERE code = ?", Long.class, code);
        long venueId = jdbc.queryForObject("SELECT id FROM venues WHERE name = ?", Long.class, "Hall " + code);
        try {
            set(admin, "lecture_default_window_min", 15).andExpect(status().isOk());
            set(admin, "code_default_rotate_s", 120).andExpect(status().isOk());
            JsonNode session = mapper.readTree(mvc.perform(post("/lecture-sessions").header("Authorization", lecturer)
                    .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of(
                            "courseId", String.valueOf(courseId), "venueId", String.valueOf(venueId)))))
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
            assertThat(java.time.Duration.between(java.time.Instant.parse(session.get("opensAt").asString()),
                    java.time.Instant.parse(session.get("closesAt").asString())).toMinutes()).isEqualTo(15);
            assertThat(session.get("codeRotateSeconds").asInt()).isEqualTo(120);
        } finally {
            set(admin, "lecture_default_window_min", 10).andExpect(status().isOk());
            set(admin, "code_default_rotate_s", 60).andExpect(status().isOk());
        }
    }

    @Test
    void onlyAdminsChangeSettings() throws Exception {
        String lecturer = TestAuth.bearer(jwt, TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b63l"),
                "pw-123456789"), "LECTURER");
        mvc.perform(get("/admin/settings").header("Authorization", lecturer)).andExpect(status().isForbidden());
        set(lecturer, "checkin_max_accuracy_m", 60).andExpect(status().isForbidden());
    }
}
