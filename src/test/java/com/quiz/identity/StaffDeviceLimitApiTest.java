package com.quiz.identity;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B48: a lecturer or admin is signed in on at most 2 devices; a third sign-in signs out the least recently used. */
class StaffDeviceLimitApiTest extends MariaDbTestBase {

    private static final String PASSWORD = "correct-horse-1";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired AuthService auth;
    @Autowired RefreshTokenRepository refreshTokens;
    @Autowired StudentRepository students;

    private long lecturer(String email) {
        TestAuth.createLecturer(jdbc, email, PASSWORD);
        return jdbc.queryForObject("SELECT id FROM lecturers WHERE email = ?", Long.class, email);
    }

    private String signIn(String email) throws Exception {
        return AuthApiTest.refreshCookie(mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn());
    }

    private String refresh(String cookie) throws Exception {
        return AuthApiTest.refreshCookie(mvc.perform(post("/auth/refresh").cookie(new Cookie("cq_refresh", cookie)))
                .andExpect(status().isOk()).andReturn());
    }

    private int signedOutAudits(long id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'auth.session_signed_out' "
                + "AND actor_type = 'SYSTEM' AND actor_id IS NULL AND target = ?", Integer.class, "lecturer:" + id);
    }

    @Test
    void aThirdSignInSignsOutTheDeviceUsedLeastRecentlyAndLeavesTwo() throws Exception {
        String email = TestAuth.uniqueEmail("devices");
        long id = lecturer(email);
        String phone = signIn(email);
        String laptop = signIn(email);
        String phoneNow = refresh(phone);        // the phone was used after the laptop signed in
        String tablet = signIn(email);

        mvc.perform(post("/auth/refresh").cookie(new Cookie("cq_refresh", laptop)))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("refresh_invalid"));
        refresh(phoneNow);
        refresh(tablet);
        assertThat(refreshTokens.liveFamilies("LECTURER", id, Instant.now())).hasSize(2);
        assertThat(signedOutAudits(id)).isEqualTo(1);
    }

    @Test
    void refreshingNeverCountsAsANewDevice() throws Exception {
        String email = TestAuth.uniqueEmail("refreshes");
        long id = lecturer(email);
        String phone = signIn(email);
        String laptop = signIn(email);
        for (int i = 0; i < 3; i++) {
            phone = refresh(phone);
            laptop = refresh(laptop);
        }
        assertThat(refreshTokens.liveFamilies("LECTURER", id, Instant.now())).hasSize(2);
        assertThat(signedOutAudits(id)).isZero();
    }

    @Test
    void anotherAccountsSignInsDoNotCount() throws Exception {
        String first = TestAuth.uniqueEmail("first");
        String second = TestAuth.uniqueEmail("second");
        long firstId = lecturer(first);
        lecturer(second);
        String phone = signIn(first);
        signIn(second);
        signIn(second);
        signIn(second);
        refresh(phone);
        assertThat(signedOutAudits(firstId)).isZero();
    }

    @Test
    void studentsAreNotLimitedByTheStaffRule() {
        jdbc.update("INSERT INTO students (index_number, google_sub, display_name, linked_at) VALUES (?, ?, 'S', NOW())",
                "B48-" + System.nanoTime(), "sub-b48-" + System.nanoTime());
        long studentId = jdbc.queryForObject("SELECT MAX(id) FROM students", Long.class);
        var student = students.findById(studentId).orElseThrow();
        for (int i = 0; i < 3; i++) {
            auth.startStudentSession(student, false);
        }
        assertThat(refreshTokens.liveFamilies("STUDENT", studentId, Instant.now())).hasSize(3);
    }
}
