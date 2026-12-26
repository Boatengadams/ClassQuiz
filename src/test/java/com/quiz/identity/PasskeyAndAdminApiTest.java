package com.quiz.identity;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B5 passkeys (max 2, sign-in, replay and counter checks) and the admin student routes. */
class PasskeyAndAdminApiTest extends MariaDbTestBase {

    static final String ORIGIN = "http://localhost:5173";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;

    long studentId;
    String index;
    String studentBearer;
    String adminBearer;

    @BeforeEach
    void linkedStudent() {
        index = "6" + (System.nanoTime() % 1_000_000_000L);
        jdbc.update("INSERT INTO students (index_number, google_sub, display_name, ref_hash, linked_at) "
                + "VALUES (?, ?, 'Kofi Mensah', ?, NOW())", index, "google-" + UUID.randomUUID(),
                StudentLinkLookup.refHash(index, "REF-1"));
        studentId = jdbc.queryForObject("SELECT id FROM students WHERE index_number = ?", Long.class, index);
        studentBearer = "Bearer " + jwt.issue(String.valueOf(studentId), "STUDENT", "STUDENT", false).value();
        adminBearer = TestAuth.adminBearer(jwt, jdbc);
    }

    private JsonNode body(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    /** B52: this test's browser. Every call sends it, as a browser would on the passkey routes. */
    static final Cookie PHONE = new Cookie("cq_device", "phone-one-aaaaaaaaaaaaaaaaaaaa");
    static final Cookie OTHER_PHONE = new Cookie("cq_device", "phone-two-bbbbbbbbbbbbbbbbbbbb");

    private ResultActions json(String path, String bearer, Object payload) throws Exception {
        return json(path, bearer, payload, PHONE);
    }

    private ResultActions json(String path, String bearer, Object payload, Cookie device) throws Exception {
        var request = post(path).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(payload))
                .cookie(device);
        if (bearer != null) {
            request.header("Authorization", bearer);
        }
        return mvc.perform(request);
    }

    private SoftAuthenticator registerPasskey(String label) throws Exception {
        JsonNode options = body(mvc.perform(post("/passkeys/registration/options").header("Authorization", studentBearer))
                .andExpect(status().isOk()));
        assertThat(options.at("/publicKey/rp/id").asString()).isEqualTo("localhost");
        assertThat(options.at("/publicKey/authenticatorSelection/residentKey").asString()).isEqualTo("required");
        assertThat(options.at("/publicKey/authenticatorSelection/userVerification").asString()).isEqualTo("required");
        SoftAuthenticator key = new SoftAuthenticator(ORIGIN, "localhost");
        String credential = key.register(options.at("/publicKey/challenge").asString(),
                options.at("/publicKey/user/id").asString());
        json("/passkeys/registration", studentBearer, Map.of("ceremonyId", options.get("ceremonyId").asString(),
                "label", label, "credential", mapper.readTree(credential)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.passkeyVerified").value(true))
                .andExpect(jsonPath("$.user.indexNumber").value(index));
        return key;
    }

    private JsonNode authOptions() throws Exception {
        return body(mvc.perform(post("/passkeys/authentication/options")).andExpect(status().isOk()));
    }

    private ResultActions signIn(String ceremonyId, String credential) throws Exception {
        return signIn(ceremonyId, credential, PHONE);
    }

    private ResultActions signIn(String ceremonyId, String credential, Cookie device) throws Exception {
        return json("/passkeys/authentication", null, Map.of("ceremonyId", ceremonyId,
                "credential", mapper.readTree(credential)), device);
    }

    /** A passkey sign-in from {@code device}; the key's sign count goes up each time, as a real one does. */
    private ResultActions signInFrom(SoftAuthenticator key, Cookie device) throws Exception {
        JsonNode options = authOptions();
        key.signCount++;
        return signIn(options.get("ceremonyId").asString(),
                key.authenticate(options.at("/publicKey/challenge").asString()), device);
    }

    private int audits(String action) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = ? AND target = ?", Integer.class,
                action, "student:" + studentId);
    }

