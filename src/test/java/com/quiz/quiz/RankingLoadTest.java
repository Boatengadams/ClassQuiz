package com.quiz.quiz;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** B49: the ranking under a whole class answering at once, with the production pool size. */
@TestPropertySource(properties = "spring.datasource.hikari.maximum-pool-size=20")
class RankingLoadTest extends MariaDbTestBase {

    static final int QUESTIONS = 3;

    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;
    @Autowired RankingService ranking;
    @Autowired RunRepository runs;
    @Autowired TransactionTemplate tx;
    @LocalServerPort int port;

    final HttpClient http = HttpClient.newHttpClient();
    String prefix;
    long courseId;
    long sessionId;
    long runId;
    List<Long> questions;

    @BeforeEach
    void liveRun() {
        prefix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        long lecturer = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b49"), "pw-123456789");
        jdbc.update("INSERT INTO courses (code, title, term, created_by) VALUES (?, 'Marketing', '2026/27', ?)",
                prefix, lecturer);
        courseId = id("SELECT id FROM courses WHERE code = ?", prefix);
        jdbc.update("INSERT INTO venues (name, area) VALUES (?, ST_PolygonFromText("
                + "'POLYGON((-1.573 6.674, -1.572 6.674, -1.572 6.675, -1.573 6.674))', 4326))", "Hall " + prefix);
        jdbc.update("INSERT INTO quizzes (course_id, title, status) VALUES (?, ?, 'ready')", courseId, prefix);
        long quizId = id("SELECT id FROM quizzes WHERE title = ?", prefix);
        for (int i = 1; i <= QUESTIONS; i++) {
            jdbc.update("INSERT INTO questions (quiz_id, lap, position, text, options, correct_option, seconds, status) "
                    + "VALUES (?, 1, ?, 'Case', JSON_OBJECT('A','a','B','b','C','c','D','d'), 'A', 30, 'approved')",
                    quizId, i);
        }
        questions = jdbc.queryForList("SELECT id FROM questions WHERE quiz_id = ? ORDER BY position", Long.class, quizId);
        jdbc.update("INSERT INTO lecture_sessions (course_id, venue_id, quiz_id, code, opened_by, opens_at, closes_at) "
                + "VALUES (?, (SELECT id FROM venues WHERE name = ?), ?, ?, ?, NOW(3), NOW(3) + INTERVAL 10 MINUTE)",
                courseId, "Hall " + prefix, quizId, prefix.substring(0, 6), lecturer);
        sessionId = id("SELECT id FROM lecture_sessions WHERE course_id = ?", courseId);
        jdbc.update("INSERT INTO quiz_runs (quiz_id, lecture_session_id, laps, lap_released_at) VALUES (?, ?, 1, NOW(3))",
                quizId, sessionId);
        runId = id("SELECT id FROM quiz_runs WHERE lecture_session_id = ?", sessionId);
    }

    private long id(String sql, Object arg) {
        return jdbc.queryForObject(sql, Long.class, arg);
    }

    /** A linked student, checked in and served lap 1 a minute ago. */
    private long student(int n) {
        String index = prefix + n;
        jdbc.update("INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, ?, ?, ?)", courseId,
                "Student Number" + n, "R" + index, index);
        jdbc.update("INSERT INTO students (index_number, google_sub) VALUES (?, ?)", index, "sub-" + index);
        long student = id("SELECT id FROM students WHERE index_number = ?", index);
        jdbc.update("INSERT INTO attendance (lecture_session_id, student_id, status, source) "
                + "VALUES (?, ?, 'present', 'checkin')", sessionId, student);
        jdbc.update("INSERT INTO served_laps (run_id, student_id, lap, served_at) "
                + "VALUES (?, ?, 1, NOW(3) - INTERVAL 35 SECOND)", runId, student);   // past 30 s (times tie), inside B51's 40 s
        for (int i = 0; i < QUESTIONS; i++) {
            jdbc.update("INSERT INTO served_questions (run_id, student_id, lap, number, question_id) "
                    + "VALUES (?, ?, 1, ?, ?)", runId, student, i + 1, questions.get(i));
        }
        return student;
    }

    private HttpRequest.Builder call(long student, String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/quiz-runs/" + runId + path))
                .header("Authorization", "Bearer " + jwt.issue(String.valueOf(student), "STUDENT", "STUDENT", true).value());
    }

