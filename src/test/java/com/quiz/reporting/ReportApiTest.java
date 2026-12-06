package com.quiz.reporting;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B10 against MariaDB: the attendance export, the quiz report, access, auditing and the retention purge. */
class ReportApiTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;
    @Autowired RetentionPurge purge;

    long lecturerId;
    String lecturer;
    String other;
    long courseId;
    String code;
    long ama;
    long kofi;
    long venueId;
    long session1;
    long session2;
    long quizId;

    private long student(String index) {
        jdbc.update("INSERT INTO students (index_number) VALUES (?)", index);
        return jdbc.queryForObject("SELECT id FROM students WHERE index_number = ?", Long.class, index);
    }

    private long session(Instant opensAt) {
        jdbc.update("INSERT INTO lecture_sessions (course_id, venue_id, code, opened_by, opens_at, closes_at, closed_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)", courseId, venueId,
                UUID.randomUUID().toString().substring(0, 6).toUpperCase(), lecturerId, Timestamp.from(opensAt),
                Timestamp.from(opensAt.plusSeconds(600)), Timestamp.from(opensAt.plusSeconds(600)));
        return jdbc.queryForObject("SELECT MAX(id) FROM lecture_sessions WHERE course_id = ?", Long.class, courseId);
    }

    private void checkIn(long session, long student, String flags, Instant at) {
        jdbc.update("INSERT INTO attendance (lecture_session_id, student_id, status, source, inside_venue, accuracy_m, "
                        + "lat, lng, flags, created_at) VALUES (?, ?, 'present', 'checkin', TRUE, 12.0, 6.674, -1.573, ?, ?)",
                session, student, flags, Timestamp.from(at));
    }

    @BeforeEach
    void setUp() {
        lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b10"), "pw-123456789");
        lecturer = TestAuth.bearer(jwt, lecturerId, "LECTURER");
        other = TestAuth.bearer(jwt, TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b10o"), "pw-123456789"),
                "LECTURER");
        code = "RP " + UUID.randomUUID().toString().substring(0, 5).toUpperCase();
        jdbc.update("INSERT INTO courses (code, title, term, created_by) VALUES (?, 'Reports', '2026/27', ?)", code,
                lecturerId);
        TestAuth.teach(jdbc, code);
        courseId = jdbc.queryForObject("SELECT id FROM courses WHERE code = ?", Long.class, code);
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        jdbc.update("INSERT INTO venues (name, area) VALUES (?, ST_GeomFromText('POLYGON((0 0,0 1,1 1,1 0,0 0))', 4326))",
                "Hall " + suffix);
        venueId = jdbc.queryForObject("SELECT id FROM venues WHERE name = ?", Long.class, "Hall " + suffix);

        String amaIndex = "A" + suffix;
        String kofiIndex = "K" + suffix;
        ama = student(amaIndex);
        kofi = student(kofiIndex);
        jdbc.update("INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, '=SUM(1)', ?, ?)",
                courseId, "RA" + suffix, amaIndex);
        jdbc.update("INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, 'Kofi Boateng', ?, ?)",
                courseId, "RK" + suffix, kofiIndex);

        session1 = session(Instant.parse("2026-11-02T09:00:00Z"));
        session2 = session(Instant.parse("2026-11-04T09:00:00Z"));
        session(Instant.parse("2026-12-20T09:00:00Z")); // outside the range used below
        checkIn(session1, ama, "", Instant.parse("2026-11-02T09:01:00Z"));
        checkIn(session2, ama, "low_accuracy", Instant.parse("2026-11-04T09:02:00Z"));
        jdbc.update("INSERT INTO attendance (lecture_session_id, student_id, status, source, reason, marked_by, marked_at) "
                + "VALUES (?, ?, 'excused', 'manual', 'Clinic', ?, NOW(3))", session1, kofi, lecturerId);
    }

    private MvcResult export(String bearer, String format) throws Exception {
        return mvc.perform(get("/reports/attendance").param("courseId", String.valueOf(courseId))
                .param("from", "2026-11-01").param("to", "2026-11-30").param("format", format)
                .header("Authorization", bearer)).andReturn();
    }

    @Test
    void theCsvHasARowPerStudentAColumnPerLectureAndIsAudited() throws Exception {
        MvcResult res = export(lecturer, "csv");
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        assertThat(res.getResponse().getContentType()).startsWith("text/csv");
        String safeCode = code.replace(' ', '_');
        assertThat(res.getResponse().getHeader("Content-Disposition"))
                .isEqualTo("attachment; filename=\"attendance-" + safeCode + "-2026-11-01-2026-11-30.csv\"");
        String csv = new String(res.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        String[] lines = csv.split("\r\n");
        assertThat(lines).hasSize(3);
        assertThat(lines[0]).isEqualTo("﻿\"Index number\",\"Name\",\"2026-11-02 09:00 UTC\",\"2026-11-04 09:00 UTC\","
                + "\"Attended\",\"Absent\",\"Excused\",\"Attendance %\"");
        // sorted by name: "=SUM(1)" before "Kofi"; the formula shows as text
        assertThat(lines[1]).endsWith("\"'=SUM(1)\",\"present\",\"flagged\",\"2\",\"0\",\"0\",\"100.0\"");
        assertThat(lines[2]).endsWith("\"Kofi Boateng\",\"excused (manual)\",\"absent\",\"0\",\"1\",\"1\",\"0.0\"");

        Map<String, Object> audit = jdbc.queryForMap("SELECT actor_type, actor_id, action, target, details FROM audit_log "
                + "WHERE action = 'attendance.export' AND target = ? ORDER BY id DESC LIMIT 1", "course:" + courseId);
        assertThat(audit).containsEntry("actor_type", "LECTURER").containsEntry("actor_id", String.valueOf(lecturerId));
        assertThat((String) audit.get("details")).contains("\"format\":\"csv\"").contains("\"sessions\":2");
    }

    @Test
    void theXlsxOpensWithTheSameFigures() throws Exception {
        MvcResult res = export(lecturer, "xlsx");
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        assertThat(res.getResponse().getContentType())
                .isEqualTo("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(res.getResponse().getContentAsByteArray()))) {
            var s = book.getSheet("Attendance");
            assertThat(s.getRow(3).getCell(1).getStringCellValue()).isEqualTo("'=SUM(1)");
            assertThat(s.getRow(3).getCell(3).getStringCellValue()).isEqualTo("flagged");
            assertThat(s.getRow(3).getCell(7).getNumericCellValue()).isEqualTo(100.0);
            assertThat(s.getRow(4).getCell(2).getStringCellValue()).isEqualTo("excused (manual)");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'attendance.export' AND target = ? "
                + "AND details LIKE '%xlsx%'", Integer.class, "course:" + courseId)).isEqualTo(1);
    }

    @Test
    void rangesFormatsAndAccessAreChecked() throws Exception {
        String path = "/reports/attendance";
        mvc.perform(get(path).param("courseId", String.valueOf(courseId)).param("from", "2026-11-30")
                .param("to", "2026-11-01").param("format", "csv").header("Authorization", lecturer))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_range"));
        mvc.perform(get(path).param("courseId", String.valueOf(courseId)).param("from", "2026-01-01")
                .param("to", "2027-01-03").param("format", "csv").header("Authorization", lecturer))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_range"));
        mvc.perform(get(path).param("courseId", String.valueOf(courseId)).param("from", "2026-11-01")
                .param("to", "2026-11-30").param("format", "pdf").header("Authorization", lecturer))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
        mvc.perform(get(path).param("courseId", String.valueOf(courseId)).param("from", "1 Nov")
                .param("to", "2026-11-30").param("format", "csv").header("Authorization", lecturer))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));

        assertThat(export(other, "csv").getResponse().getStatus()).isEqualTo(404);
        assertThat(export(TestAuth.studentBearer(jwt), "csv").getResponse().getStatus()).isEqualTo(403);
        assertThat(mvc.perform(get(path).param("courseId", String.valueOf(courseId)).param("from", "2026-11-01")
                .param("to", "2026-11-30").param("format", "csv")).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(export(TestAuth.adminBearer(jwt, jdbc), "csv").getResponse().getStatus()).isEqualTo(200);
        // only the successful exports were audited (lecturer refusals and errors are not exports)
        assertThat(jdbc.queryForList("SELECT actor_type FROM audit_log WHERE action = 'attendance.export' AND target = ?",
                String.class, "course:" + courseId)).containsExactly("ADMIN");
    }

    /** A run over session2 with two questions in lap 1, Ama served both, Kofi served one. */
    private long run() {
        jdbc.update("INSERT INTO quizzes (title, owner, course_id, status, updated_at) "
                + "VALUES ('Week 1 quiz', '', ?, 'ready', CURRENT_TIMESTAMP(3))", courseId);
        quizId = jdbc.queryForObject("SELECT MAX(id) FROM quizzes WHERE course_id = ?", Long.class, courseId);
        for (int i = 1; i <= 2; i++) {
            jdbc.update("INSERT INTO questions (quiz_id, lap, position, topic, text, options, correct_option, status) "
                    + "VALUES (?, 1, ?, 'Costs', ?, JSON_OBJECT('A','a','B','b','C','c','D','d'), 'A', 'approved')",
                    quizId, i, "Question " + i);
        }
        var q = jdbc.queryForList("SELECT id FROM questions WHERE quiz_id = ? ORDER BY position", Long.class, quizId);
        jdbc.update("INSERT INTO quiz_runs (quiz_id, lecture_session_id, laps, unlocked_lap, lap_released_at) "
                + "VALUES (?, ?, 1, 1, NOW(3))", quizId, session2);
        long runId = jdbc.queryForObject("SELECT id FROM quiz_runs WHERE lecture_session_id = ?", Long.class, session2);
        jdbc.update("INSERT INTO attendance (lecture_session_id, student_id, status, source, flags) "
                + "VALUES (?, ?, 'present', 'checkin', '')", session2, kofi);
        for (long st : new long[]{ama, kofi}) {
            jdbc.update("INSERT INTO served_laps (run_id, student_id, lap, served_at) VALUES (?, ?, 1, NOW(3))", runId, st);
        }
        jdbc.update("INSERT INTO served_questions (run_id, student_id, lap, number, question_id) VALUES (?, ?, 1, 1, ?)",
                runId, ama, q.get(0));
        jdbc.update("INSERT INTO served_questions (run_id, student_id, lap, number, question_id) VALUES (?, ?, 1, 2, ?)",
                runId, ama, q.get(1));
        jdbc.update("INSERT INTO served_questions (run_id, student_id, lap, number, question_id) VALUES (?, ?, 1, 1, ?)",
                runId, kofi, q.get(1));
        jdbc.update("INSERT INTO run_answers (run_id, student_id, question_id, lap, chosen, time_ms, correct, received_at) "
                + "VALUES (?, ?, ?, 1, 'A', 3000, TRUE, NOW(3))", runId, ama, q.get(0));
        jdbc.update("INSERT INTO run_answers (run_id, student_id, question_id, lap, chosen, time_ms, correct, received_at) "
                + "VALUES (?, ?, ?, 1, 'C', 5000, FALSE, NOW(3))", runId, ama, q.get(1));
        jdbc.update("INSERT INTO run_answers (run_id, student_id, question_id, lap, chosen, time_ms, correct, received_at) "
                + "VALUES (?, ?, ?, 1, 'A', 2000, TRUE, NOW(3))", runId, kofi, q.get(1));
        return runId;
    }

    @Test
    void theQuizReportCountsServedQuestionsOnly() throws Exception {
        long runId = run();
        MvcResult res = mvc.perform(get("/quiz-runs/" + runId + "/report").header("Authorization", lecturer))
                .andExpect(status().isOk()).andReturn();
        JsonNode r = mapper.readTree(res.getResponse().getContentAsString());
        assertThat(r.get("title").asString()).isEqualTo("Week 1 quiz");
        assertThat(r.get("status").asString()).isEqualTo("live");
        assertThat(r.get("checkedIn").asInt()).isEqualTo(2);
        assertThat(r.get("participants").asInt()).isEqualTo(2);
        assertThat(r.get("averageAccuracy").asDouble()).isEqualTo(0.6667); // 2 correct of 3 served
        assertThat(r.get("averageTimeMs").asInt()).isEqualTo(3333);
        // Kofi: 1/1 in 2 s; Ama: 1/2 in 8 s
        assertThat(r.get("ranking").get(0).get("displayName").asString()).isEqualTo("Kofi Boateng");
        assertThat(r.get("ranking").get(0).get("total").asInt()).isEqualTo(1);
        assertThat(r.get("ranking").get(1).get("displayName").asString()).isEqualTo("=SUM(1)");
        assertThat(r.get("ranking").get(1).get("indexNumber").asString()).startsWith("A");
        assertThat(r.get("questions")).hasSize(2);
        assertThat(r.get("questions").get(1).get("served").asInt()).isEqualTo(2);
        assertThat(r.get("questions").get(1).get("correctShare").asDouble()).isEqualTo(0.5);
        assertThat(r.get("questions").get(1).at("/optionCounts/C").asInt()).isEqualTo(1);
        assertThat(r.get("topics").get(0).get("topic").asString()).isEqualTo("Costs");

        mvc.perform(get("/quiz-runs/" + runId + "/report").header("Authorization", other))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("run_not_found"));
        mvc.perform(get("/quiz-runs/999999999/report").header("Authorization", lecturer))
                .andExpect(status().isNotFound());
        mvc.perform(get("/quiz-runs/" + runId + "/report").header("Authorization", TestAuth.studentBearer(jwt)))
                .andExpect(status().isForbidden());
    }

    @Test
    void thePurgeClearsOldLocationsAndKeepsTheMark() {
        Instant old = Instant.now().minus(purge.days() + 1, ChronoUnit.DAYS);
        long oldSession = session(old);
        checkIn(oldSession, ama, "low_accuracy", old);
        Instant recent = Instant.now().minus(purge.days() - 1, ChronoUnit.DAYS);
        long recentSession = session(recent);
        checkIn(recentSession, ama, "", recent);

        assertThat(purge.purge()).isGreaterThanOrEqualTo(1);

        Map<String, Object> cleared = jdbc.queryForMap("SELECT status, flags, lat, lng, accuracy_m, inside_venue "
                + "FROM attendance WHERE lecture_session_id = ?", oldSession);
        assertThat(cleared).containsEntry("status", "present").containsEntry("flags", "low_accuracy");
        assertThat(cleared.get("lat")).isNull();
        assertThat(cleared.get("lng")).isNull();
        assertThat(cleared.get("accuracy_m")).isNull();
        assertThat(cleared.get("inside_venue")).isNull();
        assertThat(jdbc.queryForObject("SELECT lat FROM attendance WHERE lecture_session_id = ?", Object.class,
                recentSession)).isNotNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'retention.purge' "
                + "AND actor_type = 'SYSTEM'", Integer.class)).isGreaterThanOrEqualTo(1);
        assertThat(purge.days()).isEqualTo(400);
    }
}
