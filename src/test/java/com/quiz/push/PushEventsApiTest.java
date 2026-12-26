package com.quiz.push;

import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import com.quiz.push.PushTestKeys.Browser;
import com.quiz.quiz.RunAutopilot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.lang.reflect.Method;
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
 * B40 events against MariaDB, end to end through the real routes: who gets each of the four notifications, what is
 * in them (never a score or a name), the push headers, and what a push service's answer does to a subscription.
 */
class PushEventsApiTest extends PushTestBase {

    static final List<List<Double>> HALL = List.of(
            List.of(-1.5730, 6.6740), List.of(-1.5720, 6.6740), List.of(-1.5720, 6.6748),
            List.of(-1.5730, 6.6748), List.of(-1.5730, 6.6740));

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;
    @Autowired LectureSummaryWatch watch;
    @Autowired RunAutopilot autopilot;
    @Autowired TransactionTemplate tx;

    String prefix;
    String courseCode;
    long courseId;
    long venueId;
    long lecturerId;
    String lecturer;
    /** endpoint → the browser that subscribed with it, for decrypting. */
    final Map<String, Browser> browsers = new HashMap<>();

    @BeforeEach
    void setUp() throws Exception {
        transport.statusByEndpoint.clear();
        transport.fallback = u -> 201;
        prefix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        courseCode = "PU" + prefix;
        lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b40-ev"), "pw-123456789");
        lecturer = TestAuth.bearer(jwt, lecturerId, "LECTURER");
        jdbc.update("INSERT INTO courses (code, title, term, created_by) VALUES (?, 'Pricing', '2026/27', ?)",
                courseCode, lecturerId);
        TestAuth.teach(jdbc, courseCode);
        courseId = jdbc.queryForObject("SELECT id FROM courses WHERE code = ?", Long.class, courseCode);
        venueId = json(send(post("/venues"), TestAuth.adminBearer(jwt, jdbc), Map.of("name", "Hall " + prefix,
                "area", Map.of("type", "Polygon", "coordinates", List.of(HALL)))).andExpect(status().isCreated()))
                .get("id").asLong();
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        settle();
    }

    // ── helpers ──