    private HttpRequest answer(long student, int question) {
        return call(student, "/answers").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(Map.of("answers", List.of(
                        Map.of("questionId", String.valueOf(questions.get(question)), "option", "A",
                                "elapsedMs", 5000)))))).build();
    }

    private JsonNode ack(long student, int question) throws Exception {
        HttpResponse<String> res = http.send(answer(student, question), HttpResponse.BodyHandlers.ofString());
        assertThat(res.statusCode()).isEqualTo(200);
        return mapper.readTree(res.body()).get("ranking");
    }

    @Test
    void aWholeClassAnsweringAtOnceGetsNoErrors() throws Exception {
        int students = 200;
        List<Long> all = new ArrayList<>();
        for (int i = 0; i < students; i++) {
            all.add(student(i));
        }
        Map<String, Integer> codes = new ConcurrentHashMap<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(students * 2)) {
            for (int q = 0; q < QUESTIONS; q++) {
                CountDownLatch gate = new CountDownLatch(1);
                List<Future<?>> sent = new ArrayList<>();
                for (long s : all) {
                    for (HttpRequest req : List.of(answer(s, q), call(s, "/ranking").GET().build())) {
                        sent.add(pool.submit(() -> {
                            gate.await();
                            int status = http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
                            return codes.merge(req.method() + " " + status, 1, Integer::sum);
                        }));
                    }
                }
                gate.countDown();
                for (Future<?> f : sent) {
                    f.get(120, TimeUnit.SECONDS);
                }
            }
        }
        assertThat(codes).isEqualTo(Map.of("POST 200", 600, "GET 200", 600));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM run_answers WHERE run_id = ?", Integer.class, runId))
                .isEqualTo(600);
    }

    @Test
    void answersDontRebuildTheSharedRankingButTheAckHasTheStudentsOwn() throws Exception {
        long a = student(1);
        long b = student(2);
        ack(a, 0);
        RankingService.Board shared = ranking.board(runs.find(runId).orElseThrow());

        JsonNode ofB = ack(b, 0);
        assertThat(ofB.get("studentCount").asInt()).isEqualTo(2);
        assertThat(ofB.get("own").get("rank").asInt()).isEqualTo(1);
        assertThat(ofB.get("own").get("tied").asBoolean()).isTrue();
        // under 300 ms after the last answer gets no credit, so that one moves into the past
        jdbc.update("UPDATE run_answers SET received_at = NOW(3) - INTERVAL 10 SECOND WHERE run_id = ? AND student_id = ?",
                runId, b);
        JsonNode again = ack(b, 1);
        assertThat(again.get("own").get("correct").asInt()).isEqualTo(2);
        assertThat(again.get("own").get("rank").asInt()).isEqualTo(1);
        assertThat(again.get("own").get("tied").asBoolean()).isFalse();
        assertThat(again.get("topTen").get(0).get("own").asBoolean()).isTrue();
        assertThat(again.get("topTen").get(1).get("rank").asInt()).isEqualTo(2);
        assertThat(again.get("topTen").size()).isEqualTo(2);

        assertThat(shared.entries()).extracting(RankingService.Entry::studentId).containsExactly(a);
        Thread.sleep(RankingService.REFRESH.toMillis() + 100);
        assertThat(ranking.board(runs.find(runId).orElseThrow()).entries())
                .extracting(RankingService.Entry::studentId).containsExactly(b, a);
    }

    @Test
    void severalCallsShareOneRanking() {
        student(1);
        RunRepository.Run run = runs.find(runId).orElseThrow();
        assertThat(ranking.board(run)).isSameAs(ranking.board(run));
    }

    @Test
    void uncommittedAnswersAreNeverShared() {
        long a = student(1);
        RunRepository.Run run = runs.find(runId).orElseThrow();
        tx.executeWithoutResult(status -> {
            jdbc.update("INSERT INTO run_answers (run_id, student_id, question_id, lap, chosen, time_ms, correct, "
                    + "received_at) VALUES (?, ?, ?, 1, 'A', 1000, TRUE, NOW(3))", runId, a, questions.getFirst());
            assertThat(ranking.board(run).entries()).hasSize(1);
            status.setRollbackOnly();
        });
        assertThat(ranking.board(run).entries()).isEmpty();
    }

    @Test
    void theFinalRankingIsBuiltAgainAfterTheGrace() {
        long a = student(1);
        jdbc.update("UPDATE quiz_runs SET ended_at = NOW(3) WHERE id = ?", runId);
        assertThat(ranking.board(runs.find(runId).orElseThrow()).entries()).isEmpty();
        jdbc.update("INSERT INTO run_answers (run_id, student_id, question_id, lap, chosen, time_ms, correct, "
                + "received_at) VALUES (?, ?, ?, 1, 'A', 1000, TRUE, NOW(3))", runId, a, questions.getFirst());
        jdbc.update("UPDATE quiz_runs SET ended_at = NOW(3) - INTERVAL 20 SECOND WHERE id = ?", runId);
        RunRepository.Run over = runs.find(runId).orElseThrow();
        assertThat(ranking.isFinal(over)).isTrue();
        assertThat(ranking.board(over).entries()).hasSize(1);
    }
}
