package com.quiz.identity;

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
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B44: the admin student directory (filters, sort, paging), the detail page and password-confirmed actions. */
class AdminStudentDirectoryApiTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;

    String adminBearer;
    long lecturerId;
    long venueId;
    long courseId;
    String courseCode;
    String suffix;

    @BeforeEach
    void setUp() {
        adminBearer = TestAuth.adminBearer(jwt, jdbc);
        lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b44"), "pw-123456789");
        suffix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        jdbc.update("INSERT INTO venues (name, area) VALUES (?, ST_GeomFromText('POLYGON((0 0,0 1,1 1,1 0,0 0))', 4326))",
                "Hall " + suffix);
        venueId = jdbc.queryForObject("SELECT id FROM venues WHERE name = ?", Long.class, "Hall " + suffix);
        courseCode = "DIR " + suffix;
        courseId = course(courseCode);
    }

    // ── helpers ──

    private long course(String code) {
        jdbc.update("INSERT INTO courses (code, title, term, created_by) VALUES (?, ?, '2026/27', ?)", code,
                "Title of " + code, lecturerId);
        TestAuth.teach(jdbc, code);
        return jdbc.queryForObject("SELECT id FROM courses WHERE code = ?", Long.class, code);
    }

    /** A student on the course's register with this name; returns the student id. */
    private long student(String index, String name, long course) {
        jdbc.update("INSERT IGNORE INTO students (index_number) VALUES (?)", index);
        jdbc.update("INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, ?, ?, ?)", course,
                name, "REF-" + index, index);
        return jdbc.queryForObject("SELECT id FROM students WHERE index_number = ?", Long.class, index);
    }

    private long lecture(long course, Instant opensAt) {
        jdbc.update("INSERT INTO lecture_sessions (course_id, venue_id, code, opened_by, opens_at, closes_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?)", course, venueId,
                UUID.randomUUID().toString().substring(0, 6).toUpperCase(), lecturerId, Timestamp.from(opensAt),
                Timestamp.from(opensAt.plusSeconds(600)));
        return jdbc.queryForObject("SELECT MAX(id) FROM lecture_sessions WHERE course_id = ?", Long.class, course);
    }

    private void mark(long lecture, long student, String status, String source, String flags, Instant at) {
        jdbc.update("INSERT INTO attendance (lecture_session_id, student_id, status, source, flags, created_at) "
                + "VALUES (?, ?, ?, ?, ?, ?)", lecture, student, status, source, flags, Timestamp.from(at));
    }

    private static Instant daysAgo(int days) {
        return Instant.now().minus(days, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
    }

    private JsonNode body(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private JsonNode list(Map<String, String> params) throws Exception {
        MockHttpServletRequestBuilder req = get("/admin/students").header("Authorization", adminBearer);
        params.forEach(req::param);
        return body(mvc.perform(req).andExpect(status().isOk()));
    }

    /** Every index on every page, following cursors. */
    private List<String> allIndexes(Map<String, String> params, int limit) throws Exception {
        List<String> out = new ArrayList<>();
        String cursor = null;
        do {
            Map<String, String> p = new java.util.HashMap<>(params);
            p.put("limit", String.valueOf(limit));
            if (cursor != null) {
                p.put("cursor", cursor);
            }
            JsonNode page = list(p);
            page.get("items").forEach(i -> out.add(i.get("indexNumber").asString()));
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
        } while (cursor != null);
        return out;
    }

    private ResultActions action(String path, String bearer, Object payload, String remoteAddr) throws Exception {
        return mvc.perform(post(path).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(payload)).with(r -> {
                    r.setRemoteAddr(remoteAddr);
                    return r;
                }));
    }

    // ── the list ──

    @Test
    void withNoFilterTheListHasEveryStudentOnceAndPagesStably() throws Exception {
        student("D1" + suffix, "Abena", courseId);
        student("D2" + suffix, "Kwame", courseId);
        List<String> listed = allIndexes(Map.of(), 200);
        List<String> expected = jdbc.queryForList("SELECT index_number FROM students ORDER BY index_number",
                String.class);
        assertThat(listed).containsExactlyElementsOf(expected);
        assertThat(new HashSet<>(listed)).hasSize(listed.size());
        // small pages give the same rows in the same order
        assertThat(allIndexes(Map.of(), 7)).containsExactlyElementsOf(expected);
    }

    @Test
    void eachFilterNarrowsTheList() throws Exception {
        long otherCourse = course("OTH " + suffix);
        student("F1" + suffix, "Esi Owusu", courseId);
        student("F2" + suffix, "Yaw Darko", courseId);
        student("F3" + suffix, "Esi Asante", otherCourse);
        jdbc.update("INSERT INTO classes (name, created_by) VALUES (?, ?)", "CL " + suffix, lecturerId);
        long classId = jdbc.queryForObject("SELECT id FROM classes WHERE name = ?", Long.class, "CL " + suffix);
        for (String i : List.of("F2" + suffix, "F3" + suffix)) {
            jdbc.update("INSERT INTO class_members (class_id, name, ref_id, index_number) VALUES (?, 'N', ?, ?)",
                    classId, "R" + i, i);
        }

        assertThat(allIndexes(Map.of("courseId", String.valueOf(courseId)), 200))
                .containsExactly("F1" + suffix, "F2" + suffix);
        assertThat(allIndexes(Map.of("classId", String.valueOf(classId)), 200))
                .containsExactly("F2" + suffix, "F3" + suffix);
        assertThat(allIndexes(Map.of("classId", String.valueOf(classId), "courseId", String.valueOf(courseId)), 200))
                .containsExactly("F2" + suffix);
        assertThat(allIndexes(Map.of("q", "Esi", "courseId", String.valueOf(courseId)), 200))
                .containsExactly("F1" + suffix);
        assertThat(allIndexes(Map.of("courseId", "999999999"), 200)).isEmpty();

        mvc.perform(get("/admin/students").param("classId", "abc").header("Authorization", adminBearer))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
        mvc.perform(get("/admin/students").param("sort", "ref").header("Authorization", adminBearer))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
        mvc.perform(get("/admin/students").param("order", "up").header("Authorization", adminBearer))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
        mvc.perform(get("/admin/students").param("q", "E").header("Authorization", adminBearer))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
    }

    @Test
    void sortAndOrderWorkWithTiesByIndexAndPagingIsStableUnderEachSort() throws Exception {
        // a: 100 %, b: 50 %, c: 50 %, d: no lecture counted (only excused), e: name tie with a
        String a = "S1" + suffix, b = "S2" + suffix, c = "S3" + suffix, d = "S4" + suffix, e = "S5" + suffix;
        long sa = student(a, "Zara", courseId);
        long sb = student(b, "Mensah", courseId);
        long sc = student(c, "Adjei", courseId);
        long sd = student(d, "Boateng", courseId);
        long se = student(e, "Zara", courseId);
        long l1 = lecture(courseId, daysAgo(3));
        long l2 = lecture(courseId, daysAgo(2));
        mark(l1, sa, "present", "checkin", "", daysAgo(3));
        mark(l2, sa, "present", "checkin", "low_accuracy", daysAgo(2));
        mark(l1, sb, "present", "checkin", "", daysAgo(3));
        mark(l2, sc, "present", "manual", "", daysAgo(2));
        mark(l1, sd, "excused", "manual", "", daysAgo(3));
        mark(l2, sd, "excused", "manual", "", daysAgo(2));
        mark(l1, se, "absent", "manual", "", daysAgo(3));
        mark(l2, se, "present", "checkin", "", daysAgo(2));   // e: 50 %
        String course = String.valueOf(courseId);

        assertThat(allIndexes(Map.of("courseId", course), 200)).containsExactly(a, b, c, d, e);
        assertThat(allIndexes(Map.of("courseId", course, "order", "desc"), 200)).containsExactly(e, d, c, b, a);
        assertThat(allIndexes(Map.of("courseId", course, "sort", "name"), 200)).containsExactly(c, d, b, a, e);
        assertThat(allIndexes(Map.of("courseId", course, "sort", "name", "order", "desc"), 200))
                .containsExactly(a, e, b, d, c);
        // lowest first; ties by index; no % last in both directions
        assertThat(allIndexes(Map.of("courseId", course, "sort", "attendance"), 200))
                .containsExactly(b, c, e, a, d);
        assertThat(allIndexes(Map.of("courseId", course, "sort", "attendance", "order", "desc"), 200))
                .containsExactly(a, b, c, e, d);

        for (String sort : List.of("index", "name", "attendance")) {
            for (String order : List.of("asc", "desc")) {
                Map<String, String> p = Map.of("courseId", course, "sort", sort, "order", order);
                assertThat(allIndexes(p, 1)).as(sort + " " + order).containsExactlyElementsOf(allIndexes(p, 200));
                assertThat(allIndexes(p, 2)).as(sort + " " + order).containsExactlyElementsOf(allIndexes(p, 200));
            }
        }

        // a cursor made for one sort can't be used with another
        String cursor = list(Map.of("courseId", course, "sort", "name", "limit", "1")).get("nextCursor").asString();
        mvc.perform(get("/admin/students").param("courseId", course).param("sort", "attendance")
                        .param("cursor", cursor).header("Authorization", adminBearer))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_cursor"));
        mvc.perform(get("/admin/students").param("courseId", course).param("sort", "name").param("order", "desc")
                        .param("cursor", cursor).header("Authorization", adminBearer))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_cursor"));
    }

    @Test
    void attendancePercentLeavesOutExcusedAndIsNullWhenNoLectureWasHeld() throws Exception {
        String a = "P1" + suffix, n = "P2" + suffix;
        long sa = student(a, "Ama", courseId);
        student(n, "Nana", course("NEW " + suffix));
        long l1 = lecture(courseId, daysAgo(4));
        long l2 = lecture(courseId, daysAgo(3));
        long l3 = lecture(courseId, daysAgo(2));
        lecture(courseId, Instant.now().plus(2, ChronoUnit.DAYS));   // not held yet: doesn't count
        mark(l1, sa, "present", "checkin", "", daysAgo(4));
        mark(l2, sa, "excused", "manual", "", daysAgo(3));
        // l3: no record = absent
        assertThat(l3).isPositive();

        JsonNode page = list(Map.of("q", a));
        assertThat(page.at("/items/0/attendancePercent").decimalValue()).isEqualByComparingTo("50.0");
        // the other student's course has no lecture held (none at all)
        JsonNode none = list(Map.of("q", n));
        assertThat(none.at("/items/0/indexNumber").asString()).isEqualTo(n);
        assertThat(none.at("/items/0/attendancePercent").isNull()).isTrue();
    }

    // ── the detail page ──

    @Test
    void theDetailHasEverythingAndNeverTheRefId() throws Exception {
        String index = "X1" + suffix;
        long st = student(index, "Kojo Antwi", courseId);
        long second = course("SEC " + suffix);
        jdbc.update("INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, 'Kojo Antwi', ?, ?)",
                second, "REF-" + index, index);
        jdbc.update("UPDATE students SET google_sub = ?, display_name = 'Kojo', ref_hash = ?, linked_at = NOW(3) "
                + "WHERE id = ?", "g-" + suffix, StudentLinkLookup.refHash(index, "REF-" + index), st);
        jdbc.update("INSERT INTO classes (name, created_by) VALUES (?, ?)", "CS " + suffix, lecturerId);
        long classId = jdbc.queryForObject("SELECT id FROM classes WHERE name = ?", Long.class, "CS " + suffix);
        jdbc.update("INSERT INTO class_members (class_id, name, ref_id, index_number) VALUES (?, 'Kojo', ?, ?)",
                classId, "REF-" + index, index);
        jdbc.update("INSERT INTO passkeys (student_id, credential_id, attested_credential, label, last_used_at) "
                + "VALUES (?, ?, X'00', 'Phone', NOW(3))", st, "cred-" + suffix);
        jdbc.update("INSERT INTO push_subscriptions (owner_role, owner_id, endpoint, p256dh, auth) "
                + "VALUES ('STUDENT', ?, ?, 'p', 'a')", st, "https://push.example/" + suffix);

        long l1 = lecture(courseId, daysAgo(5));
        long l2 = lecture(courseId, daysAgo(4));
        long l3 = lecture(courseId, daysAgo(3));
        mark(l1, st, "present", "checkin", "low_accuracy,last_minute", daysAgo(5));
        mark(l2, st, "excused", "manual", "", daysAgo(4));
        assertThat(l3).isPositive();

        // a quiz run on l1: served 2 questions, 1 correct; another student's answers don't count
        jdbc.update("INSERT INTO quizzes (title, owner, course_id, status, updated_at) "
                + "VALUES ('Week 1 quiz', '', ?, 'ready', CURRENT_TIMESTAMP(3))", courseId);
        long quizId = jdbc.queryForObject("SELECT MAX(id) FROM quizzes WHERE course_id = ?", Long.class, courseId);
        for (int i = 1; i <= 3; i++) {
            jdbc.update("INSERT INTO questions (quiz_id, lap, position, topic, text, options, correct_option, status) "
                    + "VALUES (?, 1, ?, 'T', ?, JSON_OBJECT('A','a','B','b','C','c','D','d'), 'A', 'approved')",
                    quizId, i, "Q" + i);
        }
        List<Long> q = jdbc.queryForList("SELECT id FROM questions WHERE quiz_id = ? ORDER BY position", Long.class,
                quizId);
        jdbc.update("INSERT INTO quiz_runs (quiz_id, lecture_session_id, laps, unlocked_lap, lap_released_at) "
                + "VALUES (?, ?, 1, 1, NOW(3))", quizId, l1);
        long runId = jdbc.queryForObject("SELECT id FROM quiz_runs WHERE lecture_session_id = ?", Long.class, l1);
        jdbc.update("INSERT INTO served_laps (run_id, student_id, lap, served_at) VALUES (?, ?, 1, NOW(3))", runId, st);
        for (int i = 0; i < 2; i++) {
            jdbc.update("INSERT INTO served_questions (run_id, student_id, lap, number, question_id) "
                    + "VALUES (?, ?, 1, ?, ?)", runId, st, i + 1, q.get(i));
        }
        jdbc.update("INSERT INTO run_answers (run_id, student_id, question_id, lap, chosen, time_ms, correct, "
                + "received_at) VALUES (?, ?, ?, 1, 'A', 3000, TRUE, NOW(3))", runId, st, q.get(0));
        jdbc.update("INSERT INTO run_answers (run_id, student_id, question_id, lap, chosen, time_ms, correct, "
                + "received_at) VALUES (?, ?, ?, 1, 'B', 3000, FALSE, NOW(3))", runId, st, q.get(1));

        // history: an admin action on the student, a lecturer's manual mark naming them, a system row; the
        // student's own action and a row about someone else are left out
        long admin = TestAuth.adminId(jdbc);
        audit("LECTURER", String.valueOf(admin), "student.passkeys_reset", "student:" + st, "confirmed with admin password",
                null, daysAgo(2));
        audit("LECTURER", String.valueOf(lecturerId), "attendance.manual", "lecture_session:" + l2, "Clinic",
                "{\"studentId\": " + st + ", \"status\": \"excused\"}", daysAgo(1));
        audit("SYSTEM", null, "student.unlink", "student:" + st, "auto", null, daysAgo(3));
        audit("STUDENT", String.valueOf(st), "passkey.remove", "passkey:1", "mine",
                "{\"studentId\": " + st + "}", daysAgo(1));
        audit("LECTURER", String.valueOf(lecturerId), "attendance.manual", "lecture_session:" + l2, "Other",
                "{\"studentId\": " + (st + 1_000_000) + "}", daysAgo(1));

        String raw = mvc.perform(get("/admin/students/" + st).header("Authorization", adminBearer))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(raw).doesNotContain("REF-" + index).doesNotContainIgnoringCase("refId")
                .doesNotContain("refHash").doesNotContain("g-" + suffix);
        JsonNode d = mapper.readTree(raw);

        assertThat(d.at("/account/studentId").asString()).isEqualTo(String.valueOf(st));
        assertThat(d.at("/account/linked").asBoolean()).isTrue();
        assertThat(d.at("/account/passkeyCount").asInt()).isEqualTo(1);
        assertThat(d.at("/account/attendancePercent").decimalValue()).isEqualByComparingTo("50.0");
        assertThat(d.at("/classes/0/id").asString()).isEqualTo(String.valueOf(classId));
        assertThat(d.at("/classes/0/name").asString()).isEqualTo("CS " + suffix);
        assertThat(d.at("/devices/0/label").asString()).isEqualTo("Phone");
        assertThat(d.at("/devices/0/lastUsedAt").isNull()).isFalse();
        assertThat(d.get("notificationDevices").asInt()).isEqualTo(1);

        assertThat(d.get("attendance")).hasSize(2);
        JsonNode first = d.get("attendance").get(0);   // "DIR …" sorts before "SEC …"
        assertThat(first.get("courseId").asString()).isEqualTo(String.valueOf(courseId));
        assertThat(first.get("courseCode").asString()).isEqualTo(courseCode);
        assertThat(first.get("courseTitle").asString()).isEqualTo("Title of " + courseCode);
        assertThat(first.get("held").asInt()).isEqualTo(3);
        assertThat(first.get("attended").asInt()).isEqualTo(1);
        assertThat(first.get("excused").asInt()).isEqualTo(1);
        assertThat(first.get("percent").decimalValue()).isEqualByComparingTo("50.0");
        assertThat(d.at("/attendance/1/held").asInt()).isZero();
        assertThat(d.at("/attendance/1/percent").isNull()).isTrue();

        assertThat(d.get("recentCheckIns")).hasSize(2);
        assertThat(d.at("/recentCheckIns/0/lectureSessionId").asString()).isEqualTo(String.valueOf(l2));
        assertThat(d.at("/recentCheckIns/0/status").asString()).isEqualTo("excused");
        assertThat(d.at("/recentCheckIns/0/source").asString()).isEqualTo("manual");
        assertThat(d.at("/recentCheckIns/0/flags")).isEmpty();
        assertThat(d.at("/recentCheckIns/1/courseCode").asString()).isEqualTo(courseCode);
        assertThat(d.at("/recentCheckIns/1/flags/0").asString()).isEqualTo("low_accuracy");
        assertThat(d.at("/recentCheckIns/1/flags/1").asString()).isEqualTo("last_minute");

        assertThat(d.get("quizResults")).hasSize(1);
        assertThat(d.at("/quizResults/0/runId").asString()).isEqualTo(String.valueOf(runId));
        assertThat(d.at("/quizResults/0/quizTitle").asString()).isEqualTo("Week 1 quiz");
        assertThat(d.at("/quizResults/0/courseCode").asString()).isEqualTo(courseCode);
        assertThat(d.at("/quizResults/0/correct").asInt()).isEqualTo(1);
        assertThat(d.at("/quizResults/0/total").asInt()).isEqualTo(2);

        assertThat(d.get("history")).hasSize(3);
        assertThat(d.at("/history/0/action").asString()).isEqualTo("attendance.manual");
        assertThat(d.at("/history/0/actor").asString()).isEqualTo("Test Lecturer");
        assertThat(d.at("/history/0/reason").asString()).isEqualTo("Clinic");
        assertThat(d.at("/history/1/action").asString()).isEqualTo("student.passkeys_reset");
        assertThat(d.at("/history/2/actor").asString()).isEqualTo("SYSTEM");
    }

    private void audit(String type, String id, String action, String target, String reason, String details,
                       Instant at) {
        jdbc.update("INSERT INTO audit_log (actor_type, actor_id, action, target, reason, details, created_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)", type, id, action, target, reason, details, Timestamp.from(at));
    }

    @Test
    void theDetailListsAreCapped() throws Exception {
        long st = student("C1" + suffix, "Capped", courseId);
        jdbc.update("INSERT INTO quizzes (title, owner, course_id, status, updated_at) "
                + "VALUES ('Cap quiz', '', ?, 'ready', CURRENT_TIMESTAMP(3))", courseId);
        long quizId = jdbc.queryForObject("SELECT MAX(id) FROM quizzes WHERE course_id = ?", Long.class, courseId);
        for (int i = 0; i < 101; i++) {
            long l = lecture(courseId, daysAgo(200 - i));
            if (i < 21) {
                mark(l, st, "present", "checkin", "", daysAgo(200 - i));
            }
            jdbc.update("INSERT INTO quiz_runs (quiz_id, lecture_session_id, laps, unlocked_lap, lap_released_at) "
                    + "VALUES (?, ?, 1, 1, NOW(3))", quizId, l);
            jdbc.update("INSERT INTO served_laps (run_id, student_id, lap, served_at) "
                    + "SELECT id, ?, 1, NOW(3) FROM quiz_runs WHERE lecture_session_id = ?", st, l);
        }
        for (int i = 0; i < 51; i++) {
            audit("LECTURER", String.valueOf(lecturerId), "student.unlink", "student:" + st, "r" + i, null,
                    daysAgo(60 - i));
        }
        mvc.perform(get("/admin/students/" + st).header("Authorization", adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recentCheckIns.length()").value(20))
                .andExpect(jsonPath("$.history.length()").value(50))
                .andExpect(jsonPath("$.history[0].reason").value("r50"))
                .andExpect(jsonPath("$.quizResults.length()").value(100));
    }

    @Test
    void anUnknownStudentIsNotFound() throws Exception {
        mvc.perform(get("/admin/students/999999999").header("Authorization", adminBearer))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("student_not_found"));
        mvc.perform(get("/admin/students/abc").header("Authorization", adminBearer))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("student_not_found"));
    }

    // ── password-confirmed actions ──

    /** A linked student with one passkey and a live refresh token. */
    private long linkedWithPasskey(String index) {
        long st = student(index, "Efua", courseId);
        jdbc.update("UPDATE students SET google_sub = ?, display_name = 'Efua', linked_at = NOW(3) WHERE id = ?",
                "g-" + index, st);
        jdbc.update("INSERT INTO passkeys (student_id, credential_id, attested_credential, label) "
                + "VALUES (?, ?, X'00', 'Phone')", st, "cred-" + index);
        return st;
    }

    @Test
    void aWrongPasswordChangesNothingAndTheRightOneIsAuditedWithoutIt() throws Exception {
        long st = linkedWithPasskey("W1" + suffix);
        long passkey = jdbc.queryForObject("SELECT id FROM passkeys WHERE student_id = ?", Long.class, st);
        String wrong = "wrong-" + suffix;
        String addr = "10.44.0.1";
        for (String path : List.of("/unlink", "/passkeys/reset", "/passkeys/" + passkey + "/remove")) {
            action("/admin/students/" + st + path, adminBearer, Map.of("password", wrong), addr)
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("password_incorrect"));
            action("/admin/students/" + st + path, adminBearer, Map.of(), addr)
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
            action("/admin/students/" + st + path, adminBearer, Map.of("reason", "old style body"), addr)
                    .andExpect(status().isBadRequest());
        }
        // checked before the student is even looked up
        action("/admin/students/999999999/unlink", adminBearer, Map.of("password", wrong), addr)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("password_incorrect"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM passkeys WHERE student_id = ?", Integer.class, st))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT google_sub IS NOT NULL FROM students WHERE id = ?", Boolean.class, st))
                .isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE target IN (?, ?)", Integer.class,
                "student:" + st, "passkey:" + passkey)).isZero();

        String right = MariaDbTestBase.TEST_ADMIN_PASSWORD;
        action("/admin/students/" + st + "/passkeys/" + passkey + "/remove", adminBearer, Map.of("password", right),
                addr).andExpect(status().isOk()).andExpect(jsonPath("$.passkeyCount").value(0));
        action("/admin/students/" + st + "/passkeys/reset", adminBearer, Map.of("password", right), addr)
                .andExpect(status().isOk());
        action("/admin/students/" + st + "/unlink", adminBearer, Map.of("password", right), addr)
                .andExpect(status().isOk()).andExpect(jsonPath("$.linked").value(false))
                .andExpect(jsonPath("$.attendancePercent").isEmpty());
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT action, reason, CAST(details AS CHAR) AS d "
                + "FROM audit_log WHERE target IN (?, ?) ORDER BY id", "student:" + st, "passkey:" + passkey);
        assertThat(rows).extracting(r -> r.get("action"))
                .containsExactly("passkey.remove", "student.passkeys_reset", "student.unlink");
        assertThat(rows).allSatisfy(r -> {
            assertThat(r.get("reason")).isEqualTo("confirmed with admin password");
            assertThat(String.valueOf(r.get("d"))).doesNotContain(right).doesNotContain(wrong);
        });
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE reason LIKE ? OR "
                + "CAST(details AS CHAR) LIKE ?", Integer.class, "%" + wrong + "%", "%" + wrong + "%")).isZero();
    }

    @Test
    void wrongPasswordsCountTowardTheAdminsSignInThrottle() throws Exception {
        // an admin of its own, so the shared test admin's sign-in limits stay untouched
        String email = TestAuth.uniqueEmail("b44admin");
        long admin = TestAuth.createLecturer(jdbc, email, "admin-pw-123456");
        jdbc.update("UPDATE lecturers SET role = 'ADMIN' WHERE id = ?", admin);
        String bearer = TestAuth.bearer(jwt, admin, "ADMIN");
        long st = linkedWithPasskey("T1" + suffix);
        String addr = "10.44.1.1";

        for (int i = 0; i < LoginThrottle.PAIR_LIMIT; i++) {
            action("/admin/students/" + st + "/passkeys/reset", bearer, Map.of("password", "nope-" + i), addr)
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("password_incorrect"));
        }
        // now this admin and address are blocked here, even with the right password ...
        action("/admin/students/" + st + "/passkeys/reset", bearer, Map.of("password", "admin-pw-123456"), addr)
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("login_rate_limited"));
        // ... and at /auth/login, exactly as if they had been failed sign-ins
        action("/auth/login", null, Map.of("email", email, "password", "admin-pw-123456"), addr)
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("login_rate_limited"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM passkeys WHERE student_id = ?", Integer.class, st))
                .isEqualTo(1);
        // another address isn't blocked
        action("/admin/students/" + st + "/passkeys/reset", bearer, Map.of("password", "admin-pw-123456"),
                "10.44.1.2").andExpect(status().isOk());
    }

    @Test
    void failedSignInsAlsoBlockTheConfirmation() throws Exception {
        String email = TestAuth.uniqueEmail("b44admin2");
        long admin = TestAuth.createLecturer(jdbc, email, "admin-pw-123456");
        jdbc.update("UPDATE lecturers SET role = 'ADMIN' WHERE id = ?", admin);
        long st = linkedWithPasskey("T2" + suffix);
        String addr = "10.44.2.1";
        for (int i = 0; i < LoginThrottle.PAIR_LIMIT; i++) {
            action("/auth/login", null, Map.of("email", email, "password", "nope-" + i), addr)
                    .andExpect(status().isUnauthorized());
        }
        action("/admin/students/" + st + "/unlink", TestAuth.bearer(jwt, admin, "ADMIN"),
                Map.of("password", "admin-pw-123456"), addr)
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("login_rate_limited"));
    }

    // ── who may ──

    @Test
    void onlyAdminsReachTheseRoutes() throws Exception {
        long st = linkedWithPasskey("R1" + suffix);
        String lecturer = TestAuth.bearer(jwt, lecturerId, "LECTURER");
        String studentBearer = "Bearer " + jwt.issue(String.valueOf(st), "STUDENT", "STUDENT", true).value();
        Map<String, String> pw = Map.of("password", MariaDbTestBase.TEST_ADMIN_PASSWORD);
        for (String bearer : List.of(lecturer, studentBearer)) {
            mvc.perform(get("/admin/students").header("Authorization", bearer)).andExpect(status().isForbidden());
            mvc.perform(get("/admin/students/" + st).header("Authorization", bearer)).andExpect(status().isForbidden());
            for (String path : List.of("/unlink", "/passkeys/reset", "/passkeys/1/remove")) {
                action("/admin/students/" + st + path, bearer, pw, "10.44.3.1").andExpect(status().isForbidden());
            }
        }
        mvc.perform(get("/admin/students")).andExpect(status().isUnauthorized());
        mvc.perform(get("/admin/students/" + st)).andExpect(status().isUnauthorized());
        mvc.perform(post("/admin/students/" + st + "/unlink").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(pw))).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM passkeys WHERE student_id = ?", Integer.class, st))
                .isEqualTo(1);
    }

    @Test
    void cursorsAreCheckedAndUnrelatedIdsIgnored() throws Exception {
        Set<String> bad = Set.of("!!!", "aGVsbG8", java.util.Base64.getUrlEncoder().encodeToString(
                "ATTENDANCE\nasc\nnot-a-number\nX1".getBytes()));
        for (String cursor : bad) {
            mvc.perform(get("/admin/students").param("cursor", cursor).param("sort", "attendance")
                            .header("Authorization", adminBearer))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_cursor"));
        }
    }
}