    private ResultActions checkIn(String accessToken) throws Exception {
        return json("/checkin", "Bearer " + accessToken, Map.of("code", "NOPE00", "indexNumber", index,
                "lat", 6.6744, "lng", -1.5725, "accuracy", 10));
    }

    // ── B61: phone-change requests ──

    /** A lecturer who teaches a course whose register has this test's student. */
    private String lecturerOfTheStudent(String password) {
        long lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b61"), password);
        String code = "PC" + (System.nanoTime() % 100_000);
        jdbc.update("INSERT INTO courses (code, title, term, created_by) VALUES (?, 'Phones', '2026/27', ?)", code,
                lecturerId);
        TestAuth.teach(jdbc, code);
        long courseId = jdbc.queryForObject("SELECT id FROM courses WHERE code = ?", Long.class, code);
        // on the register since yesterday: before any request the test makes
        jdbc.update("INSERT INTO register_rows (course_id, name, ref_id, index_number, created_at) "
                + "VALUES (?, 'Kofi Mensah', ?, ?, NOW(3) - INTERVAL 1 DAY)", courseId, "R" + index, index);
        return TestAuth.bearer(jwt, lecturerId, "LECTURER");
    }

    private JsonNode askForNewPhone(Cookie device) throws Exception {
        return body(json("/passkeys/phone-change", studentBearer, Map.of("reason", "lost", "note", "Phone stolen"),
                device).andExpect(status().isCreated()));
    }

    private ResultActions decide(String bearer, String id, boolean approve, String password) throws Exception {
        Map<String, Object> decision = new java.util.HashMap<>(Map.of("approve", approve, "reason", "Saw ID card"));
        if (password != null) {
            decision.put("password", password);
        }
        return json("/phone-changes/" + id + "/decision", bearer, decision);
    }

