package com.quiz.quiz;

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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * B21 against MariaDB: the autopilot opens laps and ends quizzes through the same guarded updates as the lecturer.
 *
 * <p>Each lecture's check-in is set to close an hour from now, so the real scheduler (shared by every test class)
 * never acts on these runs; the tests call {@link RunAutopilot#run} with a moment after that instead.
 */
class RunAutopilotApiTest extends MariaDbTestBase {

    static final List<List<Double>> HALL = List.of(
            List.of(-1.5730, 6.6740), List.of(-1.5720, 6.6740), List.of(-1.5720, 6.6748),
            List.of(-1.5730, 6.6748), List.of(-1.5730, 6.6740));

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;
    @Autowired RunAutopilot autopilot;
    @Autowired RunControlService control;

    String lecturer;
    long courseId;
    long venueId;
    String prefix;

    @BeforeEach
    void setUp() throws Exception {
        String admin = TestAuth.adminBearer(jwt, jdbc);
        long lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b21"), "pw-123456789");
        lecturer = TestAuth.bearer(jwt, lecturerId, "LECTURER");
        prefix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        jdbc.update("INSERT INTO courses (code, title, term, created_by) VALUES (?, 'Pricing', '2026/27', ?)",
                "AP" + prefix, lecturerId);
        TestAuth.teach(jdbc, "AP" + prefix);
        courseId = jdbc.queryForObject("SELECT id FROM courses WHERE code = ?", Long.class, "AP" + prefix);
        venueId = json(send(post("/venues"), admin, Map.of("name", "Hall " + prefix,
                "area", Map.of("type", "Polygon", "coordinates", List.of(HALL)))).andExpect(status().isCreated()))
                .get("id").asLong();
    }

    // ── helpers ──

    private ResultActions send(MockHttpServletRequestBuilder req, String bearer, Object body) throws Exception {
        return mvc.perform(req.header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    /** A ready 2-lap quiz (2 questions of 30 s in each lap), opened in a lecture whose check-in closes in an hour. */
    private JsonNode lecture() throws Exception {
        List<Map<String, Object>> questions = new ArrayList<>();
        for (int lap = 1; lap <= 2; lap++) {
            for (int i = 1; i <= 2; i++) {
                Map<String, Object> q = new HashMap<>(Map.of("lap", lap, "text", "Lap " + lap + " case " + i,
                        "options", List.of("A1", "B1", "C1", "D1"), "correct", "A", "seconds", 30));
                questions.add(q);
            }
        }
        JsonNode quiz = json(send(post("/quizzes"), lecturer, Map.of("courseId", String.valueOf(courseId),
                "title", "Autopilot " + prefix + UUID.randomUUID(), "status", "ready", "randomise", false,
                "defaultSeconds", 30, "laps", List.of(Map.of("lap", 1), Map.of("lap", 2)), "questions", questions))
                .andExpect(status().isCreated()));
        JsonNode session = json(send(post("/lecture-sessions"), lecturer, Map.of("courseId", String.valueOf(courseId),
                "venueId", String.valueOf(venueId), "quizId", quiz.get("id").asString()))
                .andExpect(status().isCreated()));
        // B56: the lecturer starts the quiz; the autopilot takes it from there
        send(post("/quiz-runs/" + session.get("runId").asString() + "/start"), lecturer, Map.of())
                .andExpect(status().isOk());
        jdbc.update("UPDATE lecture_sessions SET closes_at = ? WHERE id = ?", Timestamp.from(closesAt()),
                session.get("id").asLong());
        return session;
    }

    private static Instant closesAt() {
        return Instant.now().plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
    }

    private Instant checkInEnd(JsonNode session) {
        return jdbc.queryForObject("SELECT closes_at FROM lecture_sessions WHERE id = ?", Timestamp.class,
                session.get("id").asLong()).toInstant();
    }

    /** Registers, links and checks in a student; returns their bearer. */
    private String checkedIn(JsonNode session, String index) throws Exception {
        jdbc.update("INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, ?, ?, ?)",
                courseId, "Student " + index, "R" + index, index);
        jdbc.update("INSERT IGNORE INTO students (index_number) VALUES (?)", index);
        jdbc.update("UPDATE students SET google_sub = ? WHERE index_number = ?", "sub-" + index, index);
        long id = jdbc.queryForObject("SELECT id FROM students WHERE index_number = ?", Long.class, index);
        String t = "Bearer " + jwt.issue(String.valueOf(id), "STUDENT", "STUDENT", true).value();
        send(post("/checkin"), t, Map.of("code", session.get("code").asString(), "indexNumber", index,
                "lat", 6.6744, "lng", -1.5725, "accuracy", 10.7)).andExpect(status().isCreated());
        return t;
    }

    /** Fetches the lap and answers every question in it. */
    private void playLap(String bearer, String runId, int lap) throws Exception {
        JsonNode served = json(mvc.perform(get("/quiz-runs/" + runId + "/laps/" + lap).header("Authorization", bearer))
                .andExpect(status().isOk()));
        List<Map<String, Object>> answers = new ArrayList<>();
        served.get("questions").forEach(q -> answers.add(Map.of("questionId", q.get("id").asString(), "option", "A")));
        send(post("/quiz-runs/" + runId + "/answers"), bearer, Map.of("answers", answers)).andExpect(status().isOk());
    }

    private Map<String, Object> run(String runId) {
        return jdbc.queryForMap("SELECT unlocked_lap, ended_at FROM quiz_runs WHERE id = ?", Long.parseLong(runId));
    }

    private List<String> audit(String runId) {
        return jdbc.queryForList("SELECT CONCAT(actor_type, ' ', action) FROM audit_log WHERE target = ? ORDER BY id",
                String.class, "quiz_run:" + runId);
    }

    private JsonNode state(String bearer, String runId) throws Exception {
        return json(mvc.perform(get("/quiz-runs/" + runId + "/state").header("Authorization", bearer))
                .andExpect(status().isOk()));
    }

    // ── the rules, end to end ──

    @Test
    void whenEveryoneHasFinishedTheNextLapOpensThenTheQuizEndsAfterTheLastLap() throws Exception {
        JsonNode session = lecture();
        String runId = session.get("runId").asString();
        String ama = checkedIn(session, prefix + "01");
        String kofi = checkedIn(session, prefix + "02");
        playLap(ama, runId, 1);
        playLap(kofi, runId, 1);
        Instant closed = checkInEnd(session);

        // everyone is done, but check-in is still open: late students may still come for lap 1
        autopilot.run(closed.minusSeconds(1));
        assertThat(run(runId).get("unlocked_lap")).isEqualTo(1);

        // check-in closed and everyone done: lap 2 opens, as for the lecturer (event, audit as SYSTEM)
        autopilot.run(closed.plusSeconds(1));
        assertThat(run(runId).get("unlocked_lap")).isEqualTo(2);
        assertThat(state(ama, runId).get("unlockedLap").asInt()).isEqualTo(2);
        assertThat(audit(runId)).containsExactly("LECTURER quiz_run.start", "SYSTEM quiz_run.auto_unlock");

        // lap 2: only Ama finishes; the quiz ends when lap 2's time (60 s) and the grace are up
        playLap(ama, runId, 2);
        Instant lap2 = jdbc.queryForObject("SELECT lap_released_at FROM quiz_runs WHERE id = ?", Timestamp.class,
                Long.parseLong(runId)).toInstant();
        Instant start = lap2.isAfter(closed) ? lap2 : closed;
        autopilot.run(start.plusSeconds(60 + 59));
        assertThat(run(runId).get("ended_at")).isNull();
        autopilot.run(start.plusSeconds(60 + 60));
        assertThat(run(runId).get("ended_at")).isNotNull();
        assertThat(state(kofi, runId).get("status").asString()).isEqualTo("ended");
        assertThat(jdbc.queryForObject("SELECT details FROM audit_log WHERE target = ? AND action = "
                + "'quiz_run.auto_end'", String.class, "quiz_run:" + runId)).contains("last_lap");

        // an ended run is left alone
        assertThat(autopilot.run(start.plusSeconds(100_000))).isZero();
        assertThat(audit(runId)).containsExactly("LECTURER quiz_run.start", "SYSTEM quiz_run.auto_unlock", "SYSTEM quiz_run.auto_end");
    }

    @Test
    void withNobodyCheckedInTheLapsStillRunOutAndTheQuizEnds() throws Exception {
        JsonNode session = lecture();
        String runId = session.get("runId").asString();
        Instant closed = checkInEnd(session);
        // lap 1: 60 s of questions + 60 s grace after check-in closed
        autopilot.run(closed.plusSeconds(119));
        assertThat(run(runId).get("unlocked_lap")).isEqualTo(1);
        autopilot.run(closed.plusSeconds(120));
        assertThat(run(runId).get("unlocked_lap")).isEqualTo(2);
        autopilot.run(closed.plusSeconds(10_000));
        assertThat(run(runId).get("ended_at")).isNotNull();
    }

    @Test
    void theLecturerAndTheAutopilotNeverOpenTheSameLapTwice() throws Exception {
        JsonNode session = lecture();
        String runId = session.get("runId").asString();
        send(post("/quiz-runs/" + runId + "/unlock"), lecturer, Map.of("lap", 2)).andExpect(status().isOk());
        // the autopilot's step for lap 2 loses quietly; nothing is audited or sent twice
        assertThat(control.autoUnlock(Long.parseLong(runId), 2)).isFalse();
        send(post("/quiz-runs/" + runId + "/end"), lecturer, Map.of()).andExpect(status().isOk());
        assertThat(control.autoEnd(Long.parseLong(runId), "idle")).isFalse();
        assertThat(audit(runId)).containsExactly("LECTURER quiz_run.start", "LECTURER quiz_run.unlock", "LECTURER quiz_run.end");
    }

    @Test
    void aLecturerCanStillOpenALapEarlyWhileCheckInIsOpen() throws Exception {
        JsonNode session = lecture();
        String runId = session.get("runId").asString();
        send(post("/quiz-runs/" + runId + "/unlock"), lecturer, Map.of("lap", 2)).andExpect(status().isOk());
        assertThat(run(runId).get("unlocked_lap")).isEqualTo(2);
        autopilot.run(checkInEnd(session).minusSeconds(1));
        assertThat(run(runId).get("ended_at")).isNull();
    }
}
