package com.quiz.quiz;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B8 against MariaDB: quizzes, runs linked to lecture sessions, the play rules, timing, ranking and events. */
class QuizPlayApiTest extends MariaDbTestBase {

    static final List<List<Double>> HALL = List.of(
            List.of(-1.5730, 6.6740), List.of(-1.5720, 6.6740), List.of(-1.5720, 6.6748),
            List.of(-1.5730, 6.6748), List.of(-1.5730, 6.6740));

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;
    @Autowired RankingService ranking;
    @Autowired RunControlService control;
    @Autowired com.quiz.ai.CoachRepository coachRepository;
    @Autowired com.quiz.course.CourseAccess courseAccess;
    @LocalServerPort int port;

    String admin;
    String lecturer;
    String otherLecturer;
    long courseId;
    long venueId;
    String prefix;

    @BeforeEach
    void setUp() throws Exception {
        admin = TestAuth.adminBearer(jwt, jdbc);
        long lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b8"), "pw-123456789");
        lecturer = TestAuth.bearer(jwt, lecturerId, "LECTURER");
        otherLecturer = TestAuth.bearer(jwt, TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b8o"),
                "pw-123456789"), "LECTURER");
        prefix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        jdbc.update("INSERT INTO courses (code, title, term, created_by) VALUES (?, 'Marketing', '2026/27', ?)",
                "MK" + prefix, lecturerId);
        TestAuth.teach(jdbc, "MK" + prefix);
        courseId = jdbc.queryForObject("SELECT id FROM courses WHERE code = ?", Long.class, "MK" + prefix);
        venueId = json(send(post("/venues"), admin, Map.of("name", "Hall " + prefix,
                "area", Map.of("type", "Polygon", "coordinates", List.of(HALL)))).andExpect(status().isCreated()))
                .get("id").asLong();
    }

    // ── helpers ──

    private ResultActions send(MockHttpServletRequestBuilder req, String bearer, Object body) throws Exception {
        return mvc.perform(req.header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    private ResultActions call(MockHttpServletRequestBuilder req, String bearer) throws Exception {
        return mvc.perform(req.header("Authorization", bearer));
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private static Map<String, Object> question(int lap, String text, String correct) {
        Map<String, Object> q = new HashMap<>();
        q.put("lap", lap);
        q.put("topic", "Pricing");
        q.put("text", text);
        q.put("options", List.of("Raise prices", "Cut costs", "Hold", "Exit"));
        q.put("correct", correct);
        q.put("explanation", "Because of demand.");
        q.put("seconds", 30);
        return q;
    }

    /** n questions in lap 1 (all answer "A") and m in lap 2. */
    private Map<String, Object> quizBody(boolean randomise, Integer x, int n, int m, String status) {
        List<Map<String, Object>> questions = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            questions.add(question(1, "Lap 1 case " + i, "A"));
        }
        for (int i = 1; i <= m; i++) {
            questions.add(question(2, "Lap 2 case " + i, "B"));
        }
        Map<String, Object> lap1 = new HashMap<>();
        lap1.put("lap", 1);
        lap1.put("questionsPerStudent", x);
        return new HashMap<>(Map.of("courseId", String.valueOf(courseId), "title", "Pricing cases " + prefix,
                "status", status, "randomise", randomise, "defaultSeconds", 30,
                "laps", m > 0 ? List.of(lap1, Map.of("lap", 2)) : List.of(lap1), "questions", questions));
    }

    private JsonNode createQuiz(Map<String, Object> body) throws Exception {
        return json(send(post("/quizzes"), lecturer, body).andExpect(status().isCreated()));
    }

    /** Opens a lecture with the quiz and (B56) starts the quiz, so lap 1 is open as soon as students check in. */
    private JsonNode openWithQuiz(String quizId) throws Exception {
        JsonNode session = openWithoutStarting(quizId);
        send(post("/quiz-runs/" + session.get("runId").asString() + "/start"), lecturer, Map.of())
                .andExpect(status().isOk()).andExpect(jsonPath("$.unlockedLap").value(1));
        return session;
    }

    private JsonNode openWithoutStarting(String quizId) throws Exception {
        return json(send(post("/lecture-sessions"), lecturer, Map.of("courseId", String.valueOf(courseId),
                "venueId", String.valueOf(venueId), "quizId", quizId)).andExpect(status().isCreated()));
    }

    private long student(String index, String name) {
        jdbc.update("INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, ?, ?, ?)",
                courseId, name, "R" + index, index);
        jdbc.update("INSERT IGNORE INTO students (index_number) VALUES (?)", index);
        jdbc.update("UPDATE students SET google_sub = ? WHERE index_number = ?", "sub-" + index, index);
        return jdbc.queryForObject("SELECT id FROM students WHERE index_number = ?", Long.class, index);
    }

    private String token(long studentId) {
        return "Bearer " + jwt.issue(String.valueOf(studentId), "STUDENT", "STUDENT", true).value();
    }

    /** Registers, links and checks in a student; returns their bearer. */
    private String checkedIn(JsonNode session, String index, String name) throws Exception {
        String t = token(student(index, name));
        JsonNode r = json(send(post("/checkin"), t, Map.of("code", session.get("code").asString(), "indexNumber", index,
                "lat", 6.6744, "lng", -1.5725, "accuracy", 10)).andExpect(status().isCreated()));
        assertThat(r.get("runId").asString()).isEqualTo(session.get("runId").asString());
        return t;
    }

    private List<String> lapIds(String bearer, String runId, int lap) throws Exception {
        JsonNode served = json(call(get("/quiz-runs/" + runId + "/laps/" + lap), bearer).andExpect(status().isOk()));
        List<String> ids = new ArrayList<>();
        served.get("questions").forEach(q -> ids.add(q.get("id").asString()));
        return ids;
    }

    private JsonNode answer(String bearer, String runId, List<Map<String, Object>> answers) throws Exception {
        return json(send(post("/quiz-runs/" + runId + "/answers"), bearer, Map.of("answers", answers))
                .andExpect(status().isOk()));
    }

    private static Map<String, Object> ans(String questionId, String option, Integer elapsedMs) {
        Map<String, Object> a = new HashMap<>();
        a.put("questionId", questionId);
        a.put("option", option);
        if (elapsedMs != null) {
            a.put("elapsedMs", elapsedMs);
        }
        return a;
    }

    /** Moves the student's first serving of the lap into the past, so answers take measurable time. */
    private void servedSecondsAgo(String runId, String bearer, int lap, int seconds) {
        long studentId = Long.parseLong(jwt.decoder().decode(bearer.substring(7)).getSubject());
        jdbc.update("UPDATE served_laps SET served_at = NOW(3) - INTERVAL ? SECOND WHERE run_id = ? AND student_id = ? "
                + "AND lap = ?", seconds, Long.parseLong(runId), studentId, lap);
    }

    /** Moves the run's stored answers into the past (the previous answer starts the next answer's time). */
    private void answeredSecondsAgo(String runId, int seconds) {
        jdbc.update("UPDATE run_answers SET received_at = NOW(3) - INTERVAL ? SECOND WHERE run_id = ?", seconds,
                Long.parseLong(runId));
        jdbc.update("UPDATE served_laps SET served_at = LEAST(served_at, NOW(3) - INTERVAL ? SECOND) WHERE run_id = ?",
                seconds + 1, Long.parseLong(runId));
    }

    // ── quizzes ──

    @Test
    void lecturersCreateReadUpdateApproveAndDeleteQuizzes() throws Exception {
        JsonNode quiz = createQuiz(quizBody(false, null, 2, 1, "draft"));
        String id = quiz.get("id").asString();
        assertThat(quiz.get("questionCount").asInt()).isEqualTo(3);
        assertThat(quiz.get("draftCount").asInt()).isZero();
        assertThat(quiz.get("laps").get(0).get("approvedCount").asInt()).isEqualTo(2);
        assertThat(quiz.get("questions").get(0).get("correct").asString()).isEqualTo("A");
        assertThat(quiz.get("questions").get(0).get("options").size()).isEqualTo(4);
        assertThat(quiz.get("questions").get(1).get("position").asInt()).isEqualTo(2);

        call(get("/quizzes/" + id), otherLecturer).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("quiz_not_found"));
        call(get("/quizzes/" + id), admin).andExpect(status().isOk());
        JsonNode list = json(mvc.perform(get("/quizzes").param("courseId", String.valueOf(courseId))
                .header("Authorization", lecturer)).andExpect(status().isOk()));
        assertThat(list.size()).isEqualTo(1);
        assertThat(list.get(0).has("questions")).isFalse();

        // replace: keep the first question (edited), drop the second, add one; version must match
        Map<String, Object> update = quizBody(true, null, 0, 0, "ready");
        Map<String, Object> kept = question(1, "Edited case", "C");
        kept.put("id", quiz.get("questions").get(0).get("id").asString());
        update.put("questions", List.of(kept, question(1, "New case", "D")));
        update.put("laps", List.of(Map.of("lap", 1)));
        update.put("version", quiz.get("version").asInt());
        JsonNode updated = json(send(put("/quizzes/" + id), lecturer, update).andExpect(status().isOk()));
        assertThat(updated.get("questionCount").asInt()).isEqualTo(2);
        assertThat(updated.get("randomise").asBoolean()).isTrue();
        assertThat(updated.get("questions").get(0).get("text").asString()).isEqualTo("Edited case");
        assertThat(updated.get("questions").get(0).get("id").asString()).isEqualTo(kept.get("id"));
        send(put("/quizzes/" + id), lecturer, update).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("quiz_edit_conflict"));

        Map<String, Object> stranger = new HashMap<>(update);
        Map<String, Object> foreign = question(1, "Not mine", "A");
        foreign.put("id", "999999");
        stranger.put("questions", List.of(foreign));
        stranger.put("version", updated.get("version").asInt());
        send(put("/quizzes/" + id), lecturer, stranger).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("question_not_in_quiz"));

        // an AI draft stays a draft when edited, and is approved through the approve route
        jdbc.update("UPDATE questions SET status = 'draft', ai_generated = TRUE WHERE id = ?",
                Long.parseLong((String) kept.get("id")));
        Map<String, Object> again = new HashMap<>(update);
        again.put("version", updated.get("version").asInt());
        JsonNode afterEdit = json(send(put("/quizzes/" + id), lecturer, again).andExpect(status().isOk()));
        assertThat(afterEdit.get("draftCount").asInt()).isEqualTo(1);
        send(post("/quizzes/" + id + "/questions/approve"), lecturer, Map.of("questionIds", List.of("999999")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("question_not_in_quiz"));
        JsonNode approved = json(send(post("/quizzes/" + id + "/questions/approve"), lecturer,
                Map.of("questionIds", List.of(kept.get("id")))).andExpect(status().isOk()));
        assertThat(approved.get("draftCount").asInt()).isZero();

        call(delete("/quizzes/" + id), otherLecturer).andExpect(status().isNotFound());
        call(delete("/quizzes/" + id), lecturer).andExpect(status().isNoContent());
        call(get("/quizzes/" + id), lecturer).andExpect(status().isNotFound());
    }

    @Test
    void lapSettingsAreChecked() throws Exception {
        Map<String, Object> gap = quizBody(false, null, 2, 0, "draft");
        gap.put("laps", List.of(Map.of("lap", 1), Map.of("lap", 3)));
        send(post("/quizzes"), lecturer, gap).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_lap_settings"));
        Map<String, Object> outside = quizBody(false, null, 2, 1, "draft");
        outside.put("laps", List.of(Map.of("lap", 1)));
        send(post("/quizzes"), lecturer, outside).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_lap_settings"));
        send(post("/quizzes"), lecturer, quizBody(false, 3, 2, 0, "draft")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_lap_settings"));
        Map<String, Object> threeOptions = quizBody(false, null, 1, 0, "draft");
        Map<String, Object> q = question(1, "Short", "A");
        q.put("options", List.of("a", "b", "c"));
        threeOptions.put("questions", List.of(q));
        send(post("/quizzes"), lecturer, threeOptions).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"));
        Map<String, Object> notMine = quizBody(false, null, 1, 0, "draft");
        send(post("/quizzes"), otherLecturer, notMine).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("course_not_found"));
    }

    @Test
    void lecturerTextIsStoredAsPlainText() throws Exception {
        Map<String, Object> body = quizBody(false, null, 1, 0, "draft");
        Map<String, Object> q = question(1, "Which price? <script>alert('x')</script><b>Pick one</b>", "A");
        q.put("options", List.of("<i>Raise</i> prices", "AT&T's < cost", "Hold<img src=x onerror=alert(1)>", "Exit"));
        q.put("explanation", "<a href=\"javascript:alert(1)\">Demand</a> rose.");
        q.put("topic", "<u>Pricing</u>");
        body.put("questions", List.of(q));
        String quizId = createQuiz(body).path("id").asString();
        Map<String, Object> stored = jdbc.queryForMap("SELECT text, topic, explanation, JSON_VALUE(options, '$.A') a, "
                + "JSON_VALUE(options, '$.B') b, JSON_VALUE(options, '$.C') c FROM questions WHERE quiz_id = ?",
                Long.parseLong(quizId));
        assertThat(stored.get("text")).isEqualTo("Which price? Pick one");
        assertThat(stored.get("topic")).isEqualTo("Pricing");
        assertThat(stored.get("explanation")).isEqualTo("Demand rose.");
        assertThat(stored.get("a")).isEqualTo("Raise prices");
        assertThat(stored.get("b")).isEqualTo("AT&T's < cost");
        assertThat(stored.get("c")).isEqualTo("Hold");

        // a question that is nothing but markup would be empty: refused, not stored blank
        Map<String, Object> onlyScript = quizBody(false, null, 1, 0, "draft");
        onlyScript.put("questions", List.of(question(1, "<script>alert(1)</script>", "A")));
        send(post("/quizzes"), lecturer, onlyScript).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"));
    }

    @Test
    void aLectureOpensOnlyWithAReadyQuizOfItsCourse() throws Exception {
        String draft = createQuiz(quizBody(false, null, 2, 0, "draft")).get("id").asString();
        send(post("/lecture-sessions"), lecturer, Map.of("courseId", String.valueOf(courseId),
                "venueId", String.valueOf(venueId), "quizId", draft)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("quiz_not_ready"));

        // a quiz of the same lecturer's other course
        jdbc.update("INSERT INTO courses (code, title, term, created_by) SELECT ?, 'Other', '2026/27', created_by "
                + "FROM courses WHERE id = ?", "OT" + prefix, courseId);
        TestAuth.teach(jdbc, "OT" + prefix);
        long other = jdbc.queryForObject("SELECT id FROM courses WHERE code = ?", Long.class, "OT" + prefix);
        Map<String, Object> body = quizBody(false, null, 1, 0, "ready");
        body.put("courseId", String.valueOf(other));
        String elsewhere = createQuiz(body).get("id").asString();
        send(post("/lecture-sessions"), lecturer, Map.of("courseId", String.valueOf(courseId),
                "venueId", String.valueOf(venueId), "quizId", elsewhere)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("quiz_course_mismatch"));

        JsonNode quiz = createQuiz(quizBody(false, null, 2, 1, "ready"));
        JsonNode session = openWithQuiz(quiz.get("id").asString());
        assertThat(session.get("runId").isNull()).isFalse();
        assertThat(session.get("quizTitle").asString()).isEqualTo("Pricing cases " + prefix);

        // while the run is live, the quiz can't be edited; it can never be deleted once run
        Map<String, Object> update = quizBody(false, null, 2, 1, "ready");
        update.put("version", quiz.get("version").asInt());
        send(put("/quizzes/" + quiz.get("id").asString()), lecturer, update).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("quiz_in_use"));
        call(delete("/quizzes/" + quiz.get("id").asString()), lecturer).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("quiz_in_use"));
    }

    // ── play ──

    @Test
    void onlyCheckedInStudentsPlayAndLapsUnlockInOrder() throws Exception {
        JsonNode session = openWithQuiz(createQuiz(quizBody(false, null, 3, 2, "ready")).get("id").asString());
        String runId = session.get("runId").asString();
        String outsider = token(student(prefix + "X1", "Not Here"));
        call(get("/quiz-runs/" + runId + "/state"), outsider).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("not_checked_in"));
        call(get("/quiz-runs/" + runId + "/laps/1"), outsider).andExpect(status().isForbidden());
        call(get("/play/current"), outsider).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("no_active_quiz"));

        String kofi = checkedIn(session, prefix + "01", "Kofi Mensah");
        JsonNode state = json(call(get("/play/current"), kofi).andExpect(status().isOk()));
        assertThat(state.get("runId").asString()).isEqualTo(runId);
        assertThat(state.get("unlockedLap").asInt()).isEqualTo(1);
        assertThat(state.get("laps").asInt()).isEqualTo(2);

        String lap1 = call(get("/quiz-runs/" + runId + "/laps/1"), kofi).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(lap1).doesNotContain("correct").doesNotContain("explanation").doesNotContain("Because of demand");
        assertThat(mapper.readTree(lap1).get("questions").get(0).get("number").asInt()).isEqualTo(1);
        call(get("/quiz-runs/" + runId + "/laps/2"), kofi).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("lap_locked"));
        call(get("/quiz-runs/" + runId + "/laps/3"), kofi).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("no_such_lap"));

        send(post("/quiz-runs/" + runId + "/unlock"), lecturer, Map.of("lap", 3)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_lap"));
        send(post("/quiz-runs/" + runId + "/unlock"), otherLecturer, Map.of("lap", 2)).andExpect(status().isNotFound());
        send(post("/quiz-runs/" + runId + "/unlock"), kofi, Map.of("lap", 2)).andExpect(status().isForbidden());
        send(post("/quiz-runs/" + runId + "/unlock"), lecturer, Map.of("lap", 2)).andExpect(status().isOk())
                .andExpect(jsonPath("$.unlockedLap").value(2));
        assertThat(lapIds(kofi, runId, 2)).hasSize(2);
    }

    @Test
    void randomiseGivesEachStudentTheirOwnStableOrder() throws Exception {
        JsonNode session = openWithQuiz(createQuiz(quizBody(true, null, 8, 0, "ready")).get("id").asString());
        String runId = session.get("runId").asString();
        String a = checkedIn(session, prefix + "11", "Ama Owusu");
        String b = checkedIn(session, prefix + "12", "Yaw Boateng");
        List<String> first = lapIds(a, runId, 1);
        List<String> second = lapIds(b, runId, 1);
        assertThat(first).hasSize(8).containsExactlyInAnyOrderElementsOf(second);
        assertThat(first).isNotEqualTo(second);
        assertThat(lapIds(a, runId, 1)).isEqualTo(first);   // a reload gives the same order
        // the order is the documented seed's
        long runNumber = Long.parseLong(runId);
        long studentA = Long.parseLong(jwt.decoder().decode(a.substring(7)).getSubject());
        List<Long> inPosition = jdbc.queryForList("SELECT id FROM questions WHERE quiz_id = ? ORDER BY position",
                Long.class, Long.parseLong(session.get("quizId").asString()));
        assertThat(QuestionOrder.serve(inPosition, true, null, runNumber, studentA, 1).stream().map(String::valueOf)
                .toList()).isEqualTo(first);
    }

    @Test
    void withoutRandomiseEveryoneGetsThePositionOrder() throws Exception {
        JsonNode session = openWithQuiz(createQuiz(quizBody(false, null, 4, 0, "ready")).get("id").asString());
        String runId = session.get("runId").asString();
        List<String> a = lapIds(checkedIn(session, prefix + "21", "Esi Ofori"), runId, 1);
        List<String> b = lapIds(checkedIn(session, prefix + "22", "Kojo Asare"), runId, 1);
        assertThat(a).isEqualTo(b);
        assertThat(a.stream().map(Long::parseLong).toList()).isSorted();
    }

    @Test
    void eachStudentGetsXOfTheLapsNQuestionsAndIsScoredOnThoseOnly() throws Exception {
        JsonNode session = openWithQuiz(createQuiz(quizBody(true, 3, 5, 0, "ready")).get("id").asString());
        String runId = session.get("runId").asString();
        String a = checkedIn(session, prefix + "31", "Akua Darko");
        String b = checkedIn(session, prefix + "32", "Nana Adjei");
        List<String> servedA = lapIds(a, runId, 1);
        List<String> servedB = lapIds(b, runId, 1);
        assertThat(servedA).hasSize(3).doesNotHaveDuplicates();
        assertThat(servedB).hasSize(3);
        assertThat(lapIds(a, runId, 1)).isEqualTo(servedA);

        List<String> notServed = jdbc.queryForList("SELECT id FROM questions WHERE quiz_id = ?", Long.class,
                Long.parseLong(session.get("quizId").asString())).stream().map(String::valueOf)
                .filter(id -> !servedA.contains(id)).toList();
        send(post("/quiz-runs/" + runId + "/answers"), a, Map.of("answers", List.of(ans(notServed.getFirst(), "A", 2000))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("not_served"))
                .andExpect(jsonPath("$.details.questionIds[0]").value(notServed.getFirst()));

        servedSecondsAgo(runId, a, 1, 30);
        JsonNode ack = answer(a, runId, servedA.stream().map(id -> ans(id, "A", 2000)).toList());
        assertThat(ack.get("acknowledged").size()).isEqualTo(3);
        assertThat(ack.get("ranking").get("own").get("correct").asInt()).isEqualTo(3);
        assertThat(ack.get("ranking").get("own").get("total").asInt()).isEqualTo(3);
        JsonNode result = json(call(get("/quiz-runs/" + runId + "/result"), a).andExpect(status().isOk()));
        assertThat(result.get("laps").get(0).get("accuracy").asDouble()).isEqualTo(1.0);
        assertThat(result.get("completedAt").isNull()).isFalse();
    }

    @Test
    void timeIsTheServersAndQuickAnswersGetNoCredit() throws Exception {
        JsonNode session = openWithQuiz(createQuiz(quizBody(false, null, 4, 0, "ready")).get("id").asString());
        String runId = session.get("runId").asString();
        String s = checkedIn(session, prefix + "41", "Efua Mensah");
        List<String> ids = lapIds(s, runId, 1);

        // just served: the server has seen only a few ms, whatever the client says
        answer(s, runId, List.of(ans(ids.get(0), "A", 9000)));
        Map<String, Object> fast = jdbc.queryForMap("SELECT time_ms, correct FROM run_answers WHERE question_id = ?",
                Long.parseLong(ids.get(0)));
        assertThat((Integer) fast.get("time_ms")).isLessThan(300);
        assertThat(fast.get("correct")).isEqualTo(false);

        // an honest client time inside the server's window (and its tolerance) is kept
        answeredSecondsAgo(runId, 6);
        answer(s, runId, List.of(ans(ids.get(1), "A", 5000)));
        assertThat(time(ids.get(1))).isEqualTo(5000);

        // claiming 300 ms after 20 s on the server can't take more than the 2.5 s tolerance off
        answeredSecondsAgo(runId, 20);
        answer(s, runId, List.of(ans(ids.get(2), "A", 300)));
        assertThat(time(ids.get(2))).isBetween(17_500, 19_600);

        // a client time longer than the server's is cut to the server's (and never beyond the question's 30 s)
        answeredSecondsAgo(runId, 45);
        answer(s, runId, List.of(ans(ids.get(3), "A", 60_000)));
        assertThat(time(ids.get(3))).isEqualTo(30_000);
    }

    private int time(String questionId) {
        return jdbc.queryForObject("SELECT time_ms FROM run_answers WHERE question_id = ?", Integer.class,
                Long.parseLong(questionId));
    }

    @Test
    void aRetriedBatchKeepsItsPerQuestionTimes() throws Exception {
        JsonNode session = openWithQuiz(createQuiz(quizBody(false, null, 2, 0, "ready")).get("id").asString());
        String runId = session.get("runId").asString();
        String s = checkedIn(session, prefix + "42", "Kojo Badu");
        List<String> ids = lapIds(s, runId, 1);
        servedSecondsAgo(runId, s, 1, 12);
        answer(s, runId, List.of(ans(ids.get(0), "A", 5000), ans(ids.get(1), "A", 6500)));
        assertThat(time(ids.get(0))).isEqualTo(5000);
        assertThat(time(ids.get(1))).isEqualTo(6500);
    }

    private boolean credited(String questionId) {
        return jdbc.queryForObject("SELECT correct FROM run_answers WHERE question_id = ?", Boolean.class,
                Long.parseLong(questionId));
    }

    // ── B56: the lecturer starts the quiz ──

    @Test
    void checkedInStudentsWaitUntilTheLecturerStartsTheQuizForEveryoneAtOnce() throws Exception {
        JsonNode session = openWithoutStarting(createQuiz(quizBody(false, null, 2, 1, "ready")).get("id").asString());
        String runId = session.get("runId").asString();
        String s = checkedIn(session, prefix + "81", "Ama Waiting");
        JsonNode state = json(call(get("/quiz-runs/" + runId + "/state"), s).andExpect(status().isOk()));
        assertThat(state.get("unlockedLap").asInt()).isZero();
        call(get("/quiz-runs/" + runId + "/laps/1"), s).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("lap_locked"));
        // a student or another lecturer can't start it
        send(post("/quiz-runs/" + runId + "/start"), s, Map.of()).andExpect(status().isForbidden());
        send(post("/quiz-runs/" + runId + "/start"), otherLecturer, Map.of()).andExpect(status().isNotFound());
        send(post("/quiz-runs/" + runId + "/start"), lecturer, Map.of()).andExpect(status().isOk())
                .andExpect(jsonPath("$.unlockedLap").value(1));
        send(post("/quiz-runs/" + runId + "/start"), lecturer, Map.of()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("already_started"));
        assertThat(lapIds(s, runId, 1)).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'quiz_run.start' AND target = ?",
                Integer.class, "quiz_run:" + runId)).isEqualTo(1);
    }

    @Test
    void theLapModeIsAQuizSettingAutoUnlessTheLecturerPicksLecturer() throws Exception {
        Map<String, Object> body = quizBody(false, null, 1, 1, "ready");
        assertThat(createQuiz(body).get("lapMode").asString()).isEqualTo("auto");
        body.put("title", "Lecturer laps " + prefix);
        body.put("lapMode", "lecturer");
        JsonNode quiz = createQuiz(body);
        assertThat(quiz.get("lapMode").asString()).isEqualTo("lecturer");
        body.put("lapMode", "sometimes");
        send(post("/quizzes"), lecturer, body).andExpect(status().isBadRequest());
    }

    // ── B59: live counts per question; B60: the AI coach ──

    @Test
    void theLecturersLiveViewCountsEachQuestionAsTheClassAnswers() throws Exception {
        JsonNode session = openWithoutStarting(createQuiz(quizBody(false, null, 2, 0, "ready")).get("id").asString());
        String runId = session.get("runId").asString();
        String ama = checkedIn(session, prefix + "91", "Ama Mensah");
        String kofi = checkedIn(session, prefix + "92", "Kofi Asante");
        assertThat(control.live(Long.parseLong(runId)).questions()).isEmpty();   // not started yet
        send(post("/quiz-runs/" + runId + "/start"), lecturer, Map.of()).andExpect(status().isOk());
        List<String> amaIds = lapIds(ama, runId, 1);
        List<String> kofiIds = lapIds(kofi, runId, 1);
        servedSecondsAgo(runId, ama, 1, 10);
        servedSecondsAgo(runId, kofi, 1, 10);
        answer(ama, runId, List.of(ans(amaIds.get(0), "A", 4000)));
        answer(kofi, runId, List.of(ans(kofiIds.get(0), "C", 6000)));

        var questions = control.live(Long.parseLong(runId)).questions();
        assertThat(questions).hasSize(2);
        var first = questions.get(0);
        assertThat(first.position()).isEqualTo(1);
        assertThat(first.correctOption()).isEqualTo("A");
        assertThat(first.served()).isEqualTo(2);
        assertThat(first.answered()).isEqualTo(2);
        assertThat(first.correct()).isEqualTo(1);
        assertThat(first.optionCounts().A()).isEqualTo(1);
        assertThat(first.optionCounts().C()).isEqualTo(1);
        // the server's own clock: 10 s after serving, a claim may take at most 2.5 s off
        assertThat(first.avgTimeMs()).isBetween(7_000, 10_000);
        assertThat(first.closed()).isTrue();
        assertThat(questions.get(1).answered()).isZero();
        assertThat(questions.get(1).closed()).isFalse();
        // counts only: no names anywhere in the live questions
        assertThat(mapper.writeValueAsString(questions)).doesNotContain("Ama", "Kofi");
    }

    @Test
    void theCoachWritesOneNotePerClosedQuestionAndASummaryAtTheEndFromCountsOnly() throws Exception {
        Map<String, Object> body = quizBody(false, null, 2, 0, "ready");
        body.put("aiCoach", "both");
        JsonNode quiz = createQuiz(body);
        assertThat(quiz.get("aiCoach").asString()).isEqualTo("both");
        JsonNode session = openWithQuiz(quiz.get("id").asString());
        String runId = session.get("runId").asString();
        String ama = checkedIn(session, prefix + "93", "Ama Mensah");
        List<String> ids = lapIds(ama, runId, 1);
        servedSecondsAgo(runId, ama, 1, 10);
        answer(ama, runId, List.of(ans(ids.get(0), "B", 4000)));

        List<String> prompts = new ArrayList<>();
        com.quiz.ai.QuestionGenerator stub = new com.quiz.ai.QuestionGenerator() {
            public String provider() { return "claude"; }
            public String model() { return "stub"; }
            public boolean configured() { return true; }
            public String generate(Prompt prompt) {
                prompts.add(prompt.user());
                return "**Most chose B.** Try a market stall example.";
            }
        };
        com.quiz.ai.CoachService coach = new com.quiz.ai.CoachService(coachRepository, courseAccess, stub,
                java.time.Clock.systemUTC(), 300);
        assertThat(coach.run(java.time.Instant.now())).isEqualTo(1);   // question 1 closed (everyone answered)
        assertThat(coach.run(java.time.Instant.now())).isZero();      // question 2 is still open; no summary yet
        var notes = control.live(Long.parseLong(runId)).coach();
        assertThat(notes).hasSize(1);
        assertThat(notes.getFirst().questionId()).isEqualTo(ids.get(0));
        assertThat(notes.getFirst().text()).isEqualTo("Most chose B. Try a market stall example.");
        assertThat(prompts.getFirst()).contains("Right answer: A", "B 1").doesNotContain("Ama", prefix + "93");

        send(post("/quiz-runs/" + runId + "/end"), lecturer, Map.of()).andExpect(status().isOk());
        coach.run(java.time.Instant.now());   // question 2's lap is over now, but nobody answered it: no note
        coach.run(java.time.Instant.now());   // the summary
        notes = control.live(Long.parseLong(runId)).coach();
        assertThat(notes).hasSize(2);
        assertThat(notes.getFirst().questionId()).isNull();
        // the coach's own allowance: at the limit nothing more is written
        com.quiz.ai.CoachService capped = new com.quiz.ai.CoachService(coachRepository, courseAccess, stub,
                java.time.Clock.systemUTC(), 0);
        jdbc.update("DELETE FROM run_coach_notes WHERE run_id = ?", Long.parseLong(runId));
        assertThat(capped.run(java.time.Instant.now())).isZero();
    }

    @Test
    void aFailingProviderIsCalledAtMostThreeTimesPerQuestionWithGrowingWaitsAndEveryCallCounts() throws Exception {
        Map<String, Object> body = quizBody(false, null, 1, 0, "ready");
        body.put("aiCoach", "questions");
        JsonNode session = openWithQuiz(createQuiz(body).get("id").asString());
        String runId = session.get("runId").asString();
        String ama = checkedIn(session, prefix + "94", "Ama Mensah");
        List<String> ids = lapIds(ama, runId, 1);
        servedSecondsAgo(runId, ama, 1, 10);
        answer(ama, runId, List.of(ans(ids.get(0), "B", 4000)));
        int[] calls = {0};
        com.quiz.ai.QuestionGenerator failing = new com.quiz.ai.QuestionGenerator() {
            public String provider() { return "claude"; }
            public String model() { return "stub"; }
            public boolean configured() { return true; }
            public String generate(Prompt prompt) {
                calls[0]++;
                throw new Unavailable("down", null);
            }
        };
        var coach = new com.quiz.ai.CoachService(coachRepository, courseAccess, failing, java.time.Clock.systemUTC(), 300);
        java.time.Instant t0 = java.time.Instant.now();
        coach.run(t0);
        coach.run(t0.plusSeconds(10));    // inside the 30 s wait
        coach.run(t0.plusSeconds(31));    // second try
        coach.run(t0.plusSeconds(60));    // inside the 60 s wait
        coach.run(t0.plusSeconds(95));    // third try
        coach.run(t0.plusSeconds(1000));  // skipped for good
        assertThat(calls[0]).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT attempts FROM coach_attempts WHERE run_id = ?", Integer.class,
                Long.parseLong(runId))).isEqualTo(3);
    }

    // ── B51: late answers ──

    @Test
    void anAnswerInTimeOrInsideTheAllowanceGetsCreditAndALateOneIsStoredWithout() throws Exception {
        JsonNode session = openWithQuiz(createQuiz(quizBody(false, null, 1, 0, "ready")).get("id").asString());
        String runId = session.get("runId").asString();
        String inTime = checkedIn(session, prefix + "61", "Ama In-time");
        String allowance = checkedIn(session, prefix + "62", "Kofi Allowance");
        String justLate = checkedIn(session, prefix + "63", "Esi Just-late");
        String veryLate = checkedIn(session, prefix + "64", "Yaw Ten-minutes");
        String q1 = lapIds(inTime, runId, 1).getFirst();
        lapIds(allowance, runId, 1);
        lapIds(justLate, runId, 1);
        lapIds(veryLate, runId, 1);
        // one 30 s question: credit until 30 s + 10 s after the student was first served the lap
        servedSecondsAgo(runId, inTime, 1, 25);
        servedSecondsAgo(runId, allowance, 1, 38);
        servedSecondsAgo(runId, justLate, 1, 42);
        servedSecondsAgo(runId, veryLate, 1, 600);
        for (String s : List.of(inTime, allowance, justLate, veryLate)) {
            JsonNode ack = answer(s, runId, List.of(ans(q1, "A", null)));
            assertThat(ack.get("acknowledged").get(0).asString()).isEqualTo(q1);
        }
        assertThat(jdbc.queryForList("SELECT s.index_number, a.correct FROM run_answers a JOIN students s ON "
                + "s.id = a.student_id WHERE a.run_id = ? ORDER BY s.index_number", Long.parseLong(runId)))
                .extracting(r -> r.get("correct")).containsExactly(true, true, false, false);
    }

    @Test
    void aStudentWhoUsesTheFullTimeOnEveryQuestionLosesNothing() throws Exception {
        JsonNode session = openWithQuiz(createQuiz(quizBody(false, null, 3, 0, "ready")).get("id").asString());
        String runId = session.get("runId").asString();
        String s = checkedIn(session, prefix + "65", "Abena Full-time");
        List<String> ids = lapIds(s, runId, 1);
        // each answer sent as given, just before its own 30 s ran out, each arriving 5 s late on a slow network:
        // question 1 at 35 s, question 2 at 66 s, question 3 at 98 s after the lap was served
        servedSecondsAgo(runId, s, 1, 35);
        answer(s, runId, List.of(ans(ids.get(0), "A", 29_000)));
        answeredSecondsAgo(runId, 31);
        servedSecondsAgo(runId, s, 1, 66);
        answer(s, runId, List.of(ans(ids.get(1), "A", 29_000)));
        jdbc.update("UPDATE run_answers SET received_at = received_at - INTERVAL 32 SECOND WHERE run_id = ?",
                Long.parseLong(runId));
        servedSecondsAgo(runId, s, 1, 98);
        answer(s, runId, List.of(ans(ids.get(2), "A", 29_000)));
        assertThat(ids).allMatch(this::credited);
    }

    @Test
    void aBatchSentLateCreditsOnlyTheAnswersStillInsideTheirTime() throws Exception {
        JsonNode session = openWithQuiz(createQuiz(quizBody(false, null, 2, 0, "ready")).get("id").asString());
        String runId = session.get("runId").asString();
        String s = checkedIn(session, prefix + "66", "Kojo Batch");
        List<String> ids = lapIds(s, runId, 1);
        // 70 s after serving: question 1's limit was 40 s, question 2's is 30 + 30 + 20 = 80 s
        servedSecondsAgo(runId, s, 1, 70);
        JsonNode ack = answer(s, runId, List.of(ans(ids.get(0), "A", null), ans(ids.get(1), "A", null)));
        assertThat(ack.get("acknowledged").size()).isEqualTo(2);
        assertThat(credited(ids.get(0))).isFalse();
        assertThat(credited(ids.get(1))).isTrue();
    }

    @Test
    void aRetryOrAReloadNeverTurnsALateAnswerIntoCredit() throws Exception {
        JsonNode session = openWithQuiz(createQuiz(quizBody(false, null, 1, 0, "ready")).get("id").asString());
        String runId = session.get("runId").asString();
        String s = checkedIn(session, prefix + "67", "Efua Reload");
        String q1 = lapIds(s, runId, 1).getFirst();
        servedSecondsAgo(runId, s, 1, 50);
        // a reload fetches the lap again: its start doesn't move
        lapIds(s, runId, 1);
        answer(s, runId, List.of(ans(q1, "A", null)));
        assertThat(credited(q1)).isFalse();
        JsonNode retry = answer(s, runId, List.of(ans(q1, "A", 1_000)));
        assertThat(retry.get("acknowledged").get(0).asString()).isEqualTo(q1);
        assertThat(credited(q1)).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM run_answers WHERE run_id = ?", Integer.class,
                Long.parseLong(runId))).isEqualTo(1);
    }

    @Test
    void retriesAndRestartsNeverCountAnAnswerTwice() throws Exception {
        JsonNode session = openWithQuiz(createQuiz(quizBody(false, null, 2, 0, "ready")).get("id").asString());
        String runId = session.get("runId").asString();
        String s = checkedIn(session, prefix + "51", "Kwame Asante");
        List<String> ids = lapIds(s, runId, 1);
        servedSecondsAgo(runId, s, 1, 2);

        // B1 bug: after a restart nothing had loaded the ranking, and the first answer was counted twice
        ranking.changed(Long.parseLong(runId));
        JsonNode first = answer(s, runId, List.of(ans(ids.get(0), "A", 1500)));
        assertThat(first.get("ranking").get("own").get("correct").asInt()).isEqualTo(1);
        JsonNode retry = answer(s, runId, List.of(ans(ids.get(0), "A", 1500), ans(ids.get(0), "A", 1500)));
        assertThat(retry.get("acknowledged").size()).isEqualTo(1);
        assertThat(retry.get("ranking").get("own").get("correct").asInt()).isEqualTo(1);
        ranking.changed(Long.parseLong(runId));
        JsonNode afterRestart = json(call(get("/quiz-runs/" + runId + "/ranking"), s).andExpect(status().isOk()));
        assertThat(afterRestart.get("own").get("correct").asInt()).isEqualTo(1);
        assertThat(afterRestart.get("own").get("totalTimeMs").asLong()).isEqualTo(1500);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM run_answers WHERE run_id = ?", Integer.class,
                Long.parseLong(runId))).isEqualTo(1);
    }

    @Test
    void resentAnswerIsAcknowledgedNotRefused() throws Exception {
        JsonNode session = openWithQuiz(createQuiz(quizBody(false, null, 1, 0, "ready")).get("id").asString());
        String runId = session.get("runId").asString();
        String s = checkedIn(session, prefix + "52", "Kwame Asante");
        String questionId = lapIds(s, runId, 1).getFirst();
        servedSecondsAgo(runId, s, 1, 2);

        JsonNode first = answer(s, runId, List.of(ans(questionId, "A", 1500)));
        JsonNode resent = answer(s, runId, List.of(ans(questionId, "D", 1500)));

        assertThat(first.get("acknowledged").toString()).contains(questionId);
        assertThat(resent.get("acknowledged").toString()).contains(questionId);
        assertThat(resent.get("results")).isEqualTo(first.get("results"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM run_answers WHERE run_id = ? AND question_id = ?",
                Integer.class, Long.parseLong(runId), Long.parseLong(questionId))).isEqualTo(1);
    }

    @Test
    void rankingShowsClassmatesShortAndLecturersFull() throws Exception {
        JsonNode session = openWithQuiz(createQuiz(quizBody(false, null, 1, 0, "ready")).get("id").asString());
        String runId = session.get("runId").asString();
        String a = checkedIn(session, prefix + "61", "Abena Serwaa Owusu");
        String b = checkedIn(session, prefix + "62", "Kwesi Appiah");
        String q = lapIds(a, runId, 1).getFirst();
        lapIds(b, runId, 1);
        servedSecondsAgo(runId, a, 1, 2);
        servedSecondsAgo(runId, b, 1, 2);
        answer(a, runId, List.of(ans(q, "A", 1000)));
        JsonNode r = answer(b, runId, List.of(ans(q, "D", 900)));
        assertThat(r.get("ranking").get("studentCount").asInt()).isEqualTo(2);
        assertThat(r.get("ranking").get("own").get("rank").asInt()).isEqualTo(2);
        assertThat(r.get("ranking").get("topTen").get(0).get("displayName").asString()).isEqualTo("Abena O.");
        assertThat(r.get("ranking").get("topTen").get(1).get("displayName").asString()).isEqualTo("Kwesi Appiah");
        assertThat(r.get("ranking").get("topTen").get(1).get("own").asBoolean()).isTrue();
        assertThat(r.get("ranking").get("status").asString()).isEqualTo("provisional");

        String ticket = json(send(post("/stream-tickets"), lecturer, Map.of("stream", "lecture",
                "id", session.get("id").asString())).andExpect(status().isCreated())).get("ticket").asString();
        JsonNode live = firstData("/lecture-sessions/" + session.get("id").asString() + "/live?ticket=" + ticket);
        assertThat(live.get("quiz").get("title").asString()).isEqualTo("Pricing cases " + prefix);
        assertThat(live.get("quiz").get("playing").asInt()).isEqualTo(2);
        assertThat(live.get("quiz").get("finishedCurrentLap").asInt()).isEqualTo(2);
        assertThat(live.get("quiz").get("topTen").get(0).get("displayName").asString()).isEqualTo("Abena Serwaa Owusu");

        // a register row removed after the check-in: classmates never see the index number
        jdbc.update("DELETE FROM register_rows WHERE course_id = ? AND index_number = ?", courseId, prefix + "61");
        ranking.changed(Long.parseLong(runId));
        JsonNode after = json(call(get("/quiz-runs/" + runId + "/ranking"), b).andExpect(status().isOk()));
        assertThat(after.get("topTen").get(0).get("displayName").asString()).isEqualTo("Student");
        JsonNode own = json(call(get("/quiz-runs/" + runId + "/ranking"), a).andExpect(status().isOk()));
        assertThat(own.get("topTen").get(0).get("displayName").asString()).isEqualTo(prefix + "61");
    }

    @Test
    void endingReleasingAndReviewing() throws Exception {
        JsonNode session = openWithQuiz(createQuiz(quizBody(false, null, 2, 0, "ready")).get("id").asString());
        String runId = session.get("runId").asString();
        String s = checkedIn(session, prefix + "71", "Adwoa Boakye");
        List<String> ids = lapIds(s, runId, 1);
        servedSecondsAgo(runId, s, 1, 10);
        answer(s, runId, List.of(ans(ids.get(0), "B", 1000)));

        call(post("/quiz-runs/" + runId + "/release-answers"), lecturer).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("run_not_ended"));
        call(get("/quiz-runs/" + runId + "/review"), s).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("answers_not_released"));
        call(post("/quiz-runs/" + runId + "/end"), lecturer).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ended")).andExpect(jsonPath("$.endedAt").isString());
        call(post("/quiz-runs/" + runId + "/end"), lecturer).andExpect(status().isOk());
        send(post("/quiz-runs/" + runId + "/unlock"), lecturer, Map.of("lap", 2)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("run_ended"));
        // within the 15 s grace an answer still counts
        answeredSecondsAgo(runId, 2);
        answer(s, runId, List.of(ans(ids.get(1), "A", 1000)));
        jdbc.update("UPDATE quiz_runs SET ended_at = NOW(3) - INTERVAL 20 SECOND WHERE id = ?", Long.parseLong(runId));
        send(post("/quiz-runs/" + runId + "/answers"), s, Map.of("answers", List.of(ans(ids.get(0), "A", 1000))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("run_ended"));
        assertThat(json(call(get("/quiz-runs/" + runId + "/ranking"), s)).get("status").asString()).isEqualTo("final");

        call(post("/quiz-runs/" + runId + "/release-answers"), lecturer).andExpect(status().isOk())
                .andExpect(jsonPath("$.answersReleased").value(true));
        JsonNode review = json(call(get("/quiz-runs/" + runId + "/review"), s).andExpect(status().isOk()));
        assertThat(review.size()).isEqualTo(2);
        assertThat(review.get(0).get("answer").asString()).isEqualTo("B");
        assertThat(review.get(0).get("correctAnswer").asString()).isEqualTo("A");
        assertThat(review.get(0).get("correct").asBoolean()).isFalse();
        assertThat(review.get(0).get("explanation").asString()).isEqualTo("Because of demand.");
        assertThat(review.get(1).get("correct").asBoolean()).isTrue();
    }

    // ── a student's own history (B17) ──

    @Test
    void studentsSeeTheirOwnCoursesAndQuizzesWithTheirScore() throws Exception {
        JsonNode session = openWithQuiz(createQuiz(quizBody(false, null, 2, 0, "ready")).get("id").asString());
        String runId = session.get("runId").asString();
        String s = checkedIn(session, prefix + "81", "Esi Owusu");
        String other = token(student(prefix + "82", "Yaw Mensah"));   // on the register, didn't play
        List<String> ids = lapIds(s, runId, 1);
        servedSecondsAgo(runId, s, 1, 10);
        answer(s, runId, List.of(ans(ids.get(0), "A", 1000), ans(ids.get(1), "C", 1000)));

        JsonNode quizzes = json(call(get("/students/me/quizzes"), s).andExpect(status().isOk()));
        assertThat(quizzes.size()).isEqualTo(1);
        JsonNode q = quizzes.get(0);
        assertThat(q.get("runId").asString()).isEqualTo(runId);
        assertThat(q.get("quizTitle").asString()).isEqualTo("Pricing cases " + prefix);
        assertThat(q.get("courseCode").asString()).isEqualTo("MK" + prefix);
        assertThat(q.get("correct").asInt()).isEqualTo(1);
        assertThat(q.get("total").asInt()).isEqualTo(2);
        assertThat(q.get("ended").asBoolean()).isFalse();
        assertThat(q.get("answersReleased").asBoolean()).isFalse();
        assertThat(q.get("playedAt").asString()).endsWith("Z");

        call(post("/quiz-runs/" + runId + "/end"), lecturer).andExpect(status().isOk());
        jdbc.update("UPDATE quiz_runs SET ended_at = NOW(3) - INTERVAL 20 SECOND WHERE id = ?", Long.parseLong(runId));
        call(post("/quiz-runs/" + runId + "/release-answers"), lecturer).andExpect(status().isOk());
        JsonNode after = json(call(get("/students/me/quizzes"), s)).get(0);
        assertThat(after.get("ended").asBoolean()).isTrue();
        assertThat(after.get("answersReleased").asBoolean()).isTrue();

        // only their own: the classmate who didn't play has no quizzes
        assertThat(json(call(get("/students/me/quizzes"), other).andExpect(status().isOk())).size()).isZero();

        JsonNode courses = json(call(get("/students/me/courses"), s).andExpect(status().isOk()));
        JsonNode course = null;
        for (JsonNode c : courses) {
            if (c.get("code").asString().equals("MK" + prefix)) course = c;
        }
        assertThat(course).isNotNull();
        assertThat(course.get("title").asString()).isEqualTo("Marketing");
        assertThat(course.get("lectures").asInt()).isEqualTo(1);
        assertThat(course.get("attended").asInt()).isEqualTo(1);
        assertThat(course.get("lecturers").size()).isGreaterThanOrEqualTo(1);
        JsonNode otherCourse = json(call(get("/students/me/courses"), other)).get(0);
        assertThat(otherCourse.get("attended").asInt()).isZero();
    }

    @Test
    void historyIsForStudentsSignedInWithAPasskey() throws Exception {
        long id = student(prefix + "83", "Ama Serwaa");
        String noPasskey = "Bearer " + jwt.issue(String.valueOf(id), "STUDENT", "STUDENT", false).value();
        call(get("/students/me/courses"), noPasskey).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("passkey_required"));
        call(get("/students/me/quizzes"), noPasskey).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("passkey_required"));
        call(get("/students/me/quizzes"), lecturer).andExpect(status().isForbidden());
        call(get("/students/me/courses"), admin).andExpect(status().isForbidden());
        mvc.perform(get("/students/me/courses")).andExpect(status().isUnauthorized());
    }

    // ── events ──

    @Test
    void studentsGetTheirEventsOverSse() throws Exception {
        JsonNode session = openWithQuiz(createQuiz(quizBody(false, null, 1, 1, "ready")).get("id").asString());
        String runId = session.get("runId").asString();
        String s = checkedIn(session, prefix + "81", "Yaa Asantewaa");
        String outsider = token(student(prefix + "82", "Not Checked In"));
        send(post("/stream-tickets"), outsider, Map.of("stream", "play", "id", runId)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("not_checked_in"));
        send(post("/stream-tickets"), s, Map.of("stream", "play", "id", "999999")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("run_not_found"));
        String ticket = json(send(post("/stream-tickets"), s, Map.of("stream", "play", "id", runId))
                .andExpect(status().isCreated())).get("ticket").asString();

        HttpResponse<java.io.InputStream> stream = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/quiz-runs/" + runId + "/events?ticket=" + ticket))
                .GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        assertThat(stream.statusCode()).isEqualTo(200);
        CompletableFuture<List<String>> read = CompletableFuture.supplyAsync(() -> {
            List<String> types = new ArrayList<>();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream.body(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith("data:")) {
                        JsonNode event = mapper.readTree(line.substring(5));
                        types.add(event.get("type").asString() + ":" + event.get("state").get("unlockedLap").asInt());
                    }
                }
            } catch (Exception e) {
                types.add("error");
            }
            return types;
        });
        Thread.sleep(300);
        send(post("/quiz-runs/" + runId + "/unlock"), lecturer, Map.of("lap", 2)).andExpect(status().isOk());
        call(post("/quiz-runs/" + runId + "/end"), lecturer).andExpect(status().isOk());
        call(post("/quiz-runs/" + runId + "/release-answers"), lecturer).andExpect(status().isOk());
        assertThat(read.get(10, TimeUnit.SECONDS))
                .containsExactly("snapshot:1", "lap_unlocked:2", "run_ended:2", "answers_released:2");

        // reused ticket, and a lecturer's lecture ticket on the play stream
        HttpResponse<String> reused = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(
                "http://localhost:" + port + "/api/quiz-runs/" + runId + "/events?ticket=" + ticket)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(reused.statusCode()).isEqualTo(401);
        String lectureTicket = json(send(post("/stream-tickets"), lecturer, Map.of("stream", "lecture",
                "id", session.get("id").asString()))).get("ticket").asString();
        HttpResponse<String> wrongKind = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(
                "http://localhost:" + port + "/api/quiz-runs/" + runId + "/events?ticket=" + lectureTicket)).GET()
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(wrongKind.statusCode()).isEqualTo(401);
    }

    /**
     * B12: Railway closes HTTP responses after 15 minutes, so the client reconnects with a NEW ticket. Each new
     * connection starts with a snapshot that carries whatever happened while the stream was down.
     */
    @Test
    void aReconnectWithANewTicketStartsWithTheMissedState() throws Exception {
        JsonNode session = openWithQuiz(createQuiz(quizBody(false, null, 1, 1, "ready")).get("id").asString());
        String runId = session.get("runId").asString();
        String s = checkedIn(session, prefix + "83", "Kofi Boateng");
        String events = "/quiz-runs/" + runId + "/events?ticket=";

        // firstData reads one event and closes the connection: the stream is down from here
        JsonNode first = firstData(events + playTicket(s, runId));
        assertThat(first.get("type").asString()).isEqualTo("snapshot");
        assertThat(first.get("state").get("unlockedLap").asInt()).isEqualTo(1);

        send(post("/quiz-runs/" + runId + "/unlock"), lecturer, Map.of("lap", 2)).andExpect(status().isOk());
        JsonNode afterUnlock = firstData(events + playTicket(s, runId));
        assertThat(afterUnlock.get("type").asString()).isEqualTo("snapshot");
        assertThat(afterUnlock.get("state").get("unlockedLap").asInt()).isEqualTo(2);

        call(post("/quiz-runs/" + runId + "/end"), lecturer).andExpect(status().isOk());
        JsonNode afterEnd = firstData(events + playTicket(s, runId));
        assertThat(afterEnd.get("type").asString()).isEqualTo("snapshot");
        assertThat(afterEnd.get("state").get("status").asString()).isEqualTo("ended");
    }

    private String playTicket(String bearer, String runId) throws Exception {
        return json(send(post("/stream-tickets"), bearer, Map.of("stream", "play", "id", runId))
                .andExpect(status().isCreated())).get("ticket").asString();
    }

    /** The first data line of an SSE stream. */
    private JsonNode firstData(String path) throws Exception {
        HttpResponse<java.io.InputStream> res = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api" + path)).GET().build(),
                HttpResponse.BodyHandlers.ofInputStream());
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(res.body(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("data:")) {
                    return mapper.readTree(line.substring(5));
                }
            }
        }
        throw new AssertionError("no data");
    }

    // ── B22: instant right/wrong ──

    /** The quiz as an update body that keeps its questions (their IDs), with the setting changed. */
    private Map<String, Object> withInstantFeedback(JsonNode quiz, Boolean on) {
        List<Map<String, Object>> questions = new ArrayList<>();
        quiz.get("questions").forEach(q -> {
            Map<String, Object> kept = question(q.get("lap").asInt(), q.get("text").asString(),
                    q.get("correct").asString());
            kept.put("id", q.get("id").asString());
            questions.add(kept);
        });
        Map<String, Object> body = quizBody(false, null, 0, 0, quiz.get("status").asString());
        body.put("questions", questions);
        body.put("version", quiz.get("version").asInt());
        if (on != null) {
            body.put("instantFeedback", on);
        }
        return body;
    }

    private static List<String> fieldNames(JsonNode node) {
        return new ArrayList<>(node.propertyNames());
    }

    @Test
    void instantFeedbackIsAQuizSettingOffUnlessTheLecturerTurnsItOn() throws Exception {
        // left out: off (as for every quiz made before B22)
        JsonNode quiz = createQuiz(quizBody(false, null, 2, 0, "ready"));
        String id = quiz.get("id").asString();
        assertThat(quiz.get("instantFeedback").asBoolean()).isFalse();

        Map<String, Object> onAtCreate = quizBody(false, null, 1, 0, "draft");
        onAtCreate.put("instantFeedback", true);
        assertThat(createQuiz(onAtCreate).get("instantFeedback").asBoolean()).isTrue();

        // update: the same version rule as the other settings
        Map<String, Object> on = withInstantFeedback(quiz, true);
        JsonNode updated = json(send(put("/quizzes/" + id), lecturer, on).andExpect(status().isOk()));
        assertThat(updated.get("instantFeedback").asBoolean()).isTrue();
        assertThat(updated.get("version").asInt()).isEqualTo(quiz.get("version").asInt() + 1);
        send(put("/quizzes/" + id), lecturer, on).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("quiz_edit_conflict"));
        assertThat(json(call(get("/quizzes/" + id), lecturer)).get("instantFeedback").asBoolean()).isTrue();
        JsonNode list = json(mvc.perform(get("/quizzes").param("courseId", String.valueOf(courseId))
                .header("Authorization", lecturer)).andExpect(status().isOk()));
        assertThat(list.findValuesAsString("instantFeedback")).containsExactlyInAnyOrder("true", "true");
        send(put("/quizzes/" + id), lecturer, Map.of("instantFeedback", "yes")).andExpect(status().isBadRequest());

        // who may: the course's lecturers and admins; not another lecturer, not a student
        call(get("/quizzes/" + id), admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.instantFeedback").value(true));
        Map<String, Object> off = withInstantFeedback(updated, false);
        send(put("/quizzes/" + id), otherLecturer, off).andExpect(status().isNotFound());
        send(put("/quizzes/" + id), token(student(prefix + "90", "Ama Owusu")), off)
                .andExpect(status().isForbidden());
        assertThat(json(send(put("/quizzes/" + id), admin, off).andExpect(status().isOk()))
                .get("instantFeedback").asBoolean()).isFalse();
        // leaving it out of an update turns it off too (the body replaces the settings)
        JsonNode again = json(send(put("/quizzes/" + id), lecturer, withInstantFeedback(json(call(get("/quizzes/" + id),
                lecturer)), true)).andExpect(status().isOk()));
        assertThat(json(send(put("/quizzes/" + id), lecturer, withInstantFeedback(again, null))
                .andExpect(status().isOk())).get("instantFeedback").asBoolean()).isFalse();
    }

    @Test
    void withInstantFeedbackTheAckSaysRightOrWrongAndTheRightLetterOfAnsweredQuestionsOnly() throws Exception {
        Map<String, Object> body = quizBody(false, null, 4, 0, "ready");
        body.put("instantFeedback", true);
        JsonNode session = openWithQuiz(createQuiz(body).get("id").asString());
        String runId = session.get("runId").asString();
        String s = checkedIn(session, prefix + "81", "Kwame Asante");
        List<String> ids = lapIds(s, runId, 1);
        servedSecondsAgo(runId, s, 1, 5);

        List<JsonNode> acks = new ArrayList<>();
        // right ("A" is correct for every lap 1 question)
        JsonNode right = answer(s, runId, List.of(ans(ids.get(0), "A", 1500)));
        acks.add(right);
        assertThat(right.get("results").size()).isEqualTo(1);
        assertThat(right.get("results").get(0).get("questionId").asString()).isEqualTo(ids.get(0));
        assertThat(right.get("results").get(0).get("correct").asBoolean()).isTrue();
        assertThat(right.get("results").get(0).get("correctOption").asString()).isEqualTo("A");

        // B58: wrong, and a timeout sent long before its 30 s could run out: both get a result, but only the
        // answered one shows the right letter (an instant timeout can't collect the key)
        answeredSecondsAgo(runId, 5);
        JsonNode mixed = answer(s, runId, List.of(ans(ids.get(1), "C", 1500), ans(ids.get(2), null, null)));
        acks.add(mixed);
        assertThat(mixed.get("acknowledged").size()).isEqualTo(2);
        assertThat(mixed.get("results").size()).isEqualTo(2);
        assertThat(mixed.get("results").get(0).get("correct").asBoolean()).isFalse();
        assertThat(mixed.get("results").get(0).get("correctOption").asString()).isEqualTo("A");
        assertThat(mixed.get("results").get(1).get("questionId").asString()).isEqualTo(ids.get(2));
        assertThat(mixed.get("results").get(1).get("correct").asBoolean()).isFalse();
        assertThat(mixed.get("results").get(1).has("correctOption")).isFalse();

        // a real timeout, its 30 s run out on the server: the right letter shows
        answeredSecondsAgo(runId, 31);
        JsonNode real = answer(s, runId, List.of(ans(ids.get(3), null, null)));
        acks.add(real);
        assertThat(real.get("results").get(0).get("correct").asBoolean()).isFalse();
        assertThat(real.get("results").get(0).get("correctOption").asString()).isEqualTo("A");

        // repeats get the stored mark, whatever they send now
        JsonNode repeat = answer(s, runId, List.of(ans(ids.get(0), "D", 1500), ans(ids.get(1), "A", 1500),
                ans(ids.get(2), "A", 1500)));
        acks.add(repeat);
        assertThat(repeat.get("acknowledged").size()).isEqualTo(3);
        assertThat(repeat.get("results").size()).isEqualTo(3);
        assertThat(repeat.get("results").get(0).get("correct").asBoolean()).isTrue();
        assertThat(repeat.get("results").get(1).get("correct").asBoolean()).isFalse();
        assertThat(repeat.get("results").get(2).get("correct").asBoolean()).isFalse();
        // the early timeout stays early: a repeat still doesn't show its letter
        assertThat(repeat.get("results").get(2).has("correctOption")).isFalse();
        assertThat(repeat.get("ranking").get("own").get("correct").asInt()).isEqualTo(1);

        // no ack carries the options or the explanation
        for (JsonNode ack : acks) {
            assertThat(fieldNames(ack)).containsExactlyInAnyOrder("acknowledged", "results", "ranking");
            ack.get("results").forEach(r -> assertThat(fieldNames(r)).containsAnyOf("questionId"));
            assertThat(ack.toString()).doesNotContain("correctAnswer", "explanation", "Because of demand",
                    "Raise prices", "options");
        }
    }

    @Test
    void anInstantBatchOfTimeoutsGetsNoRightLetters() throws Exception {
        Map<String, Object> body = quizBody(false, null, 3, 0, "ready");
        body.put("instantFeedback", true);
        JsonNode session = openWithQuiz(createQuiz(body).get("id").asString());
        String runId = session.get("runId").asString();
        String s = checkedIn(session, prefix + "84", "Yaw Harvest");
        List<String> ids = lapIds(s, runId, 1);
        JsonNode ack = answer(s, runId, List.of(ans(ids.get(0), null, null), ans(ids.get(1), null, null),
                ans(ids.get(2), null, null)));
        assertThat(ack.get("results").size()).isEqualTo(3);
        ack.get("results").forEach(r -> assertThat(r.has("correctOption")).isFalse());
    }

    @Test
    void aRightLetterUnder300MsIsStoredWithoutCreditSoItsResultIsNotCorrect() throws Exception {
        Map<String, Object> body = quizBody(false, null, 1, 0, "ready");
        body.put("instantFeedback", true);
        JsonNode session = openWithQuiz(createQuiz(body).get("id").asString());
        String runId = session.get("runId").asString();
        String s = checkedIn(session, prefix + "82", "Kwame Asante");
        List<String> ids = lapIds(s, runId, 1);
        // answered the instant the lap was served: the server's own time is under 300 ms
        JsonNode ack = answer(s, runId, List.of(ans(ids.get(0), "A", null)));
        assertThat(ack.get("results").get(0).get("correct").asBoolean()).isFalse();
        assertThat(ack.get("ranking").get("own").get("correct").asInt()).isZero();
    }

    @Test
    void withoutInstantFeedbackTheAckHasNoResultsAndTheSettingIsReadOnEachRequest() throws Exception {
        JsonNode quiz = createQuiz(quizBody(false, null, 3, 0, "ready"));
        String quizId = quiz.get("id").asString();
        JsonNode session = openWithQuiz(quizId);
        String runId = session.get("runId").asString();
        String s = checkedIn(session, prefix + "83", "Kwame Asante");
        List<String> ids = lapIds(s, runId, 1);
        servedSecondsAgo(runId, s, 1, 5);

        JsonNode off = answer(s, runId, List.of(ans(ids.get(0), "A", 1500)));
        assertThat(off.has("results")).isFalse();
        assertThat(fieldNames(off)).containsExactlyInAnyOrder("acknowledged", "ranking");
        assertThat(answer(s, runId, List.of(ans(ids.get(0), "A", 1500))).has("results")).isFalse();

        // a quiz can't be edited while it is played; once the run has ended, answers still arrive for 15 s
        send(put("/quizzes/" + quizId), lecturer, withInstantFeedback(quiz, true)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("quiz_in_use"));
        call(post("/quiz-runs/" + runId + "/end"), lecturer).andExpect(status().isOk());
        JsonNode on = json(send(put("/quizzes/" + quizId), lecturer, withInstantFeedback(quiz, true))
                .andExpect(status().isOk()));
        answeredSecondsAgo(runId, 5);
        JsonNode later = answer(s, runId, List.of(ans(ids.get(1), "A", 1500)));
        assertThat(later.get("results").size()).isEqualTo(1);
        assertThat(later.get("results").get(0).get("correct").asBoolean()).isTrue();

        // and off again for the answers after that
        send(put("/quizzes/" + quizId), lecturer, withInstantFeedback(on, false)).andExpect(status().isOk());
        assertThat(answer(s, runId, List.of(ans(ids.get(2), "A", 1500))).has("results")).isFalse();
    }

    @Test
    void offlineModeIsGone() {
        List<String> columns = jdbc.queryForList("SELECT column_name FROM information_schema.columns "
                + "WHERE table_schema = DATABASE() AND table_name = 'sessions'", String.class);
        assertThat(columns).doesNotContain("unlock_code", "fallback_code");
    }
}
