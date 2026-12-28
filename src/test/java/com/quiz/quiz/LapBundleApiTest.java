package com.quiz.quiz;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B57: locked lap bundles after a correct code, and the key that opens each lap once it is open. */
@ExtendWith(OutputCaptureExtension.class)
class LapBundleApiTest extends MariaDbTestBase {

    static final List<List<Double>> HALL = List.of(
            List.of(-1.5730, 6.6740), List.of(-1.5720, 6.6740), List.of(-1.5720, 6.6748),
            List.of(-1.5730, 6.6748), List.of(-1.5730, 6.6740));

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;

    String admin;
    String lecturer;
    long courseId;
    long venueId;
    String prefix;

    @BeforeEach
    void setUp() throws Exception {
        admin = TestAuth.adminBearer(jwt, jdbc);
        long lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b57"), "pw-123456789");
        lecturer = TestAuth.bearer(jwt, lecturerId, "LECTURER");
        prefix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        jdbc.update("INSERT INTO courses (code, title, term, created_by) VALUES (?, 'Marketing', '2026/27', ?)",
                "LB" + prefix, lecturerId);
        TestAuth.teach(jdbc, "LB" + prefix);
        courseId = jdbc.queryForObject("SELECT id FROM courses WHERE code = ?", Long.class, "LB" + prefix);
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

    /** 4 questions in lap 1 (randomised per student) and 2 in lap 2. */
    private String quiz() throws Exception {
        List<Map<String, Object>> questions = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            Map<String, Object> q = new HashMap<>();
            q.put("lap", i <= 4 ? 1 : 2);
            q.put("topic", "Pricing");
            q.put("text", "Case " + i + " " + prefix);
            q.put("options", List.of("Raise prices", "Cut costs", "Hold", "Exit"));
            q.put("correct", "C");
            q.put("explanation", "SECRET-EXPLANATION-" + i);
            q.put("seconds", 30);
            questions.add(q);
        }
        Map<String, Object> body = new HashMap<>(Map.of("courseId", String.valueOf(courseId),
                "title", "Bundles " + prefix, "status", "ready", "randomise", true, "defaultSeconds", 30,
                "laps", List.of(Map.of("lap", 1), Map.of("lap", 2)), "questions", questions));
        return json(send(post("/quizzes"), lecturer, body).andExpect(status().isCreated())).get("id").asString();
    }

