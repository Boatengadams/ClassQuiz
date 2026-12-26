package com.quiz.reporting;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B64: the admin's trend report. */
class TrendApiTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;

    private long course(long lecturerId, String code, int students) {
        jdbc.update("INSERT INTO courses (code, title, term, created_by) VALUES (?, ?, CONCAT('T-', ?), ?)", code,
                "=Course " + code, code, lecturerId);
        long id = jdbc.queryForObject("SELECT id FROM courses WHERE code = ?", Long.class, code);
        for (int i = 0; i < students; i++) {
            jdbc.update("INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, ?, ?, ?)", id,
                    "S" + i, code + "R" + i, code + "I" + i);
        }
        return id;
    }

    private void lecture(long courseId, long lecturerId, String code, int present) {
        jdbc.update("INSERT INTO venues (name, area) VALUES (?, ST_PolygonFromText("
                + "'POLYGON((-1.573 6.674, -1.572 6.674, -1.572 6.675, -1.573 6.674))', 4326))", "Hall " + code);
        jdbc.update("INSERT INTO lecture_sessions (course_id, venue_id, code, opened_by, opens_at, closes_at, closed_at) "
                + "VALUES (?, (SELECT id FROM venues WHERE name = ?), 'TRTRTR', ?, NOW(3) - INTERVAL 1 DAY, "
                + "NOW(3) - INTERVAL 1 DAY + INTERVAL 10 MINUTE, NOW(3) - INTERVAL 1 DAY + INTERVAL 10 MINUTE)",
                courseId, "Hall " + code, lecturerId);
        long sessionId = jdbc.queryForObject("SELECT MAX(id) FROM lecture_sessions WHERE course_id = ?", Long.class,
                courseId);
        for (int i = 0; i < present; i++) {
            jdbc.update("INSERT IGNORE INTO students (index_number) VALUES (?)", code + "I" + i);
            jdbc.update("INSERT INTO attendance (lecture_session_id, student_id, status, source) VALUES (?, "
                    + "(SELECT id FROM students WHERE index_number = ?), 'present', 'checkin')", sessionId, code + "I" + i);
        }
    }

    @Test
    void theAdminSeesAttendanceByCourseWithSmallGroupsLeftOutAndACsvThatIsSafe() throws Exception {
        String admin = TestAuth.adminBearer(jwt, jdbc);
        long lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b64"), "pw-123456789");
        String big = "TB" + (System.nanoTime() % 100_000);
        String small = "TS" + (System.nanoTime() % 100_000);
        lecture(course(lecturerId, big, 10), lecturerId, big, 8);
        lecture(course(lecturerId, small, 3), lecturerId, small, 3);

        JsonNode rows = mapper.readTree(mvc.perform(get("/admin/reports/trends").header("Authorization", admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode mine = null;
        for (JsonNode r : rows) {
            assertThat(r.get("label").asString()).doesNotContain(small);
            if (r.get("label").asString().contains(big)) {
                mine = r;
            }
        }
        assertThat(mine).isNotNull();
        assertThat(mine.get("lectures").asInt()).isEqualTo(1);
        assertThat(mine.get("registerSize").asInt()).isEqualTo(10);
        assertThat(mine.get("attendanceRate").asDouble()).isEqualTo(0.8);
        assertThat(mine.get("quizzes").asInt()).isZero();

        String csv = mvc.perform(get("/admin/reports/trends").param("format", "csv").header("Authorization", admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(csv).startsWith("\"group\",\"lectures\"").contains("\"" + big + " · =Course " + big + "\"")
                .contains("\"0.800\"");
        // a cell that would start a spreadsheet formula is neutralised, and every cell is quoted
        assertThat(TrendController.cell("=SUM(A1)")).isEqualTo("\"'=SUM(A1)\"");
        assertThat(TrendController.cell("say \"hi\"")).isEqualTo("\"say \"\"hi\"\"\"");
    }

    @Test
    void onlyAdminsAndValidParameters() throws Exception {
        String admin = TestAuth.adminBearer(jwt, jdbc);
        String lecturer = TestAuth.bearer(jwt, TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b64l"),
                "pw-123456789"), "LECTURER");
        mvc.perform(get("/admin/reports/trends").header("Authorization", lecturer)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/reports/trends").param("groupBy", "student").header("Authorization", admin))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/admin/reports/trends").param("from", "2026-12-20").param("to", "2026-12-01")
                .header("Authorization", admin)).andExpect(status().isBadRequest());
        mvc.perform(get("/admin/reports/trends").param("groupBy", "lecturer").header("Authorization", admin))
                .andExpect(status().isOk());
    }
}