    private ResultActions send(MockHttpServletRequestBuilder req, String bearer, Object body) throws Exception {
        return mvc.perform(req.header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    /** A linked student (on the register when {@code registered}), with one device subscribed. */
    private Student student(String name, boolean registered) throws Exception {
        String index = prefix + UUID.randomUUID().toString().substring(0, 4).toUpperCase();
        if (registered) {
            jdbc.update("INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, ?, ?, ?)",
                    courseId, name, "R" + index, index);
        }
        jdbc.update("INSERT INTO students (index_number, google_sub, display_name) VALUES (?, ?, ?)", index,
                "sub-" + index, name);
        long id = jdbc.queryForObject("SELECT id FROM students WHERE index_number = ?", Long.class, index);
        String bearer = "Bearer " + jwt.issue(String.valueOf(id), "STUDENT", "STUDENT", true).value();
        String endpoint = subscribe(bearer, name);
        return new Student(id, name, index, bearer, endpoint);
    }

    private record Student(long id, String name, String index, String bearer, String endpoint) {
    }

    private String subscribe(String bearer, String tag) throws Exception {
        String endpoint = endpoint(tag.replace(' ', '-'));
        Browser b = Browser.create();
        browsers.put(endpoint, b);
        send(post("/push/subscriptions"), bearer, Map.of("endpoint", endpoint,
                "keys", Map.of("p256dh", b.p256dh(), "auth", b.authB64()))).andExpect(status().isNoContent());
        return endpoint;
    }

    /** What the device behind {@code endpoint} received, decrypted, in order. */
    private List<JsonNode> received(String endpoint) {
        List<JsonNode> out = new ArrayList<>();
        for (PushTestBase.Sent s : transport.to(endpoint)) {
            out.add(mapper.readTree(browsers.get(endpoint).open(s.body())));
        }
        return out;
    }

    private List<String> kinds(String endpoint) {
        return received(endpoint).stream().map(n -> n.get("kind").asString()).toList();
    }

    /** A ready 2-lap quiz (2 questions of 30 s each lap), opened in a lecture with a 10-minute check-in. */
    private JsonNode openLecture() throws Exception {
        List<Map<String, Object>> questions = new ArrayList<>();
        for (int lap = 1; lap <= 2; lap++) {
            for (int i = 1; i <= 2; i++) {
                questions.add(new HashMap<>(Map.of("lap", lap, "text", "Lap " + lap + " case " + i,
                        "options", List.of("A1", "B1", "C1", "D1"), "correct", "A", "seconds", 30)));
            }
        }
        JsonNode quiz = json(send(post("/quizzes"), lecturer, Map.of("courseId", String.valueOf(courseId),
                "title", "Push " + prefix, "status", "ready", "randomise", false, "defaultSeconds", 30,
                "laps", List.of(Map.of("lap", 1), Map.of("lap", 2)), "questions", questions))
                .andExpect(status().isCreated()));
        JsonNode session = json(send(post("/lecture-sessions"), lecturer, Map.of("courseId",
                String.valueOf(courseId), "venueId", String.valueOf(venueId), "quizId", quiz.get("id").asString()))
                .andExpect(status().isCreated()));
        // B56: started at once, as the lecturer would; tests that count lap pushes start from here
        send(post("/quiz-runs/" + session.get("runId").asString() + "/start"), lecturer, Map.of())
                .andExpect(status().isOk());
        return session;
    }

    private void checkIn(JsonNode session, Student s, double lng, double accuracy) throws Exception {
        send(post("/checkin"), s.bearer(), Map.of("code", session.get("code").asString(), "indexNumber", s.index(),
                "lat", 6.6744, "lng", lng, "accuracy", accuracy)).andExpect(status().isCreated());
    }

    private void playLap(Student s, String runId, int lap) throws Exception {
        JsonNode served = json(mvc.perform(get("/quiz-runs/" + runId + "/laps/" + lap)
                .header("Authorization", s.bearer())).andExpect(status().isOk()));
        List<Map<String, Object>> answers = new ArrayList<>();
        served.get("questions").forEach(q -> answers.add(Map.of("questionId", q.get("id").asString(), "option", "A")));
        send(post("/quiz-runs/" + runId + "/answers"), s.bearer(), Map.of("answers", answers))
                .andExpect(status().isOk());
    }

    private static void assertSafe(JsonNode message, Student... people) {
        assertThat(message.propertyNames()).containsExactlyInAnyOrder("kind", "title", "body", "url", "tag");
        String text = message.toString().toLowerCase();
        for (Student p : people) {
            assertThat(text).doesNotContain(p.name().toLowerCase()).doesNotContain(p.index().toLowerCase());
        }
        assertThat(text).doesNotContain("score").doesNotContain("rank").doesNotContain("point")
                .doesNotContain("correct").doesNotContain("@");
        assertThat(message.get("title").asString().length()).isLessThanOrEqualTo(60);
        assertThat(message.get("body").asString().length()).isLessThanOrEqualTo(120);
        assertThat(message.get("url").asString()).startsWith("/");
    }

    // ── the four events ──

    @Test
    void eachEventReachesExactlyTheRightPeopleWithNoScoresOrNames() throws Exception {
        Student ama = student("Ama Mensah", true);
        Student kofi = student("Kofi Boateng", true);
        Student yaw = student("Yaw Asante", true);         // on the register, never checks in
        Student efua = student("Efua Owusu", false);       // not on this course's register
        String lecturerDevice = subscribe(lecturer, "lecturer");
        long otherLecturer = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b40-other"), "pw-123456789");
        String otherDevice = subscribe(TestAuth.bearer(jwt, otherLecturer, "LECTURER"), "other-lecturer");
        Student[] all = {ama, kofi, yaw, efua};

        // 1. check-in opened → everyone on the register
        JsonNode session = openLecture();
        long sessionId = session.get("id").asLong();
        String runId = session.get("runId").asString();
        settle();
        for (Student s : List.of(ama, kofi, yaw)) {
            List<JsonNode> got = received(s.endpoint());
            assertThat(got).hasSize(1);
            JsonNode m = got.getFirst();
            assertThat(m.get("kind").asString()).isEqualTo("checkin_opened");
            assertThat(m.get("title").asString()).isEqualTo(courseCode);
            assertThat(m.get("body").asString()).isEqualTo("Check-in is open in Hall " + prefix);
            assertThat(m.get("url").asString()).isEqualTo("/");
            assertThat(m.get("tag").asString()).isEqualTo("checkin-" + sessionId);
            assertSafe(m, all);
            PushTestBase.Sent sent = transport.to(s.endpoint()).getFirst();
            assertThat(sent.headers()).containsEntry("TTL", "3600").containsEntry("Urgency", "high")
                    .containsEntry("Content-Encoding", "aes128gcm")
                    .containsEntry("Content-Type", "application/octet-stream");
            assertThat(sent.headers().get("Authorization")).startsWith("vapid t=").endsWith(", k=" + VAPID[0]);
        }
        assertThat(received(efua.endpoint())).isEmpty();
        assertThat(received(lecturerDevice)).isEmpty();

        // check-ins: Kofi's GPS is coarse (flagged); only Ama plays lap 1, so only she was served questions
        checkIn(session, ama, -1.5725, 10.7);
        checkIn(session, kofi, -1.5726, 35.4);
        playLap(ama, runId, 1);

        // 2. lap opened → students checked in
        send(post("/quiz-runs/" + runId + "/unlock"), lecturer, Map.of("lap", 2)).andExpect(status().isOk());
        settle();
        for (Student s : List.of(ama, kofi)) {
            JsonNode m = received(s.endpoint()).getLast();
            assertThat(m.get("kind").asString()).isEqualTo("lap_opened");
            assertThat(m.get("body").asString()).isEqualTo("Lap 2 is open");
            assertThat(m.get("title").asString()).isEqualTo(courseCode);
            assertThat(m.get("tag").asString()).isEqualTo("lap-" + runId);
            assertSafe(m, all);
            assertThat(transport.to(s.endpoint()).getLast().headers()).containsEntry("Urgency", "high");
        }
        assertThat(kinds(yaw.endpoint())).containsExactly("checkin_opened");

        // 3. results ready (quiz ended, then answers released) → students served questions
        send(post("/quiz-runs/" + runId + "/end"), lecturer, Map.of()).andExpect(status().isOk());
        settle();
        send(post("/quiz-runs/" + runId + "/release-answers"), lecturer, Map.of()).andExpect(status().isOk());
        settle();
        assertThat(kinds(ama.endpoint())).containsExactly("checkin_opened", "lap_opened", "results_ready",
                "results_ready");
        for (JsonNode m : received(ama.endpoint()).subList(2, 4)) {
            assertThat(m.get("body").asString()).isEqualTo("Your results are ready");
            assertThat(m.get("tag").asString()).isEqualTo("results-" + runId);
            assertSafe(m, all);
        }
        assertThat(transport.to(ama.endpoint()).getLast().headers()).containsEntry("Urgency", "normal");
        assertThat(kinds(kofi.endpoint())).containsExactly("checkin_opened", "lap_opened");
        // ending or releasing again sends nothing more
        send(post("/quiz-runs/" + runId + "/end"), lecturer, Map.of()).andExpect(status().isOk());
        send(post("/quiz-runs/" + runId + "/release-answers"), lecturer, Map.of()).andExpect(status().isOk());
        settle();
        assertThat(kinds(ama.endpoint())).hasSize(4);

        // 4. check-in closed → the course's lecturers get the counts
        send(post("/lecture-sessions/" + sessionId + "/close"), lecturer, Map.of()).andExpect(status().isOk());
        watch.scan(Instant.now());
        settle();
        List<JsonNode> summary = received(lecturerDevice);
        assertThat(summary).hasSize(1);
        assertThat(summary.getFirst().get("kind").asString()).isEqualTo("lecture_summary");
        assertThat(summary.getFirst().get("title").asString()).isEqualTo(courseCode);
        assertThat(summary.getFirst().get("body").asString()).isEqualTo("2 checked in, 1 flagged");
        assertThat(summary.getFirst().get("url").asString()).isEqualTo("/lecturer/sessions");
        assertSafe(summary.getFirst(), all);
        assertThat(received(otherDevice)).isEmpty();
        for (Student s : all) {
            assertThat(kinds(s.endpoint())).doesNotContain("lecture_summary");
        }
        // closing again, or a later scan, sends no second summary
        send(post("/lecture-sessions/" + sessionId + "/close"), lecturer, Map.of()).andExpect(status().isOk());
        watch.scan(Instant.now());
        settle();
        assertThat(received(lecturerDevice)).hasSize(1);

        // every success was recorded on its subscription
        assertThat(jdbc.queryForObject("SELECT last_success_at FROM push_subscriptions WHERE endpoint = ?",
                Timestamp.class, ama.endpoint())).isNotNull();
        assertThat(jdbc.queryForObject("SELECT last_success_at FROM push_subscriptions WHERE endpoint = ?",
                Timestamp.class, efua.endpoint())).isNull();
    }

    @Test
    void theAutopilotsLapsAndEndAlsoNotifyAndAWindowRunningOutSendsTheSummary() throws Exception {
        Student ama = student("Ama Mensah", true);
        String lecturerDevice = subscribe(lecturer, "lecturer");
        JsonNode session = openLecture();
        long sessionId = session.get("id").asLong();
        String runId = session.get("runId").asString();
        checkIn(session, ama, -1.5725, 10.7);
        playLap(ama, runId, 1);
        settle();

        // the check-in window runs out on its own a moment from now (no lecturer action); lap 1's time is long up
        Instant past = Instant.now().plusMillis(800);
        jdbc.update("UPDATE lecture_sessions SET closes_at = ? WHERE id = ?", Timestamp.from(past), sessionId);
        jdbc.update("UPDATE quiz_runs SET lap_released_at = ? WHERE id = ?",
                Timestamp.from(past.minusSeconds(3600)), Long.parseLong(runId));
        while (!Instant.now().isAfter(past.plusMillis(50))) {
            Thread.sleep(50);
        }
        watch.scan(Instant.now());
        Method run = RunAutopilot.class.getDeclaredMethod("run", Instant.class);
        run.setAccessible(true);
        run.invoke(autopilot, Instant.now());   // opens lap 2 (or the real tick already did)
        settle();
        assertThat(kinds(lecturerDevice)).containsExactly("lecture_summary");
        assertThat(received(lecturerDevice).getFirst().get("body").asString()).isEqualTo("1 checked in, 0 flagged");
        assertThat(kinds(ama.endpoint())).containsExactly("checkin_opened", "lap_opened");

        // lap 2's time is up too, counted from when check-in closed (moved an hour back; the summary is sent)
        jdbc.update("UPDATE lecture_sessions SET closes_at = ? WHERE id = ?", Timestamp.from(past.minusSeconds(3600)),
                sessionId);
        jdbc.update("UPDATE quiz_runs SET lap_released_at = ? WHERE id = ?",
                Timestamp.from(past.minusSeconds(3600)), Long.parseLong(runId));
        run.invoke(autopilot, Instant.now());   // ends the quiz after the last lap
        settle();
        assertThat(kinds(ama.endpoint())).containsExactly("checkin_opened", "lap_opened", "results_ready");
        assertThat(jdbc.queryForObject("SELECT ended_at FROM quiz_runs WHERE id = ?", Timestamp.class,
                Long.parseLong(runId))).isNotNull();
    }

    // ── sending rules ──

    @Test
    void aGoneSubscriptionIsDeletedAFailureIsRetriedOnceAndARefusalIsNot() throws Exception {
        Student gone404 = student("Abena Gone", true);
        Student gone410 = student("Kwame Gone", true);
        Student flaky = student("Esi Flaky", true);
        Student down = student("Kojo Down", true);
        Student refused = student("Akua Refused", true);
        transport.statusByEndpoint.put(gone404.endpoint(), 404);
        transport.statusByEndpoint.put(gone410.endpoint(), 410);
        transport.statusByEndpoint.put(down.endpoint(), 503);
        transport.statusByEndpoint.put(refused.endpoint(), 400);
        // the first try fails, the retry succeeds
        int[] calls = {0};
        transport.fallback = u -> u.toString().equals(flaky.endpoint()) && calls[0]++ == 0 ? 500 : 201;

        openLecture();
        settle();

        assertThat(transport.to(gone404.endpoint())).hasSize(1);
        assertThat(transport.to(gone410.endpoint())).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM push_subscriptions WHERE endpoint IN (?, ?)",
                Integer.class, gone404.endpoint(), gone410.endpoint())).isZero();
        assertThat(transport.to(flaky.endpoint())).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT last_success_at FROM push_subscriptions WHERE endpoint = ?",
                Timestamp.class, flaky.endpoint())).isNotNull();
        assertThat(transport.to(down.endpoint())).as("one retry at most").hasSize(2);
        assertThat(transport.to(refused.endpoint())).hasSize(1);
        for (Student kept : List.of(down, refused)) {
            assertThat(jdbc.queryForObject("SELECT last_success_at FROM push_subscriptions WHERE endpoint = ?",
                    Timestamp.class, kept.endpoint())).isNull();
        }
        // a retry is encrypted afresh
        assertThat(transport.to(down.endpoint()).get(0).body()).isNotEqualTo(transport.to(down.endpoint()).get(1).body());
    }

    @Test
    void nothingIsSentToAPushServiceThatResolvesToANonPublicAddress() throws Exception {
        Student ok = student("Ama Mensah", true);
        Browser b = Browser.create();
        Map<String, String> hostToAddress = Map.of(
                "loop-" + prefix.toLowerCase() + ".notify.windows.com", "127.0.0.1",
                "ten-" + prefix.toLowerCase() + ".notify.windows.com", "10.1.2.3",
                "meta-" + prefix.toLowerCase() + ".push.apple.com", "169.254.169.254",
                "six-" + prefix.toLowerCase() + ".push.apple.com", "::1");
        List<String> refused = new ArrayList<>();
        for (Map.Entry<String, String> e : hostToAddress.entrySet()) {
            resolver.byHost.put(e.getKey(), e.getValue());
            refused.add("https://" + e.getKey() + "/w/" + UUID.randomUUID());
        }
        // a row that would never pass the route today (stored before a rule change, say) is not sent to either
        refused.add("https://evil-" + prefix.toLowerCase() + ".test/collect");
        long studentId = ok.id();
        for (String e : refused) {
            browsers.put(e, b);
            jdbc.update("INSERT INTO push_subscriptions (owner_role, owner_id, endpoint, p256dh, auth) "
                    + "VALUES ('STUDENT', ?, ?, ?, ?)", studentId, e, b.p256dh(), b.authB64());
        }
        try {
            openLecture();
            settle();
        } finally {
            hostToAddress.keySet().forEach(resolver.byHost::remove);
        }
        for (String e : refused) {
            assertThat(transport.to(e)).as(e).isEmpty();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM push_subscriptions WHERE endpoint = ?",
                    Integer.class, e)).isEqualTo(1);
        }
        assertThat(kinds(ok.endpoint())).containsExactly("checkin_opened");
    }

    @Test
    void aFullHallIsSentConcurrentlyButNeverMoreThan500AtOnce() throws Exception {
        Browser b = Browser.create();
        List<Object[]> register = new ArrayList<>();
        List<Object[]> students = new ArrayList<>();
        List<String> endpoints = new ArrayList<>();
        for (int i = 0; i < 600; i++) {
            String index = prefix + "H" + i;
            register.add(new Object[]{courseId, "Student " + i, "R" + index, index});
            students.add(new Object[]{index, "sub-" + index});
        }
        jdbc.batchUpdate("INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, ?, ?, ?)",
                register);
        jdbc.batchUpdate("INSERT INTO students (index_number, google_sub) VALUES (?, ?)", students);
        List<Object[]> subs = new ArrayList<>();
        for (Long id : jdbc.queryForList("SELECT id FROM students WHERE index_number LIKE ?", Long.class,
                prefix + "H%")) {
            String e = endpoint("hall");
            endpoints.add(e);
            browsers.put(e, b);
            subs.add(new Object[]{id, e, b.p256dh(), b.authB64()});
        }
        jdbc.batchUpdate("INSERT INTO push_subscriptions (owner_role, owner_id, endpoint, p256dh, auth) "
                + "VALUES ('STUDENT', ?, ?, ?, ?)", subs);

        java.util.concurrent.atomic.AtomicInteger now = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger max = new java.util.concurrent.atomic.AtomicInteger();
        transport.fallback = u -> {
            max.accumulateAndGet(now.incrementAndGet(), Math::max);
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            now.decrementAndGet();
            return 201;
        };
        openLecture();
        settle();

        for (String e : endpoints) {
            assertThat(transport.to(e)).hasSize(1);
        }
        assertThat(max.get()).isLessThanOrEqualTo(PushNotifier.MAX_IN_FLIGHT).isGreaterThan(50);
        assertThat(received(endpoints.getFirst()).getFirst().get("kind").asString()).isEqualTo("checkin_opened");
    }

    @Test
    void theLecturersRequestNeverWaitsForPushServices() throws Exception {
        student("Ama Mensah", true);
        student("Kofi Boateng", true);
        transport.fallback = u -> {
            try {
                Thread.sleep(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return 201;
        };
        long start = System.nanoTime();
        openLecture();
        long millis = (System.nanoTime() - start) / 1_000_000;
        assertThat(millis).isLessThan(2500);
        assertThat(notifier.busy()).isPositive();
        settle();
    }

    @Test
    void nothingIsSentWhenTheActionsTransactionRollsBack() throws Exception {
        Student ama = student("Ama Mensah", true);
        JsonNode session = openLecture();
        long sessionId = session.get("id").asLong();
        settle();
        assertThat(transport.to(ama.endpoint())).hasSize(1);

        tx.executeWithoutResult(status -> {
            notifier.checkInOpened(sessionId);
            assertThat(notifier.busy()).as("nothing starts before the commit").isZero();
            status.setRollbackOnly();
        });
        settle();
        assertThat(transport.to(ama.endpoint())).hasSize(1);

        tx.executeWithoutResult(status -> notifier.checkInOpened(sessionId));
        settle();
        assertThat(transport.to(ama.endpoint())).hasSize(2);
    }
}