    /** A lecture with the quiz, started (lap 1 open). */
    private JsonNode lecture(String quizId) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("courseId", String.valueOf(courseId),
                "venueId", String.valueOf(venueId)));
        if (quizId != null) {
            body.put("quizId", quizId);
        }
        JsonNode session = json(send(post("/lecture-sessions"), lecturer, body).andExpect(status().isCreated()));
        if (quizId != null) {
            send(post("/quiz-runs/" + session.get("runId").asString() + "/start"), lecturer, Map.of())
                    .andExpect(status().isOk());
        }
        return session;
    }

    private long student(String index) {
        jdbc.update("INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, ?, ?, ?)",
                courseId, "Student " + index, "R" + index, index);
        jdbc.update("INSERT IGNORE INTO students (index_number) VALUES (?)", index);
        jdbc.update("UPDATE students SET google_sub = ? WHERE index_number = ?", "sub-" + index, index);
        return jdbc.queryForObject("SELECT id FROM students WHERE index_number = ?", Long.class, index);
    }

    private String token(long studentId) {
        return "Bearer " + jwt.issue(String.valueOf(studentId), "STUDENT", "STUDENT", true).value();
    }

    private void checkIn(JsonNode session, String bearer, String index) throws Exception {
        send(post("/checkin"), bearer, Map.of("code", session.get("code").asString(), "indexNumber", index,
                "lat", 6.6744, "lng", -1.5725, "accuracy", 10)).andExpect(status().isCreated());
    }

    private JsonNode bundles(JsonNode session, String bearer) throws Exception {
        return json(call(get("/checkin/bundles").param("code", session.get("code").asString()), bearer)
                .andExpect(status().isOk()));
    }

    private JsonNode key(String runId, int lap, String bearer) throws Exception {
        return json(call(get("/quiz-runs/" + runId + "/laps/" + lap + "/key"), bearer).andExpect(status().isOk()));
    }

    private static JsonNode lapOf(JsonNode bundles, int lap) {
        for (JsonNode b : bundles.get("laps")) {
            if (b.get("lap").asInt() == lap) {
                return b;
            }
        }
        throw new AssertionError("no bundle for lap " + lap);
    }

    private static byte[] b64(String s) {
        return Base64.getUrlDecoder().decode(s);
    }

    /** What the phone does: AES-256-GCM with the key, the bundle's IV and its data (tag at the end). */
    private static String open(JsonNode bundle, String key) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(b64(key), "AES"),
                new GCMParameterSpec(128, b64(bundle.get("iv").asString())));
        return new String(cipher.doFinal(b64(bundle.get("data").asString())), StandardCharsets.UTF_8);
    }

    private long studentOf(String bearer) {
        return Long.parseLong(jwt.decoder().decode(bearer.substring(7)).getSubject());
    }

    private int servedLaps(String runId, String bearer) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM served_laps WHERE run_id = ? AND student_id = ?",
                Integer.class, Long.parseLong(runId), studentOf(bearer));
    }

    // ── bundles ──

    @Test
    void aCorrectCodeGivesOneLockedBundlePerLapAndStartsNoTime() throws Exception {
        JsonNode session = lecture(quiz());
        String runId = session.get("runId").asString();
        String ama = token(student("LB1" + prefix));   // on the register, not checked in yet
        JsonNode bundles = bundles(session, ama);
        assertThat(bundles.get("runId").asString()).isEqualTo(runId);
        assertThat(bundles.get("laps")).hasSize(2);
        for (JsonNode b : bundles.get("laps")) {
            assertThat(b64(b.get("iv").asString())).hasSize(12);
            assertThat(b64(b.get("data").asString()).length).isGreaterThan(16);
        }
        // nothing is served and no time starts until a key is asked for
        assertThat(servedLaps(runId, ama)).isZero();
        // the bundle says nothing in the clear
        assertThat(bundles.toString()).doesNotContain("Case 1").doesNotContain("Raise prices");
        // and can't be opened with some other key
        assertThatThrownBy(() -> open(lapOf(bundles, 1), LapKeys.b64(new byte[32])))
                .isInstanceOf(AEADBadTagException.class);
    }

    @Test
    void bundlesUseTheRoomLookupsCodeChecks() throws Exception {
        JsonNode session = lecture(quiz());
        String code = session.get("code").asString();
        String onRegister = token(student("LB2" + prefix));
        call(get("/checkin/bundles").param("code", "ZZZZZZ"), onRegister).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("unknown_code"));
        call(get("/checkin/bundles").param("code", "ABC"), onRegister).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"));
        // signed in without a passkey
        String noPasskey = "Bearer " + jwt.issue(String.valueOf(studentOf(onRegister)), "STUDENT", "STUDENT", false)
                .value();
        call(get("/checkin/bundles").param("code", code), noPasskey).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("passkey_required"));
        // a linked student who isn't on this course's register
        String index = "LBX" + prefix;
        jdbc.update("INSERT IGNORE INTO students (index_number, google_sub) VALUES (?, ?)", index, "sub-" + index);
        long stranger = jdbc.queryForObject("SELECT id FROM students WHERE index_number = ?", Long.class, index);
        call(get("/checkin/bundles").param("code", code), token(stranger)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("not_enrolled"));
        // staff can't ask
        call(get("/checkin/bundles").param("code", code), lecturer).andExpect(status().isForbidden());
        // a lecture without a quiz
        jdbc.update("UPDATE lecture_sessions SET closed_at = NOW(3) WHERE id = ?",
                Long.parseLong(session.get("id").asString()));
        JsonNode plain = lecture(null);
        call(get("/checkin/bundles").param("code", plain.get("code").asString()), onRegister)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("no_quiz"));
        // never an attempt
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM check_in_attempts WHERE student_id = ?", Integer.class,
                studentOf(onRegister))).isZero();
    }

    // ── keys ──

    @Test
    void aKeyOpensTheLapExactlyAsServedWithoutTheAnswers() throws Exception {
        JsonNode session = lecture(quiz());
        String runId = session.get("runId").asString();
        String index = "LB3" + prefix;
        String kofi = token(student(index));
        JsonNode bundles = bundles(session, kofi);
        checkIn(session, kofi, index);
        JsonNode key = key(runId, 1, kofi);
        assertThat(b64(key.get("key").asString())).hasSize(32);
        assertThat(key.get("answeredQuestionIds")).isEmpty();
        JsonNode opened = mapper.readTree(open(lapOf(bundles, 1), key.get("key").asString()));
        JsonNode served = json(call(get("/quiz-runs/" + runId + "/laps/1"), kofi).andExpect(status().isOk()));
        // the student's own (randomised) order, exactly what the lap gives
        assertThat(opened).isEqualTo(served.get("questions"));
        assertThat(opened).hasSize(4);
        for (JsonNode q : opened) {
            Set<String> fields = new HashSet<>(q.propertyNames());
            assertThat(fields).containsExactlyInAnyOrder("id", "number", "topic", "text", "options", "seconds");
        }
        String plain = opened.toString();
        assertThat(plain).doesNotContain("SECRET-EXPLANATION").doesNotContain("\"correct");
    }

    @Test
    void onlyACheckedInStudentGetsAKeyAndOnlyForAnOpenLap() throws Exception {
        JsonNode session = lecture(quiz());
        String runId = session.get("runId").asString();
        String index = "LB4" + prefix;
        String yaw = token(student(index));
        bundles(session, yaw);
        call(get("/quiz-runs/" + runId + "/laps/1/key"), yaw).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("not_checked_in"));
        assertThat(servedLaps(runId, yaw)).isZero();
        checkIn(session, yaw, index);
        key(runId, 1, yaw);
        call(get("/quiz-runs/" + runId + "/laps/2/key"), yaw).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("lap_locked"));
        call(get("/quiz-runs/" + runId + "/laps/3/key"), yaw).andExpect(status().isNotFound());
        call(get("/quiz-runs/" + runId + "/laps/1/key"), lecturer).andExpect(status().isForbidden());
    }

    @Test
    void keysArePerRunPerStudentAndPerLap() throws Exception {
        JsonNode session = lecture(quiz());
        String runId = session.get("runId").asString();
        String a = "LB5" + prefix;
        String b = "LB6" + prefix;
        String ama = token(student(a));
        String kojo = token(student(b));
        JsonNode amaBundles = bundles(session, ama);
        JsonNode kojoBundles = bundles(session, kojo);
        checkIn(session, ama, a);
        checkIn(session, kojo, b);
        String amaKey1 = key(runId, 1, ama).get("key").asString();
        String kojoKey1 = key(runId, 1, kojo).get("key").asString();
        assertThat(amaKey1).isNotEqualTo(kojoKey1);
        // one student's key never opens another's bundle
        assertThatThrownBy(() -> open(lapOf(kojoBundles, 1), amaKey1)).isInstanceOf(AEADBadTagException.class);
        // the next lap has its own key
        send(post("/quiz-runs/" + runId + "/unlock"), lecturer, Map.of("lap", 2)).andExpect(status().isOk());
        String amaKey2 = key(runId, 2, ama).get("key").asString();
        assertThat(amaKey2).isNotEqualTo(amaKey1);
        assertThatThrownBy(() -> open(lapOf(amaBundles, 1), amaKey2)).isInstanceOf(AEADBadTagException.class);
        assertThat(mapper.readTree(open(lapOf(amaBundles, 2), amaKey2))).hasSize(2);
        // asked again: the same key (derived again, never stored)
        assertThat(key(runId, 1, ama).get("key").asString()).isEqualTo(amaKey1);
    }

    @Test
    void theFirstKeyStartsTheLapsTimeExactlyLikeFetchingIt() throws Exception {
        JsonNode session = lecture(quiz());
        String runId = session.get("runId").asString();
        String index = "LB7" + prefix;
        String esi = token(student(index));
        bundles(session, esi);
        checkIn(session, esi, index);
        assertThat(servedLaps(runId, esi)).isZero();
        JsonNode key = key(runId, 1, esi);
        String servedAt = key.get("servedAt").asString();
        assertThat(servedLaps(runId, esi)).isOne();
        // the lap, and the key again, give the same start: a key costs time once, like the lap
        JsonNode lap = json(call(get("/quiz-runs/" + runId + "/laps/1"), esi).andExpect(status().isOk()));
        assertThat(lap.get("servedAt").asString()).isEqualTo(servedAt);
        assertThat(key(runId, 1, esi).get("servedAt").asString()).isEqualTo(servedAt);
        // answering counts from that start, and the answered show in the next key
        String first = lap.get("questions").get(0).get("id").asString();
        send(post("/quiz-runs/" + runId + "/answers"), esi, Map.of("answers",
                List.of(Map.of("questionId", first, "option", "C")))).andExpect(status().isOk());
        assertThat(key(runId, 1, esi).get("answeredQuestionIds").get(0).asString()).isEqualTo(first);
        // after a reload the bundle is locked as served, so the same key still opens it
        JsonNode again = bundles(session, esi);
        assertThat(mapper.readTree(open(lapOf(again, 1), key(runId, 1, esi).get("key").asString())))
                .isEqualTo(lap.get("questions"));
    }

    @Test
    void aBundleThatNoLongerMatchesTheLapCantBeOpened() throws Exception {
        JsonNode session = lecture(quiz());
        String runId = session.get("runId").asString();
        String index = "LB8" + prefix;
        String abena = token(student(index));
        JsonNode bundles = bundles(session, abena);
        // the lecturer's wording changes after the bundle was downloaded
        jdbc.update("UPDATE questions SET text = CONCAT(text, ' (edited)') WHERE text = ?", "Case 1 " + prefix);
        checkIn(session, abena, index);
        String key = key(runId, 1, abena).get("key").asString();
        assertThatThrownBy(() -> open(lapOf(bundles, 1), key)).isInstanceOf(AEADBadTagException.class);
        // the phone then fetches the lap, which has the new wording
        assertThat(json(call(get("/quiz-runs/" + runId + "/laps/1"), abena).andExpect(status().isOk()))
                .toString()).contains("(edited)");
    }

    @Test
    void aKeyIsNeverLogged(CapturedOutput output) throws Exception {
        JsonNode session = lecture(quiz());
        String runId = session.get("runId").asString();
        String index = "LB9" + prefix;
        String kwame = token(student(index));
        bundles(session, kwame);
        checkIn(session, kwame, index);
        String key = key(runId, 1, kwame).get("key").asString();
        assertThat(output.getAll()).doesNotContain(key);
        assertThat(new QuizDtos.LapKey(1, key, "t", List.of()).toString()).doesNotContain(key);
    }
}