    @Test
    void aStudentAsksFromTheNewPhoneAndTheirLecturerApprovesWithTheirPassword() throws Exception {
        SoftAuthenticator oldKey = registerPasskey("Old phone");
        String oldRefresh = signInFrom(oldKey, PHONE).andExpect(status().isOk())
                .andReturn().getResponse().getCookie("cq_refresh").getValue();
        String lecturer = lecturerOfTheStudent("pw-123456789");
        String other = TestAuth.bearer(jwt, TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b61o"), "pw-123456789"),
                "LECTURER");

        JsonNode request = askForNewPhone(OTHER_PHONE);
        assertThat(request.get("status").asString()).isEqualTo("pending");
        // one open request at a time
        json("/passkeys/phone-change", studentBearer, Map.of("reason", "lost"), OTHER_PHONE)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("phone_change_pending"));
        // only staff of the student's courses (or an admin) see and decide it
        mvc.perform(get("/phone-changes").header("Authorization", other)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/phone-changes").param("status", "pending").header("Authorization", lecturer))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].indexNumber").value(index));
        decide(other, request.get("id").asString(), true, "pw-123456789").andExpect(status().isNotFound());
        // approving needs the approver's own password
        decide(lecturer, request.get("id").asString(), true, "wrong-password").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("password_incorrect"));
        decide(lecturer, request.get("id").asString(), true, "pw-123456789").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("approved"));
        decide(lecturer, request.get("id").asString(), false, null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("phone_change_decided"));

        // the old phone is signed out everywhere and its passkey is gone
        mvc.perform(post("/auth/refresh").cookie(new Cookie("cq_refresh", oldRefresh))).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM passkeys WHERE student_id = ?", Integer.class, studentId))
                .isZero();
        assertThat(audits("student.phone_change_approved")).isEqualTo(1);
        // only the asking browser may add the new passkey
        mvc.perform(post("/passkeys/registration/options").header("Authorization", studentBearer).cookie(PHONE))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("phone_not_approved"));
        JsonNode options = body(mvc.perform(post("/passkeys/registration/options")
                .header("Authorization", studentBearer).cookie(OTHER_PHONE)).andExpect(status().isOk()));
        SoftAuthenticator newKey = new SoftAuthenticator(ORIGIN, "localhost");
        json("/passkeys/registration", studentBearer, Map.of("ceremonyId", options.get("ceremonyId").asString(),
                "label", "New phone", "credential", mapper.readTree(newKey.register(
                        options.at("/publicKey/challenge").asString(), options.at("/publicKey/user/id").asString()))),
                OTHER_PHONE).andExpect(status().isOk()).andExpect(jsonPath("$.user.passkeyVerified").value(true));
        // the approval is used up
        assertThat(jdbc.queryForObject("SELECT consumed_at IS NOT NULL FROM phone_change_requests WHERE id = ?",
                Boolean.class, Long.parseLong(request.get("id").asString()))).isTrue();
        mvc.perform(get("/passkeys/phone-change").header("Authorization", studentBearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("approved"));
    }

    @Test
    void noRequestOrApprovalWhileALectureOfTheStudentsHasCheckInOpen() throws Exception {
        registerPasskey("Old phone");
        String lecturer = lecturerOfTheStudent("pw-123456789");
        JsonNode request = askForNewPhone(OTHER_PHONE);
        long courseId = jdbc.queryForObject("SELECT course_id FROM register_rows WHERE index_number = ?", Long.class,
                index);
        long lecturerId = jdbc.queryForObject("SELECT created_by FROM courses WHERE id = ?", Long.class, courseId);
        jdbc.update("INSERT INTO venues (name, area) VALUES (?, ST_PolygonFromText("
                + "'POLYGON((-1.573 6.674, -1.572 6.674, -1.572 6.675, -1.573 6.674))', 4326))", "Hall " + index);
        jdbc.update("INSERT INTO lecture_sessions (course_id, venue_id, code, opened_by, opens_at, closes_at) VALUES "
                + "(?, (SELECT id FROM venues WHERE name = ?), 'ZZZZZZ', ?, NOW(3) - INTERVAL 1 MINUTE, "
                + "NOW(3) + INTERVAL 9 MINUTE)", courseId, "Hall " + index, lecturerId);
        decide(lecturer, request.get("id").asString(), true, "pw-123456789").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("checkin_open"));
        decide(lecturer, request.get("id").asString(), false, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("refused"));
        json("/passkeys/phone-change", studentBearer, Map.of("reason", "broken"), OTHER_PHONE)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("checkin_open"));
        assertThat(audits("student.phone_change_refused")).isEqualTo(1);
    }

    @Test
    void addingTheStudentToOnesOwnRegisterAfterTheRequestGivesNoRightToDecideIt() throws Exception {
        registerPasskey("Old phone");
        JsonNode request = askForNewPhone(OTHER_PHONE);
        long lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b61x"), "pw-123456789");
        String code = "PX" + (System.nanoTime() % 100_000);
        jdbc.update("INSERT INTO courses (code, title, term, created_by) VALUES (?, 'Mine', '2026/27', ?)", code,
                lecturerId);
        TestAuth.teach(jdbc, code);
        jdbc.update("INSERT INTO register_rows (course_id, name, ref_id, index_number) SELECT id, 'Kofi', ?, ? "
                + "FROM courses WHERE code = ?", "R" + index, index, code);
        String sneaky = TestAuth.bearer(jwt, lecturerId, "LECTURER");
        mvc.perform(get("/phone-changes").header("Authorization", sneaky)).andExpect(jsonPath("$.length()").value(0));
        decide(sneaky, request.get("id").asString(), true, "pw-123456789").andExpect(status().isNotFound());
    }

    @Test
    void anUnlinkCancelsAPendingRequest() throws Exception {
        registerPasskey("Old phone");
        JsonNode request = askForNewPhone(OTHER_PHONE);
        json("/admin/students/" + studentId + "/unlink", adminBearer, Map.of("password",
                MariaDbTestBase.TEST_ADMIN_PASSWORD)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT status FROM phone_change_requests WHERE id = ?", String.class,
                Long.parseLong(request.get("id").asString()))).isEqualTo("cancelled");
    }

    @Test
    void anAdminResetClearsAnApprovalWaitingForItsBrowser() throws Exception {
        registerPasskey("Old phone");
        JsonNode request = askForNewPhone(OTHER_PHONE);
        decide(adminBearer, request.get("id").asString(), true, MariaDbTestBase.TEST_ADMIN_PASSWORD)
                .andExpect(status().isOk());
        json("/admin/students/" + studentId + "/passkeys/reset", adminBearer,
                Map.of("password", MariaDbTestBase.TEST_ADMIN_PASSWORD)).andExpect(status().isOk());
        // any browser may now add the passkey again
        mvc.perform(post("/passkeys/registration/options").header("Authorization", studentBearer).cookie(PHONE))
                .andExpect(status().isOk());
    }

    // ── B52: one signed-in phone per student ──

    @Test
    void aSecondPhoneIsRefusedWhileTheFirstIsSignedInAndTheRefusalIsAudited() throws Exception {
        SoftAuthenticator key = registerPasskey("My phone");
        signInFrom(key, OTHER_PHONE).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("another_phone_signed_in"));
        assertThat(audits("student.second_phone_refused")).isEqualTo(1);
        // the first phone still works
        signInFrom(key, PHONE).andExpect(status().isOk());
    }

    @Test
    void theSameBrowserSigningInAgainEndsItsOlderSession() throws Exception {
        SoftAuthenticator key = registerPasskey("My phone");
        String first = signInFrom(key, PHONE).andExpect(status().isOk())
                .andReturn().getResponse().getCookie("cq_refresh").getValue();
        signInFrom(key, PHONE).andExpect(status().isOk());
        mvc.perform(post("/auth/refresh").cookie(new Cookie("cq_refresh", first))).andExpect(status().isUnauthorized());
        assertThat(audits("student.session_replaced")).isGreaterThanOrEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(DISTINCT family_id) FROM refresh_tokens WHERE owner_type = "
                + "'STUDENT' AND owner_id = ? AND passkey_verified = TRUE AND revoked_at IS NULL", Integer.class,
                studentId)).isEqualTo(1);
    }

    @Test
    void afterSigningOutAnotherPhoneMaySignIn() throws Exception {
        SoftAuthenticator key = registerPasskey("My phone");
        MockHttpServletResponse first = signInFrom(key, PHONE).andExpect(status().isOk()).andReturn().getResponse();
        mvc.perform(post("/auth/logout").cookie(new Cookie("cq_refresh", first.getCookie("cq_refresh").getValue())))
                .andExpect(status().is2xxSuccessful());
        signInFrom(key, OTHER_PHONE).andExpect(status().isOk());
    }

    @Test
    void refreshingNeverCountsAsANewSignInAndKeepsTheBrowser() throws Exception {
        SoftAuthenticator key = registerPasskey("My phone");
        String refresh = signInFrom(key, PHONE).andExpect(status().isOk())
                .andReturn().getResponse().getCookie("cq_refresh").getValue();
        String rotated = mvc.perform(post("/auth/refresh").cookie(new Cookie("cq_refresh", refresh)))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie("cq_refresh").getValue();
        assertThat(rotated).isNotEqualTo(refresh);
        signInFrom(key, OTHER_PHONE).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT device_hash FROM refresh_tokens WHERE token_hash = ?", String.class,
                com.quiz.common.Tokens.sha256(rotated))).isEqualTo(com.quiz.common.Tokens.sha256(PHONE.getValue()));
    }

    @Test
    void twoSignInsFromDifferentPhonesAtTheSameMomentLeaveOneSession() throws Exception {
        SoftAuthenticator key = registerPasskey("My phone");
        // nobody signed in: the registration's own session ends first
        jdbc.update("UPDATE refresh_tokens SET revoked_at = NOW(3) WHERE owner_type = 'STUDENT' AND owner_id = ?",
                studentId);
        JsonNode a = authOptions();
        JsonNode b = authOptions();
        key.signCount = 10;
        String fromA = key.authenticate(a.at("/publicKey/challenge").asString());
        key.signCount = 11;
        String fromB = key.authenticate(b.at("/publicKey/challenge").asString());
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        var start = new java.util.concurrent.CountDownLatch(1);
        var one = pool.submit(() -> {
            start.await();
            return signIn(a.get("ceremonyId").asString(), fromA, PHONE).andReturn().getResponse().getStatus();
        });
        var two = pool.submit(() -> {
            start.await();
            return signIn(b.get("ceremonyId").asString(), fromB, OTHER_PHONE).andReturn().getResponse().getStatus();
        });
        start.countDown();
        List<Integer> statuses = List.of(one.get(), two.get());
        pool.shutdown();
        assertThat(statuses).filteredOn(s -> s == 200).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(DISTINCT family_id) FROM refresh_tokens WHERE owner_type = "
                + "'STUDENT' AND owner_id = ? AND passkey_verified = TRUE AND revoked_at IS NULL", Integer.class,
                studentId)).isEqualTo(1);
    }

    @Test
    void checkInIsRefusedAtOnceOnAPhoneWhoseSessionEnded() throws Exception {
        SoftAuthenticator key = registerPasskey("My phone");
        String oldAccess = body(signInFrom(key, PHONE).andExpect(status().isOk())).get("token").asString();
        String newAccess = body(signInFrom(key, PHONE).andExpect(status().isOk())).get("token").asString();
        // the old token hasn't expired, but its sign-in has ended
        checkIn(oldAccess).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("session_ended"));
        // the live one gets past this check (and fails later: there is no such lecture code)
        checkIn(newAccess).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("unknown_code"));
    }

    @Test
    void aStudentRegistersOnlyOnePasskey() throws Exception {
        // B48: options fetched before the first passkey existed still can't add a second one
        JsonNode early = body(mvc.perform(post("/passkeys/registration/options").header("Authorization", studentBearer))
                .andExpect(status().isOk()));
        registerPasskey("My phone <b>");
        mvc.perform(post("/passkeys/registration/options").header("Authorization", studentBearer))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("passkey_limit_reached"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Remove it first")));
        String second = new SoftAuthenticator(ORIGIN, "localhost").register(early.at("/publicKey/challenge").asString(),
                early.at("/publicKey/user/id").asString());
        json("/passkeys/registration", studentBearer, Map.of("ceremonyId", early.get("ceremonyId").asString(),
                "label", "Laptop", "credential", mapper.readTree(second)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("passkey_limit_reached"));
        mvc.perform(get("/students/me/passkeys").header("Authorization", studentBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].label").value("My phone b"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'student.passkey_register' "
                + "AND target = ?", Integer.class, "student:" + studentId)).isEqualTo(1);
    }

    @Test
    void aPasskeySignsInOnceAndBadOrReplayedAssertionsFail() throws Exception {
        SoftAuthenticator key = registerPasskey("My phone");

        JsonNode options = authOptions();
        assertThat(options.at("/publicKey/userVerification").asString()).isEqualTo("required");
        key.signCount = 1;
        String assertion = key.authenticate(options.at("/publicKey/challenge").asString());
        MockHttpServletResponse ok = signIn(options.get("ceremonyId").asString(), assertion)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.passkeyVerified").value(true))
                .andExpect(jsonPath("$.user.passkeyCount").value(1))
                .andReturn().getResponse();
        assertThat(ok.getCookie("cq_refresh")).isNotNull();
        // the refresh family stays passkey-verified
        mvc.perform(post("/auth/refresh").cookie(new Cookie("cq_refresh", ok.getCookie("cq_refresh").getValue())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.user.passkeyVerified").value(true));

        // the same ceremony can't be used twice
        signIn(options.get("ceremonyId").asString(), assertion)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("passkey_ceremony_expired"));

        JsonNode bad = authOptions();
        key.signCount = 2;
        signIn(bad.get("ceremonyId").asString(), key.authenticate(bad.at("/publicKey/challenge").asString(), true))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("passkey_invalid"));

        // a challenge from another ceremony is rejected
        JsonNode one = authOptions();
        JsonNode two = authOptions();
        key.signCount = 3;
        signIn(one.get("ceremonyId").asString(), key.authenticate(two.at("/publicKey/challenge").asString()))
                .andExpect(status().isUnauthorized());

        // the sign count going backwards means a cloned key
        JsonNode cloned = authOptions();
        key.signCount = 1;
        signIn(cloned.get("ceremonyId").asString(), key.authenticate(cloned.at("/publicKey/challenge").asString()))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("passkey_invalid"));
    }

    @Test
    void unknownCeremoniesAndCredentialsAreRejected() throws Exception {
        SoftAuthenticator stranger = new SoftAuthenticator(ORIGIN, "localhost");
        stranger.register("x", "aGFuZGxl");
        JsonNode options = authOptions();
        signIn(options.get("ceremonyId").asString(), stranger.authenticate(options.at("/publicKey/challenge").asString()))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("passkey_invalid"));
        signIn("not-a-ceremony", stranger.authenticate("x"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("passkey_ceremony_expired"));
        // a registration ceremony can't be finished by another student
        JsonNode reg = body(mvc.perform(post("/passkeys/registration/options").header("Authorization", studentBearer)));
        String otherStudent = "Bearer " + jwt.issue(String.valueOf(studentId + 100_000), "STUDENT", "STUDENT", false).value();
        json("/passkeys/registration", otherStudent, Map.of("ceremonyId", reg.get("ceremonyId").asString(),
                "credential", mapper.readTree(stranger.register(reg.at("/publicKey/challenge").asString(), "aGFuZGxl"))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("passkey_ceremony_expired"));
    }

    @Test
    void onlyStudentsUsePasskeyRoutesAndOnlyAdminsUseStudentAdminRoutes() throws Exception {
        String lecturer = TestAuth.bearer(jwt, TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b5"), "pw-123456789"), "LECTURER");
        mvc.perform(post("/passkeys/registration/options").header("Authorization", lecturer)).andExpect(status().isForbidden());
        mvc.perform(get("/students/me/passkeys")).andExpect(status().isUnauthorized());
        mvc.perform(get("/admin/students").param("q", index).header("Authorization", lecturer)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/students").param("q", index).header("Authorization", studentBearer)).andExpect(status().isForbidden());
        json("/admin/students/" + studentId + "/unlink", studentBearer, Map.of("password", MariaDbTestBase.TEST_ADMIN_PASSWORD))
                .andExpect(status().isForbidden());
        mvc.perform(get("/admin/students/" + studentId + "/passkeys").header("Authorization", studentBearer))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/students/me/passkeys/1")).andExpect(status().isUnauthorized());
    }

    @Test
    void studentCanRemoveOnlyOwnPasskeysAndRemovalRevokesSessionsAndAudits() throws Exception {
        registerPasskey("My phone");
        long passkeyId = jdbc.queryForObject("SELECT id FROM passkeys WHERE student_id = ?", Long.class, studentId);
        jdbc.update("INSERT INTO refresh_tokens (owner_type, owner_id, family_id, token_hash, passkey_verified, expires_at) "
                + "VALUES ('STUDENT', ?, ?, ?, TRUE, DATE_ADD(NOW(), INTERVAL 1 DAY))", studentId,
                UUID.randomUUID().toString(), fakeTokenHash());
        String another = "Bearer " + jwt.issue(String.valueOf(studentId + 100_000), "STUDENT", "STUDENT", true).value();
        String passkeySession = "Bearer " + jwt.issue(String.valueOf(studentId), "STUDENT", "STUDENT", true).value();
        // a Google-only session (no passkey) can't remove passkeys: a stolen Google account mustn't be able to clear
        // the student's passkeys and register its own phone (security review)
        mvc.perform(delete("/students/me/passkeys/" + passkeyId).header("Authorization", studentBearer))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("passkey_required"));
        mvc.perform(delete("/students/me/passkeys/" + passkeyId).header("Authorization", another))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("passkey_not_found"));
        mvc.perform(delete("/students/me/passkeys/999999").header("Authorization", passkeySession))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("passkey_not_found"));
        mvc.perform(delete("/students/me/passkeys/" + passkeyId).header("Authorization", passkeySession))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM passkeys WHERE student_id = ?", Integer.class, studentId))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE owner_type = 'STUDENT' AND owner_id = ? "
                + "AND revoked_at IS NOT NULL", Integer.class, studentId)).isGreaterThan(0);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE actor_type = 'STUDENT' AND actor_id = ? "
                + "AND action = 'passkey.remove' AND reason IS NOT NULL", Integer.class, String.valueOf(studentId)))
                .isEqualTo(1);
    }

    @Test
    void adminListsAndRemovesOnePasskeyAndResetRemovesPushSubscriptions() throws Exception {
        registerPasskey("Phone");
        long phone = jdbc.queryForObject("SELECT id FROM passkeys WHERE student_id = ?", Long.class, studentId);
        mvc.perform(get("/admin/students/" + studentId + "/passkeys").header("Authorization", adminBearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(String.valueOf(phone)))
                .andExpect(jsonPath("$[0].createdAt").exists());
        json("/admin/students/" + studentId + "/passkeys/" + phone + "/remove", adminBearer,
                Map.of("password", MariaDbTestBase.TEST_ADMIN_PASSWORD))
                .andExpect(status().isOk()).andExpect(jsonPath("$.passkeyCount").value(0));
        // removing the old device lets the student add the new one
        registerPasskey("New phone");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE actor_type = 'LECTURER' "
                + "AND action = 'passkey.remove' AND reason = 'confirmed with admin password' AND target = ?", Integer.class,
                "passkey:" + phone)).isEqualTo(1);
        jdbc.update("INSERT INTO push_subscriptions (owner_role, owner_id, endpoint, p256dh, auth, created_at) "
                + "VALUES ('STUDENT', ?, 'https://push.example/sub/1', 'p256dh', 'auth', NOW())", studentId);
        json("/admin/students/" + studentId + "/passkeys/reset", adminBearer, Map.of("password", MariaDbTestBase.TEST_ADMIN_PASSWORD))
                .andExpect(status().isOk()).andExpect(jsonPath("$.passkeyCount").value(0));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM push_subscriptions WHERE owner_role = 'STUDENT' "
                + "AND owner_id = ?", Integer.class, studentId)).isZero();
    }

    @Test
    void adminSearchFindsStudentsAndCasesToResolve() throws Exception {
        mvc.perform(get("/admin/students").param("q", index).header("Authorization", adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].indexNumber").value(index))
                .andExpect(jsonPath("$.items[0].linked").value(true))
                .andExpect(jsonPath("$.items[0].refId").doesNotExist())
                .andExpect(jsonPath("$.nextCursor").isEmpty());

        // a ref conflict and a locked account on another index
        String other = "5" + (System.nanoTime() % 1_000_000_000L);
        long lecturer = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b5"), "pw-123456789");
        for (String ref : new String[] {"R-1", "R-2"}) {
            String code = "C" + UUID.randomUUID().toString().substring(0, 7);
            jdbc.update("INSERT INTO courses (code, title, term, created_by) VALUES (?, 'T', '2026/27 S1', ?)", code, lecturer);
            TestAuth.teach(jdbc, code);
            jdbc.update("INSERT INTO register_rows (course_id, name, ref_id, index_number) "
                    + "SELECT id, 'Ama Boateng', ?, ? FROM courses WHERE code = ?", ref, other, code);
        }
        jdbc.update("INSERT INTO students (index_number) VALUES (?)", other);
        jdbc.update("INSERT INTO link_failures (index_number, google_sub, failures) VALUES (?, 'g-x', 3)", other);
        JsonNode page = body(mvc.perform(get("/admin/students").param("refConflict", "true").param("locked", "true")
                .param("limit", "200").header("Authorization", adminBearer)).andExpect(status().isOk()));
        JsonNode found = null;
        for (JsonNode item : page.get("items")) {
            if (item.get("indexNumber").asString().equals(other)) {
                found = item;
            }
        }
        assertThat(found).isNotNull();
        assertThat(found.get("refConflict").asBoolean()).isTrue();
        assertThat(found.get("lockedAccounts").asInt()).isEqualTo(1);
        assertThat(found.get("names").get(0).asString()).isEqualTo("Ama Boateng");
        assertThat(found.get("courses").size()).isEqualTo(2);

        mvc.perform(get("/admin/students").param("q", index).param("cursor", "!!!").header("Authorization", adminBearer))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_cursor"));
    }

    @Test
    void resetAndUnlinkEndSessionsAndAreAudited() throws Exception {
        SoftAuthenticator key = registerPasskey("My phone");
        JsonNode options = authOptions();
        key.signCount = 1;
        String refresh = signIn(options.get("ceremonyId").asString(),
                key.authenticate(options.at("/publicKey/challenge").asString()))
                .andReturn().getResponse().getCookie("cq_refresh").getValue();

        json("/admin/students/" + studentId + "/passkeys/reset", adminBearer, Map.of("password", MariaDbTestBase.TEST_ADMIN_PASSWORD))
                .andExpect(status().isOk()).andExpect(jsonPath("$.passkeyCount").value(0));
        mvc.perform(post("/auth/refresh").cookie(new Cookie("cq_refresh", refresh))).andExpect(status().isUnauthorized());
        JsonNode again = authOptions();
        key.signCount = 2;
        signIn(again.get("ceremonyId").asString(), key.authenticate(again.at("/publicKey/challenge").asString()))
                .andExpect(status().isUnauthorized());

        jdbc.update("INSERT INTO link_failures (index_number, google_sub, failures) VALUES (?, 'g-y', 3)", index);
        json("/admin/students/" + studentId + "/unlink", adminBearer, Map.of("password", ""))
                .andExpect(status().isBadRequest());
        json("/admin/students/" + studentId + "/unlink", adminBearer, Map.of("password", MariaDbTestBase.TEST_ADMIN_PASSWORD))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.linked").value(false))
                .andExpect(jsonPath("$.locked").value(false));
        assertThat(jdbc.queryForObject("SELECT ref_hash IS NULL AND google_sub IS NULL FROM students WHERE id = ?",
                Boolean.class, studentId)).isTrue();
        json("/admin/students/999999999/unlink", adminBearer, Map.of("password", MariaDbTestBase.TEST_ADMIN_PASSWORD))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("student_not_found"));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE target = ? AND action IN "
                + "('student.passkeys_reset', 'student.unlink') AND reason = 'confirmed with admin password'", Integer.class,
                "student:" + studentId)).isEqualTo(2);
    }

    @Test
    void devTestLoginDoesNotExistOutsideTheDevProfile() throws Exception {
        json("/dev/test-login", null, Map.of("role", "STUDENT", "indexNumber", index))
                .andExpect(status().isNotFound());
    }

    /** A stored token hash in the real format (64 hex characters, like SHA-256), so other tests' checks hold. */
    private static String fakeTokenHash() {
        return (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
    }
}
