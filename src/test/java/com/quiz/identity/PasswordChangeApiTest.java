package com.quiz.identity;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B13: PUT /auth/password for lecturers and admins. */
class PasswordChangeApiTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;

    @Test
    void aLecturerChangesThePasswordAndOnlyTheNewOneWorks() throws Exception {
        String email = TestAuth.uniqueEmail("pw");
        long id = TestAuth.createLecturer(jdbc, email, "old-password-1");
        String bearer = TestAuth.bearer(jwt, id, "LECTURER");

        MvcResult res = change(bearer, "old-password-1", "new-password-22")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isString())
                .andExpect(jsonPath("$.user.email").value(email))
                .andReturn();
        assertThat(AuthApiTest.refreshCookie(res)).isNotBlank();

        login(email, "old-password-1").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("invalid_credentials"));
        login(email, "new-password-22").andExpect(status().isOk());

        String hash = jdbc.queryForObject("SELECT password_hash FROM lecturers WHERE id = ?", String.class, id);
        assertThat(hash).startsWith("{bcrypt}$2").doesNotContain("new-password-22");
    }

    @Test
    void otherSessionsAreSignedOutAndThisBrowserGetsAWorkingOne() throws Exception {
        String email = TestAuth.uniqueEmail("pw-sessions");
        long id = TestAuth.createLecturer(jdbc, email, "old-password-1");
        String phone = AuthApiTest.refreshCookie(login(email, "old-password-1").andReturn());
        String laptop = AuthApiTest.refreshCookie(login(email, "old-password-1").andReturn());

        String fresh = AuthApiTest.refreshCookie(change(TestAuth.bearer(jwt, id, "LECTURER"), "old-password-1",
                "new-password-22").andExpect(status().isOk()).andReturn());

        refresh(phone).andExpect(status().isUnauthorized());
        refresh(laptop).andExpect(status().isUnauthorized());
        refresh(fresh).andExpect(status().isOk()).andExpect(jsonPath("$.user.email").value(email));
    }

    @Test
    void anAdminCanChangeTheirPasswordToo() throws Exception {
        String email = TestAuth.uniqueEmail("pw-admin");
        jdbc.update("INSERT INTO lecturers (email, password_hash, display_name, role) VALUES (?, ?, ?, 'ADMIN')",
                email, TestAuth.ENCODER.encode("initial-admin-1"), "Second Admin");
        long id = jdbc.queryForObject("SELECT id FROM lecturers WHERE email = ?", Long.class, email);

        change(TestAuth.bearer(jwt, id, "ADMIN"), "initial-admin-1", "changed-admin-22")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.role").value("ADMIN"));
        login(email, "changed-admin-22").andExpect(status().isOk());
    }

    @Test
    void aWrongCurrentPasswordChangesNothing() throws Exception {
        String email = TestAuth.uniqueEmail("pw-wrong");
        long id = TestAuth.createLecturer(jdbc, email, "old-password-1");
        change(TestAuth.bearer(jwt, id, "LECTURER"), "not-the-password", "new-password-22")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("current_password_wrong"));
        login(email, "old-password-1").andExpect(status().isOk());
    }

    @Test
    void theSamePasswordAgainIsRefused() throws Exception {
        long id = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("pw-same"), "old-password-1");
        change(TestAuth.bearer(jwt, id, "LECTURER"), "old-password-1", "old-password-1")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("password_unchanged"));
    }

    @Test
    void theNewPasswordFollowsTheSignupRules() throws Exception {
        long id = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("pw-short"), "old-password-1");
        String bearer = TestAuth.bearer(jwt, id, "LECTURER");
        change(bearer, "old-password-1", "short").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"));
        change(bearer, "old-password-1", "x".repeat(129)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"));
    }

    @Test
    void fiveAttemptsPerFifteenMinutesThenTooManyRequests() throws Exception {
        long id = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("pw-limit"), "old-password-1");
        String bearer = TestAuth.bearer(jwt, id, "LECTURER");
        for (int i = 0; i < 5; i++) {
            change(bearer, "guess-" + i, "new-password-22").andExpect(status().isBadRequest());
        }
        change(bearer, "old-password-1", "new-password-22").andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("rate_limited"));
    }

    @Test
    void theChangeIsAuditedWithoutAnyPassword() throws Exception {
        long id = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("pw-audit"), "old-password-1");
        change(TestAuth.bearer(jwt, id, "LECTURER"), "old-password-1", "new-password-22")
                .andExpect(status().isOk());
        String details = jdbc.queryForObject("SELECT CAST(details AS CHAR) FROM audit_log "
                + "WHERE action = 'lecturer.password_changed' AND target = ?", String.class, "lecturer:" + id);
        assertThat(details).doesNotContain("old-password-1").doesNotContain("new-password-22");
    }

    @Test
    void studentsAndAnonymousCallersAreRefused() throws Exception {
        mvc.perform(put("/auth/password").header("Authorization", TestAuth.studentBearer(jwt))
                        .contentType(MediaType.APPLICATION_JSON).content(body("a-password-1", "new-password-22")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("forbidden"));
        mvc.perform(put("/auth/password").contentType(MediaType.APPLICATION_JSON)
                        .content(body("a-password-1", "new-password-22")))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("unauthenticated"));
    }

    // ───────── helpers ─────────

    private ResultActions change(String bearer, String current, String next) throws Exception {
        return mvc.perform(put("/auth/password").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content(body(current, next)));
    }

    private String body(String current, String next) throws Exception {
        return mapper.writeValueAsString(java.util.Map.of("currentPassword", current, "newPassword", next));
    }

    private ResultActions login(String email, String password) throws Exception {
        return mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(java.util.Map.of("email", email, "password", password))));
    }

    private ResultActions refresh(String cookie) throws Exception {
        return mvc.perform(post("/auth/refresh").cookie(new Cookie("cq_refresh", cookie)));
    }
}
