package com.quiz.attendance;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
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
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B7 against MariaDB: lecture sessions, the check-in checks in order, flags, manual marks, tickets and SSE. */
@TestPropertySource(properties = "app.campus-cidrs=10.0.0.0/8, 192.168.0.0/16")
class AttendanceApiTest extends MariaDbTestBase {

    /** A lecture hall about 110 m × 90 m in Kumasi, [lng, lat]. */
    static final List<List<Double>> HALL = List.of(
            List.of(-1.5730, 6.6740), List.of(-1.5720, 6.6740), List.of(-1.5720, 6.6748),
            List.of(-1.5730, 6.6748), List.of(-1.5730, 6.6740));
    static final double IN_LAT = 6.6744;
    static final double IN_LNG = -1.5725;
    static final double OUT_LAT = 6.6760;
    static final String CAMPUS_IP = "10.20.30.40";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;
    @Autowired LectureLiveService liveService;
    @LocalServerPort int port;

    String admin;
    long lecturerId;
    String lecturer;
    String otherLecturer;
    long courseId;
    long venueId;
    String prefix;

    @BeforeEach
    void setUp() throws Exception {
        admin = TestAuth.adminBearer(jwt, jdbc);
        lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b7"), "pw-123456789");
        lecturer = TestAuth.bearer(jwt, lecturerId, "LECTURER");
        otherLecturer = TestAuth.bearer(jwt, TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b7o"),
                "pw-123456789"), "LECTURER");
        prefix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        jdbc.update("INSERT INTO courses (code, title, term, created_by) VALUES (?, 'Business Strategy', '2026/27', ?)",
                "BS" + prefix, lecturerId);
        TestAuth.teach(jdbc, "BS" + prefix);
        courseId = jdbc.queryForObject("SELECT id FROM courses WHERE code = ?", Long.class, "BS" + prefix);
        JsonNode venue = json(send(post("/venues"), admin, Map.of("name", "Hall " + prefix,
                "area", Map.of("type", "Polygon", "coordinates", List.of(HALL)))).andExpect(status().isCreated()));
        venueId = venue.get("id").asLong();
    }

    // ── helpers ──

    private ResultActions send(MockHttpServletRequestBuilder req, String bearer, Object body) throws Exception {
        if (bearer != null) {
            req.header("Authorization", bearer);
        }
        return mvc.perform(req.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    /** A register row plus a linked student account; returns the student id. */
    private long student(String index, String name) {
        jdbc.update("INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, ?, ?, ?)",
                courseId, name, "R" + index, index);
        jdbc.update("INSERT IGNORE INTO students (index_number) VALUES (?)", index);
        jdbc.update("UPDATE students SET google_sub = ?, linked_at = NOW(3) WHERE index_number = ?",
                "sub-" + index, index);
        return jdbc.queryForObject("SELECT id FROM students WHERE index_number = ?", Long.class, index);
    }

    private String studentToken(long id, boolean passkey) {
        return "Bearer " + jwt.issue(String.valueOf(id), "STUDENT", "STUDENT", passkey).value();
    }

    private JsonNode open(Map<String, Object> extra) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("courseId", String.valueOf(courseId),
                "venueId", String.valueOf(venueId)));
        body.putAll(extra);
        return json(send(post("/lecture-sessions"), lecturer, body).andExpect(status().isCreated()));
    }

    private Map<String, Object> checkInBody(String code, String index, double lat, double lng, double accuracy) {
        return Map.of("code", code, "indexNumber", index, "lat", lat, "lng", lng, "accuracy", accuracy);
    }

    private ResultActions checkIn(String token, Map<String, Object> body, String ip) throws Exception {
        return mvc.perform(post("/checkin").header("Authorization", token).with(r -> {
            r.setRemoteAddr(ip);
            return r;
        }).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    // ── lecture sessions ──

    @Test
    void aLecturerOpensASessionAndGetsOneCode() throws Exception {
        JsonNode s = open(Map.of());
        assertThat(s.get("code").asString()).matches("^[A-HJKMNP-Z2-9]{6}$");
        assertThat(s.get("status").asString()).isEqualTo("open");
        assertThat(s.get("courseCode").asString()).isEqualTo("BS" + prefix);
        assertThat(s.get("venueName").asString()).isEqualTo("Hall " + prefix);
        assertThat(s.get("runId").isNull()).isTrue();
        Duration window = Duration.between(java.time.Instant.parse(s.get("opensAt").asString()),
                java.time.Instant.parse(s.get("closesAt").asString()));
        assertThat(window).isEqualTo(Duration.ofMinutes(10));

        send(post("/lecture-sessions"), lecturer, Map.of("courseId", String.valueOf(courseId),
                "venueId", String.valueOf(venueId)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("session_already_open"));

        String id = s.get("id").asString();
        mvc.perform(get("/lecture-sessions/" + id).header("Authorization", lecturer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.registerSize").value(0));
        mvc.perform(get("/lecture-sessions/" + id).header("Authorization", otherLecturer))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("lecture_session_not_found"));
        mvc.perform(get("/lecture-sessions/" + id).header("Authorization", admin)).andExpect(status().isOk());

        mvc.perform(post("/lecture-sessions/" + id + "/close").header("Authorization", lecturer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("closed"));
        mvc.perform(post("/lecture-sessions/" + id + "/close").header("Authorization", lecturer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("closed"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'lecture_session.open' "
                + "AND target = ?", Integer.class, "lecture_session:" + id)).isEqualTo(1);
    }

    // ── B55: rotating codes ──

    /** Moves the lecture's check-in start back, so the code has rotated {@code seconds} worth. */
    private void openedSecondsAgo(JsonNode session, int seconds) {
        jdbc.update("UPDATE lecture_sessions SET opens_at = opens_at - INTERVAL ? SECOND WHERE id = ?", seconds,
                session.get("id").asLong());
    }

    @Test
    void aNewLectureRotatesItsCodeEveryMinuteByDefaultAndItsStoredCodeIsNeverAccepted() throws Exception {
        String index = prefix + "71";
        long sid = student(index, "Ama Rotate");
        JsonNode s = open(Map.of());
        assertThat(s.get("codeRotateSeconds").asInt()).isEqualTo(60);
        java.time.Instant changes = java.time.Instant.parse(s.get("codeChangesAt").asString());
        assertThat(Duration.between(java.time.Instant.parse(s.get("opensAt").asString()), changes))
                .isEqualTo(Duration.ofSeconds(60));
        String stored = jdbc.queryForObject("SELECT code FROM lecture_sessions WHERE id = ?", String.class,
                s.get("id").asLong());
        org.junit.jupiter.api.Assumptions.assumeFalse(stored.equals(s.get("code").asString()));
        checkIn(studentToken(sid, true), checkInBody(stored, index, IN_LAT, IN_LNG, 10), CAMPUS_IP)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("unknown_code"));
        // the shown code works
        checkIn(studentToken(sid, true), checkInBody(s.get("code").asString(), index, IN_LAT, IN_LNG, 10), CAMPUS_IP)
                .andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("SELECT details FROM audit_log WHERE action = 'lecture_session.open' "
                + "AND target = ?", String.class, "lecture_session:" + s.get("id").asString())).contains("60");
    }

    @Test
    void thePreviousCodeStillWorksForOneIntervalAndOlderCodesAreExpired() throws Exception {
        String index = prefix + "72";
        long sid = student(index, "Kofi Previous");
        JsonNode s = open(Map.of("codeRotateSeconds", 30));
        String first = s.get("code").asString();
        // one interval later the first code is the previous one: accepted (refused only for being outside)
        openedSecondsAgo(s, 40);
        checkIn(studentToken(sid, true), checkInBody(first, index, OUT_LAT, IN_LNG, 10), CAMPUS_IP)
                .andExpect(status().is(422)).andExpect(jsonPath("$.code").value("outside_venue"));
        // three intervals later it has changed twice: expired, and that costs an attempt
        jdbc.update("DELETE FROM check_in_attempts WHERE student_id = ?", sid);
        openedSecondsAgo(s, 60);
        Thread.sleep(5_100);   // the open-rotating list is cached for 5 s
        checkIn(studentToken(sid, true), checkInBody(first, index, IN_LAT, IN_LNG, 10), CAMPUS_IP)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("code_expired"));
        assertThat(jdbc.queryForObject("SELECT failures FROM check_in_attempts WHERE student_id = ?", Integer.class,
                sid)).isEqualTo(1);
        // the room lookup says the same but never takes an attempt
        venueLookup(studentToken(sid, true), first)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("code_expired"));
        assertThat(jdbc.queryForObject("SELECT failures FROM check_in_attempts WHERE student_id = ?", Integer.class,
                sid)).isEqualTo(1);
        // and the current code works
        String now = json(mvc.perform(get("/lecture-sessions/" + s.get("id").asString())
                .header("Authorization", lecturer))).get("code").asString();
        checkIn(studentToken(sid, true), checkInBody(now, index, IN_LAT, IN_LNG, 10), CAMPUS_IP)
                .andExpect(status().isCreated());
    }

    @Test
    void theLecturerPicksAnIntervalBetween30And300SecondsOrAFixedCode() throws Exception {
        for (int bad : List.of(29, 301)) {
            send(post("/lecture-sessions"), lecturer, Map.of("courseId", String.valueOf(courseId),
                    "venueId", String.valueOf(venueId), "codeRotateSeconds", bad))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
        }
        JsonNode fixed = open(Map.of("fixedCode", true, "codeRotateSeconds", 120));
        assertThat(fixed.get("codeRotateSeconds").isNull()).isTrue();
        assertThat(fixed.get("codeChangesAt").isNull()).isTrue();
        String index = prefix + "73";
        long sid = student(index, "Esi Fixed");
        openedSecondsAgo(fixed, 400);
        checkIn(studentToken(sid, true), checkInBody(fixed.get("code").asString(), index, IN_LAT, IN_LNG, 10),
                CAMPUS_IP).andExpect(status().isCreated());
        mvc.perform(post("/lecture-sessions/" + fixed.get("id").asString() + "/close").header("Authorization", lecturer));
        JsonNode five = open(Map.of("codeRotateSeconds", 300));
        assertThat(five.get("codeRotateSeconds").asInt()).isEqualTo(300);
    }

    @Test
    void openingChecksCourseVenueQuizAndWindow() throws Exception {
        send(post("/lecture-sessions"), otherLecturer, Map.of("courseId", String.valueOf(courseId),
                "venueId", String.valueOf(venueId)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("course_not_found"));
        send(post("/lecture-sessions"), lecturer, Map.of("courseId", String.valueOf(courseId), "venueId", "999999"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("venue_not_found"));
        send(post("/lecture-sessions"), lecturer, Map.of("courseId", String.valueOf(courseId),
                "venueId", String.valueOf(venueId), "quizId", "12"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("quiz_not_found"));
        send(post("/lecture-sessions"), lecturer, Map.of("courseId", String.valueOf(courseId),
                "venueId", String.valueOf(venueId), "windowMinutes", 61))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
        send(post("/lecture-sessions"), studentToken(student(prefix + "S0", "Ama"), true),
                Map.of("courseId", String.valueOf(courseId), "venueId", String.valueOf(venueId)))
                .andExpect(status().isForbidden());
        send(post("/lecture-sessions"), null, Map.of("courseId", String.valueOf(courseId),
                "venueId", String.valueOf(venueId))).andExpect(status().isUnauthorized());
    }

    @Test
    void aCourseOrVenueWithSessionsCannotBeDeleted() throws Exception {
        open(Map.of());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/venues/" + venueId)
                .header("Authorization", admin)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("venue_in_use"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/courses/" + courseId)
                .header("Authorization", lecturer)).andExpect(status().isConflict());
    }

    @Test
    void listsArePagedNewestFirstAndOnlyTheCallersOwn() throws Exception {
        for (int i = 0; i < 3; i++) {
            JsonNode s = open(Map.of());
            mvc.perform(post("/lecture-sessions/" + s.get("id").asString() + "/close").header("Authorization", lecturer));
        }
        JsonNode first = json(mvc.perform(get("/lecture-sessions").param("courseId", String.valueOf(courseId))
                .param("limit", "2").header("Authorization", lecturer)).andExpect(status().isOk()));
        assertThat(first.get("items").size()).isEqualTo(2);
        assertThat(first.get("items").get(0).get("id").asLong())
                .isGreaterThan(first.get("items").get(1).get("id").asLong());
        JsonNode second = json(mvc.perform(get("/lecture-sessions").param("courseId", String.valueOf(courseId))
                .param("limit", "2").param("cursor", first.get("nextCursor").asString())
                .header("Authorization", lecturer)).andExpect(status().isOk()));
        assertThat(second.get("items").size()).isEqualTo(1);
        assertThat(second.get("nextCursor").isNull()).isTrue();

        JsonNode others = json(mvc.perform(get("/lecture-sessions").param("courseId", String.valueOf(courseId))
                .header("Authorization", otherLecturer)).andExpect(status().isOk()));
        assertThat(others.get("items").size()).isZero();
        mvc.perform(get("/lecture-sessions").param("limit", "201").header("Authorization", lecturer))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
        mvc.perform(get("/lecture-sessions").param("cursor", "nope").header("Authorization", lecturer))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_cursor"));
        mvc.perform(get("/lecture-sessions").param("status", "open").param("courseId", String.valueOf(courseId))
                .header("Authorization", lecturer)).andExpect(jsonPath("$.items.length()").value(0));
    }

    // ── check-in ──

    @Test
    void aValidCheckInIsRecordedOnceWithOnlyTheAgreedData() throws Exception {
        String index = prefix + "01";
        long sid = student(index, "Kwame Mensah");
        String code = open(Map.of()).get("code").asString();
        String token = studentToken(sid, true);

        checkIn(token, checkInBody(code.toLowerCase(), index, IN_LAT + 0.000123, IN_LNG, 12.34), CAMPUS_IP)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.courseCode").value("BS" + prefix))
                .andExpect(jsonPath("$.runId").doesNotExist());
        checkIn(token, checkInBody(code, index, IN_LAT, IN_LNG, 10), CAMPUS_IP)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("already_checked_in"))
                .andExpect(jsonPath("$.details.checkedInAt").exists());

        Map<String, Object> row = jdbc.queryForMap("SELECT status, source, inside_venue, accuracy_m, lat, lng, flags "
                + "FROM attendance WHERE student_id = ?", sid);
        assertThat(row.get("status")).isEqualTo("present");
        assertThat(row.get("source")).isEqualTo("checkin");
        assertThat(row.get("inside_venue")).isEqualTo(true);
        assertThat(row.get("accuracy_m").toString()).isEqualTo("12.3");
        assertThat(row.get("lat").toString()).isEqualTo("6.675");
        assertThat(row.get("lng").toString()).isEqualTo("-1.573");
        assertThat(row.get("flags")).isEqualTo("");
        // the client IP is not stored at all
        assertThat(jdbc.queryForList("SELECT column_name FROM information_schema.columns WHERE table_schema = DATABASE() "
                + "AND table_name = 'attendance'", String.class)).map(String::toLowerCase).doesNotContain("ip");
    }

    @Test
    void theChecksRunInOrderWithTheirOwnCodes() throws Exception {
        String index = prefix + "02";
        long sid = student(index, "Abena Owusu");
        String code = open(Map.of()).get("code").asString();
        String token = studentToken(sid, true);
        Map<String, Object> good = checkInBody(code, index, IN_LAT, IN_LNG, 10);

        // 1. token and passkey
        mvc.perform(post("/checkin").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(good)))
                .andExpect(status().isUnauthorized());
        checkIn(studentToken(sid, false), good, CAMPUS_IP)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("passkey_required"));
        checkIn(lecturer, good, CAMPUS_IP).andExpect(status().isForbidden());
        // 2. code
        checkIn(token, checkInBody("ZZZZZZ", index, IN_LAT, IN_LNG, 10), CAMPUS_IP)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("unknown_code"));
        // 3. index (bad GPS too: the index is checked first)
        checkIn(token, checkInBody(code, prefix + "99", IN_LAT, IN_LNG, 500), CAMPUS_IP)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("index_mismatch"));
        // 5. accuracy (outside too: accuracy is checked first)
        checkIn(token, checkInBody(code, index, OUT_LAT, IN_LNG, 51), CAMPUS_IP)
                .andExpect(status().is(422)).andExpect(jsonPath("$.code").value("gps_accuracy_too_low"))
                .andExpect(jsonPath("$.details.maxAccuracy").value(50))
                .andExpect(jsonPath("$.details.attemptsLeft").value(3));
        // 6. venue
        checkIn(token, checkInBody(code, index, OUT_LAT, IN_LNG, 10), CAMPUS_IP)
                .andExpect(status().is(422)).andExpect(jsonPath("$.code").value("outside_venue"))
                .andExpect(jsonPath("$.details.attemptsLeft").value(2));
        // still allowed: a good check-in now works
        checkIn(token, good, CAMPUS_IP).andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("SELECT failures FROM check_in_attempts WHERE student_id = ?", Integer.class, sid))
                .isEqualTo(3);
    }

    @Test
    void aCheckInWithinTheRoomsMarginCountsAsInsideAndOneBeyondItDoesNot() throws Exception {
        // the hall's north edge is latitude 6.6748; its margin is the default 20 m
        double metresPerDegree = Math.toRadians(1) * 6_371_008.8;
        String code = open(Map.of()).get("code").asString();
        String near = prefix + "61";
        long nearId = student(near, "Yaw Near");
        checkIn(studentToken(nearId, true), checkInBody(code, near, 6.6748 + 12 / metresPerDegree, IN_LNG, 10.7),
                CAMPUS_IP).andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("SELECT inside_venue FROM attendance WHERE student_id = ?", Boolean.class, nearId))
                .isTrue();
        // accepted, and flagged for the lecturer (B20)
        assertThat(jdbc.queryForObject("SELECT FIND_IN_SET('near_edge', flags) > 0 FROM attendance WHERE student_id = ?",
                Boolean.class, nearId)).isTrue();
        String inside = prefix + "63";
        long insideId = student(inside, "Abena Inside");
        checkIn(studentToken(insideId, true), checkInBody(code, inside, IN_LAT, IN_LNG, 10.7), CAMPUS_IP)
                .andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("SELECT FIND_IN_SET('near_edge', flags) > 0 FROM attendance WHERE student_id = ?",
                Boolean.class, insideId)).isFalse();
        String far = prefix + "62";
        long farId = student(far, "Efua Far");
        checkIn(studentToken(farId, true), checkInBody(code, far, 6.6748 + 28 / metresPerDegree, IN_LNG, 10.7),
                CAMPUS_IP).andExpect(status().is(422)).andExpect(jsonPath("$.code").value("outside_venue"));
    }

    // ── the check-in map (B15) ──

    private ResultActions venueLookup(String token, String code) throws Exception {
        return mvc.perform(get("/checkin/venue").param("code", code).header("Authorization", token));
    }

    @Test
    void aStudentOnTheRegisterGetsTheRoomOutlineForTheCodeWithoutUsingAnAttempt() throws Exception {
        long sid = student(prefix + "41", "Ama Mensah");
        String code = open(Map.of()).get("code").asString();
        venueLookup(studentToken(sid, true), code.toLowerCase()).andExpect(status().isOk())
                .andExpect(jsonPath("$.venueName").value("Hall " + prefix))
                .andExpect(jsonPath("$.area.type").value("Polygon"))
                .andExpect(jsonPath("$.area.coordinates[0].length()").value(5))
                .andExpect(jsonPath("$.marginM").value(20))
                .andExpect(jsonPath("$.lectureSessionId").doesNotExist());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM check_in_attempts WHERE student_id = ?", Integer.class,
                sid)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attendance WHERE student_id = ?", Integer.class, sid))
                .isZero();
    }

    @Test
    void theRoomLookupRunsTheSameCodeChecksAsCheckIn() throws Exception {
        long sid = student(prefix + "42", "Kofi Boateng");
        String code = open(Map.of()).get("code").asString();
        venueLookup(studentToken(sid, false), code).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("passkey_required"));
        venueLookup(studentToken(sid, true), "ZZZZZZ").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("unknown_code"));
        venueLookup(studentToken(sid, true), "ABC").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"));
        venueLookup(lecturer, code).andExpect(status().isForbidden());

        String stranger = prefix + "43";
        jdbc.update("INSERT IGNORE INTO students (index_number) VALUES (?)", stranger);
        jdbc.update("UPDATE students SET google_sub = ? WHERE index_number = ?", "sub-" + stranger, stranger);
        long strangerId = jdbc.queryForObject("SELECT id FROM students WHERE index_number = ?", Long.class, stranger);
        venueLookup(studentToken(strangerId, true), code).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("not_enrolled"));
    }

    @Test
    void theRoomLookupSharesTheCheckInRateLimit() throws Exception {
        long sid = student(prefix + "44", "Efua Asante");
        String code = open(Map.of()).get("code").asString();
        String token = studentToken(sid, true);
        for (int i = 0; i < 19; i++) {
            venueLookup(token, code).andExpect(status().isOk());
        }
        checkIn(token, checkInBody(code, prefix + "44", OUT_LAT, IN_LNG, 10), CAMPUS_IP).andExpect(status().is(422));
        venueLookup(token, code).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("rate_limited"));
        checkIn(token, checkInBody(code, prefix + "44", IN_LAT, IN_LNG, 10), CAMPUS_IP)
                .andExpect(status().isTooManyRequests());
        long other = student(prefix + "45", "Yaw Owusu");
        venueLookup(studentToken(other, true), code).andExpect(status().isOk());
    }

    @Test
    void theLiveViewCountsStudentsTurnedAwayUntilTheyCheckIn() throws Exception {
        long outside = student(prefix + "46", "Akosua Darko");
        long fixedLater = student(prefix + "47", "Kwame Asare");
        JsonNode session = open(Map.of());
        String code = session.get("code").asString();
        long id = session.get("id").asLong();
        assertThat(liveService.snapshot(id).live().refused()).isZero();

        checkIn(studentToken(outside, true), checkInBody(code, prefix + "46", OUT_LAT, IN_LNG, 10), CAMPUS_IP)
                .andExpect(status().is(422));
        checkIn(studentToken(fixedLater, true), checkInBody(code, prefix + "47", OUT_LAT, IN_LNG, 10), CAMPUS_IP)
                .andExpect(status().is(422));
        assertThat(liveService.snapshot(id).live().refused()).isEqualTo(2);

        checkIn(studentToken(fixedLater, true), checkInBody(code, prefix + "47", IN_LAT, IN_LNG, 10), CAMPUS_IP)
                .andExpect(status().isCreated());
        assertThat(liveService.snapshot(id).live().refused()).isEqualTo(1);
    }

    @Test
    void notOnTheRegisterIsRefused() throws Exception {
        String index = prefix + "03";
        jdbc.update("INSERT IGNORE INTO students (index_number) VALUES (?)", index);
        jdbc.update("UPDATE students SET google_sub = ? WHERE index_number = ?", "sub-" + index, index);
        long sid = jdbc.queryForObject("SELECT id FROM students WHERE index_number = ?", Long.class, index);
        String code = open(Map.of()).get("code").asString();
        checkIn(studentToken(sid, true), checkInBody(code, index, IN_LAT, IN_LNG, 10), CAMPUS_IP)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("not_enrolled"));
    }

    @Test
    void fiveFailuresLockTheStudentOutOfThatSession() throws Exception {
        String index = prefix + "04";
        long sid = student(index, "Yaw Boateng");
        String code = open(Map.of()).get("code").asString();
        String token = studentToken(sid, true);
        for (int i = 0; i < 5; i++) {
            checkIn(token, checkInBody(code, index, OUT_LAT, IN_LNG, 10), CAMPUS_IP).andExpect(status().is(422));
        }
        checkIn(token, checkInBody(code, index, IN_LAT, IN_LNG, 10), CAMPUS_IP)
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("too_many_attempts"));
        // a wrong index is still reported first (step 3 comes before the limit)
        checkIn(token, checkInBody(code, prefix + "98", IN_LAT, IN_LNG, 10), CAMPUS_IP)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("index_mismatch"));
    }

    @Test
    void parallelFailedAttemptsNeverPassTheLimit() throws Exception {
        String index = prefix + "08";
        long sid = student(index, "Ato Kwarteng");
        String code = open(Map.of()).get("code").asString();
        String token = studentToken(sid, true);
        String body = mapper.writeValueAsString(checkInBody(code, index, OUT_LAT, IN_LNG, 10));
        HttpClient client = HttpClient.newHttpClient();
        Map<Integer, AtomicInteger> statuses = new ConcurrentHashMap<>();
        try (var pool = Executors.newFixedThreadPool(12)) {
            List<Future<?>> jobs = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                jobs.add(pool.submit(() -> {
                    HttpResponse<String> res = client.send(HttpRequest.newBuilder(
                                    URI.create("http://localhost:" + port + "/api/checkin"))
                            .header("Authorization", token).header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
                    statuses.computeIfAbsent(res.statusCode(), k -> new AtomicInteger()).incrementAndGet();
                    return null;
                }));
            }
            for (Future<?> job : jobs) {
                job.get();
            }
        }
        assertThat(statuses.get(422).get()).isEqualTo(5);
        assertThat(statuses.get(429).get()).isEqualTo(7);
        assertThat(jdbc.queryForObject("SELECT failures FROM check_in_attempts WHERE student_id = ?", Integer.class, sid))
                .isEqualTo(5);
    }

    @Test
    void aCheckInThroughAStaleCachedSessionIsRefused() throws Exception {
        String index = prefix + "09";
        long sid = student(index, "Ekua Mensah");
        JsonNode s = open(Map.of());
        String code = s.get("code").asString();
        checkIn(studentToken(sid, true), checkInBody(code, index, OUT_LAT, IN_LNG, 10), CAMPUS_IP)
                .andExpect(status().is(422));   // the open session is now cached
        // closed without clearing the cache, as when a close commits while a check-in refills the cache
        jdbc.update("UPDATE lecture_sessions SET closed_at = NOW(3) WHERE id = ?", s.get("id").asLong());
        checkIn(studentToken(sid, true), checkInBody(code, index, IN_LAT, IN_LNG, 10), CAMPUS_IP)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("session_closed"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attendance WHERE student_id = ?", Integer.class, sid))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT failures FROM check_in_attempts WHERE student_id = ?", Integer.class, sid))
                .isEqualTo(1);
    }

    @Test
    void aClosedSessionAnswersSessionClosed() throws Exception {
        String index = prefix + "05";
        long sid = student(index, "Efua Asante");
        JsonNode s = open(Map.of());
        String code = s.get("code").asString();
        checkIn(studentToken(sid, true), checkInBody(code, index, OUT_LAT, IN_LNG, 10), CAMPUS_IP)
                .andExpect(status().is(422));   // fills the code cache
        mvc.perform(post("/lecture-sessions/" + s.get("id").asString() + "/close").header("Authorization", lecturer));
        checkIn(studentToken(sid, true), checkInBody(code, index, IN_LAT, IN_LNG, 10), CAMPUS_IP)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("session_closed"));
    }

    @Test
    void suspiciousCheckInsAreFlaggedNotRefused() throws Exception {
        String a = prefix + "06";
        String b = prefix + "07";
        long sa = student(a, "Kofi Adjei");
        long sb = student(b, "Akua Darko");
        JsonNode s = open(Map.of());
        String id = s.get("id").asString();
        checkIn(studentToken(sa, true), checkInBody(s.get("code").asString(), a, IN_LAT, IN_LNG, 35), "41.66.1.2")
                .andExpect(status().isCreated());
        String code2 = reopenWithShortWindow();
        checkIn(studentToken(sb, true), checkInBody(code2, b, IN_LAT, IN_LNG, 10), "192.168.4.4")
                .andExpect(status().isCreated());

        assertThat(jdbc.queryForObject("SELECT flags FROM attendance WHERE student_id = ? AND lecture_session_id = ?",
                String.class, sa, Long.valueOf(id))).isEqualTo("off_campus_ip,low_accuracy");
        assertThat(jdbc.queryForObject("SELECT flags FROM attendance WHERE student_id = ?", String.class, sb))
                .isEqualTo("last_minute");

        JsonNode flagged = json(mvc.perform(get("/lecture-sessions/" + id + "/check-ins").param("flagged", "true")
                .header("Authorization", lecturer)).andExpect(status().isOk()));
        assertThat(flagged.get("items").size()).isEqualTo(1);
        JsonNode item = flagged.get("items").get(0);
        assertThat(item.get("name").asString()).isEqualTo("Kofi Adjei");
        assertThat(item.get("flags").size()).isEqualTo(2);
        assertThat(item.has("ip")).isFalse();
        assertThat(item.has("lat")).isFalse();
    }

    @Test
    void identicalRawCoordinatesAreFlaggedForBothStudents() throws Exception {
        String a = prefix + "21";
        String b = prefix + "22";
        String c = prefix + "23";
        long sa = student(a, "Yaw Boateng");
        long sb = student(b, "Esi Owusu");
        long sc = student(c, "Ama Serwaa");
        JsonNode s = open(Map.of());
        String code = s.get("code").asString();
        long id = Long.parseLong(s.get("id").asString());
        double lat = IN_LAT + 0.0001234567;
        double lng = IN_LNG - 0.0000765432;
        checkIn(studentToken(sa, true), checkInBody(code, a, lat, lng, 9.7), CAMPUS_IP).andExpect(status().isCreated());
        // the same raw point from another student: accepted, and both are flagged
        checkIn(studentToken(sb, true), checkInBody(code, b, lat, lng, 12.1), CAMPUS_IP).andExpect(status().isCreated());
        // a point that only matches after rounding to 3 decimals is not the same point
        checkIn(studentToken(sc, true), checkInBody(code, c, lat + 0.0000001, lng, 9.7), CAMPUS_IP)
                .andExpect(status().isCreated());

        String sql = "SELECT flags FROM attendance WHERE student_id = ? AND lecture_session_id = ?";
        assertThat(jdbc.queryForObject(sql, String.class, sa, id)).isEqualTo("same_coordinates");
        assertThat(jdbc.queryForObject(sql, String.class, sb, id)).isEqualTo("same_coordinates");
        assertThat(jdbc.queryForObject(sql, String.class, sc, id)).isEqualTo("");
        // the stored locations are the rounded ones; the raw values are not kept
        assertThat(jdbc.queryForObject("SELECT COUNT(DISTINCT lat, lng) FROM attendance WHERE lecture_session_id = ?",
                Integer.class, id)).isEqualTo(1);

        JsonNode flagged = json(mvc.perform(get("/lecture-sessions/" + id + "/check-ins").param("flagged", "true")
                .header("Authorization", lecturer)).andExpect(status().isOk()));
        assertThat(flagged.get("items")).extracting(i -> i.get("flags").get(0).asString())
                .containsOnly("same_coordinates");
        assertThat(flagged.get("items").size()).isEqualTo(2);
    }

    @Test
    void madeUpLookingAccuracyIsFlaggedNotRefused() throws Exception {
        JsonNode s = open(Map.of());
        String code = s.get("code").asString();
        long id = Long.parseLong(s.get("id").asString());
        // under 3 m, or a whole number of 5 m or less → flagged; anything else → not
        double[] accuracies = {2.9, 0.5, 4, 5, 3, 3.5, 5.5, 6, 10};
        boolean[] flagged = {true, true, true, true, true, false, false, false, false};
        for (int i = 0; i < accuracies.length; i++) {
            String index = prefix + "3" + i;
            long sid = student(index, "Student " + i);
            // a different point each, so same_coordinates doesn't mix in
            checkIn(studentToken(sid, true), checkInBody(code, index, IN_LAT + i * 0.00001, IN_LNG, accuracies[i]),
                    CAMPUS_IP).andExpect(status().isCreated());
            String flags = jdbc.queryForObject("SELECT flags FROM attendance WHERE student_id = ? "
                    + "AND lecture_session_id = ?", String.class, sid, id);
            assertThat(flags).as("accuracy %s", accuracies[i]).isEqualTo(flagged[i] ? "suspicious_accuracy" : "");
        }
        assertThat(CheckInService.suspiciousAccuracy(4.0)).isTrue();
        assertThat(CheckInService.suspiciousAccuracy(4.01)).isFalse();
        assertThat(CheckInService.suspiciousAccuracy(2.999)).isTrue();
    }

    /** Closes the course's open session and opens another whose window ends 30 s from now (before any lookup). */
    private String reopenWithShortWindow() throws Exception {
        for (JsonNode s : json(mvc.perform(get("/lecture-sessions").param("status", "open")
                .param("courseId", String.valueOf(courseId)).header("Authorization", lecturer))).get("items")) {
            mvc.perform(post("/lecture-sessions/" + s.get("id").asString() + "/close").header("Authorization", lecturer))
                    .andExpect(status().isOk());
        }
        JsonNode s = open(Map.of("windowMinutes", 2));
        jdbc.update("UPDATE lecture_sessions SET closes_at = NOW(3) + INTERVAL 30 SECOND WHERE id = ?",
                s.get("id").asLong());
        return s.get("code").asString();
    }

    // ── manual attendance ──

    @Test
    void lecturersMarkAndOverrideWithAReasonAndAnAudit() throws Exception {
        String present = prefix + "10";
        String absent = prefix + "11";
        long sp = student(present, "Esi Quaye");
        student(absent, "Nana Ofori");
        JsonNode s = open(Map.of());
        String id = s.get("id").asString();
        checkIn(studentToken(sp, true), checkInBody(s.get("code").asString(), present, IN_LAT, IN_LNG, 10), CAMPUS_IP)
                .andExpect(status().isCreated());

        send(post("/lecture-sessions/" + id + "/check-ins/manual"), lecturer,
                Map.of("indexNumber", absent, "status", "excused", "reason", "Medical note seen"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.source").value("manual"))
                .andExpect(jsonPath("$.status").value("excused"))
                .andExpect(jsonPath("$.accuracyM").doesNotExist())
                .andExpect(jsonPath("$.reason").value("Medical note seen"))
                .andExpect(jsonPath("$.markedBy").value("Test Lecturer"));
        send(post("/lecture-sessions/" + id + "/check-ins/manual"), lecturer,
                Map.of("indexNumber", absent, "status", "present", "reason", "Second try"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("already_checked_in"));
        send(post("/lecture-sessions/" + id + "/check-ins/manual"), lecturer,
                Map.of("indexNumber", "NOPE" + prefix, "status", "present", "reason", "Was there"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("not_enrolled"));
        send(post("/lecture-sessions/" + id + "/check-ins/manual"), lecturer,
                Map.of("indexNumber", absent, "status", "present", "reason", "no"))
                .andExpect(status().isBadRequest());
        send(post("/lecture-sessions/" + id + "/check-ins/manual"), otherLecturer,
                Map.of("indexNumber", absent, "status", "present", "reason", "Was there"))
                .andExpect(status().isNotFound());

        send(put("/lecture-sessions/" + id + "/check-ins/" + sp), admin,
                Map.of("status", "absent", "reason", "Left after check-in"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("absent"))
                .andExpect(jsonPath("$.source").value("manual"))
                .andExpect(jsonPath("$.accuracyM").value(10.0));
        send(put("/lecture-sessions/" + id + "/check-ins/999999"), lecturer,
                Map.of("status", "absent", "reason", "Left early"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("attendance_not_found"));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE target = ? AND action IN "
                + "('attendance.manual', 'attendance.override')", Integer.class, "lecture_session:" + id)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT reason FROM audit_log WHERE target = ? AND action = 'attendance.override'",
                String.class, "lecture_session:" + id)).isEqualTo("Left after check-in");

        JsonNode list = json(mvc.perform(get("/lecture-sessions/" + id + "/check-ins").param("limit", "1")
                .header("Authorization", lecturer)).andExpect(status().isOk()));
        assertThat(list.get("items").get(0).get("indexNumber").asString()).isEqualTo(present);
        assertThat(list.get("nextCursor").isNull()).isFalse();
        JsonNode view = json(mvc.perform(get("/lecture-sessions/" + id).header("Authorization", lecturer)));
        assertThat(view.get("checkedIn").asInt()).isZero();
        assertThat(view.get("registerSize").asInt()).isEqualTo(2);
    }

    // ── stream tickets and the live view ──

    @Test
    void ticketsAreBoundToTheCallerAndTheStream() throws Exception {
        String id = open(Map.of()).get("id").asString();
        send(post("/stream-tickets"), otherLecturer, Map.of("stream", "lecture", "id", id))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("forbidden"));
        send(post("/stream-tickets"), studentToken(student(prefix + "20", "Adwoa"), true),
                Map.of("stream", "lecture", "id", id)).andExpect(status().isForbidden());
        send(post("/stream-tickets"), lecturer, Map.of("stream", "lecture", "id", "999999"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("lecture_session_not_found"));
        send(post("/stream-tickets"), lecturer, Map.of("stream", "radio", "id", id))
                .andExpect(status().isBadRequest());

        // an older, closed session of the same course
        mvc.perform(post("/lecture-sessions/" + id + "/close").header("Authorization", lecturer));
        String newer = open(Map.of()).get("id").asString();
        String ticket = json(send(post("/stream-tickets"), admin, Map.of("stream", "lecture", "id", newer))
                .andExpect(status().isCreated())).get("ticket").asString();
        HttpResponse<String> wrong = http("/lecture-sessions/" + id + "/live?ticket=" + ticket);
        assertThat(wrong.statusCode()).isEqualTo(403);
        assertThat(wrong.body()).contains("forbidden");
        HttpResponse<String> reused = http("/lecture-sessions/" + newer + "/live?ticket=" + ticket);
        assertThat(reused.statusCode()).isEqualTo(401);
        assertThat(reused.body()).contains("ticket_invalid");
        assertThat(http("/lecture-sessions/" + newer + "/live").statusCode()).isEqualTo(401);
    }

    private HttpResponse<String> http(String path) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api" + path))
                .timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void theLiveStreamSendsSnapshotsAndEndsAfterClose() throws Exception {
        String index = prefix + "30";
        long sid = student(index, "Kojo Antwi");
        JsonNode s = open(Map.of());
        String id = s.get("id").asString();
        String ticket = json(send(post("/stream-tickets"), lecturer, Map.of("stream", "lecture", "id", id))
                .andExpect(status().isCreated())).get("ticket").asString();

        HttpResponse<java.io.InputStream> stream = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/lecture-sessions/" + id
                        + "/live?ticket=" + ticket)).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        assertThat(stream.statusCode()).isEqualTo(200);
        assertThat(stream.headers().firstValue("content-type").orElse("")).startsWith("text/event-stream");

        List<JsonNode> snapshots = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream.body(), StandardCharsets.UTF_8))) {
            String line;
            boolean checkedIn = false;
            boolean closed = false;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("data:")) {
                    continue;
                }
                JsonNode snap = mapper.readTree(line.substring(5));
                snapshots.add(snap);
                if (!checkedIn) {
                    checkIn(studentToken(sid, true), checkInBody(s.get("code").asString(), index, IN_LAT, IN_LNG, 40),
                            "8.8.8.8").andExpect(status().isCreated());
                    checkedIn = true;
                } else if (snap.get("checkedIn").asInt() == 1 && !closed) {
                    mvc.perform(post("/lecture-sessions/" + id + "/close").header("Authorization", lecturer));
                    closed = true;
                }
                if (snapshots.size() > 20) {
                    break;
                }
            }
        }
        JsonNode firstSnap = snapshots.getFirst();
        assertThat(firstSnap.get("checkedIn").asInt()).isZero();
        assertThat(firstSnap.get("code").asString()).isEqualTo(s.get("code").asString());
        assertThat(snapshots).anySatisfy(x -> {
            assertThat(x.get("checkedIn").asInt()).isEqualTo(1);
            assertThat(x.get("flagged").asInt()).isEqualTo(1);
            assertThat(x.get("flags").get(0).get("name").asString()).isEqualTo("Kojo Antwi");
        });
        JsonNode last = snapshots.getLast();
        assertThat(last.get("status").asString()).isEqualTo("closed");
        assertThat(last.get("quiz").isNull()).isTrue();
        assertThat(snapshots.size()).isLessThanOrEqualTo(20);   // the stream ended by itself
    }

    // ── load ──

    @Test
    void fiveHundredStudentsCheckingInAtOnceLeaveNoDuplicates() throws Exception {
        int n = 500;
        List<String> indexes = new ArrayList<>();
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String index = prefix + String.format("L%03d", i);
            indexes.add(index);
            rows.add(new Object[]{courseId, "Student " + i, "R" + index, index});
        }
        jdbc.batchUpdate("INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, ?, ?, ?)", rows);
        jdbc.batchUpdate("INSERT IGNORE INTO students (index_number, google_sub) VALUES (?, ?)",
                indexes.stream().map(i -> new Object[]{i, "sub-" + i}).toList());
        Map<String, Long> ids = new HashMap<>();
        jdbc.query("SELECT id, index_number FROM students WHERE index_number LIKE ?",
                rs -> {
                    ids.put(rs.getString(2), rs.getLong(1));
                }, prefix + "L%");
        JsonNode s = open(Map.of());
        String code = s.get("code").asString();

        HttpClient client = HttpClient.newBuilder().executor(Executors.newVirtualThreadPerTaskExecutor()).build();
        Map<Integer, AtomicInteger> statuses = new ConcurrentHashMap<>();
        long started = System.nanoTime();
        try (var pool = Executors.newFixedThreadPool(64)) {
            List<Future<?>> jobs = new ArrayList<>();
            for (String index : indexes) {
                String token = studentToken(ids.get(index), true);
                String body = mapper.writeValueAsString(checkInBody(code, index, IN_LAT, IN_LNG, 15));
                for (int copy = 0; copy < 2; copy++) {   // every student taps twice
                    jobs.add(pool.submit(() -> {
                        HttpResponse<String> res = client.send(HttpRequest.newBuilder(
                                        URI.create("http://localhost:" + port + "/api/checkin"))
                                .header("Authorization", token).header("Content-Type", "application/json")
                                .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                                HttpResponse.BodyHandlers.ofString());
                        statuses.computeIfAbsent(res.statusCode(), k -> new AtomicInteger()).incrementAndGet();
                        return null;
                    }));
                }
            }
            for (Future<?> job : jobs) {
                job.get();
            }
        }
        Duration took = Duration.ofNanos(System.nanoTime() - started);

        assertThat(statuses.get(201).get()).isEqualTo(n);
        assertThat(statuses.get(409).get()).isEqualTo(n);
        assertThat(statuses.keySet()).containsOnly(201, 409);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attendance WHERE lecture_session_id = ?", Integer.class,
                s.get("id").asLong())).isEqualTo(n);
        assertThat(jdbc.queryForObject("SELECT COUNT(DISTINCT student_id) FROM attendance WHERE lecture_session_id = ?",
                Integer.class, s.get("id").asLong())).isEqualTo(n);
        assertThat(took).isLessThan(Duration.ofMinutes(2));
    }
}
