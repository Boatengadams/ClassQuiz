package com.quiz.common;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Who may call what: 401 without a valid token, 403 with the wrong role, and CORS for the frontend only. */
class SecurityRulesTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;

    @Test
    void lecturerRoutesNeedAToken() throws Exception {
        mvc.perform(post("/sessions").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("unauthenticated"))
                .andExpect(jsonPath("$.message").isString());
        mvc.perform(post("/sessions/123456/start")).andExpect(status().isUnauthorized());
        mvc.perform(post("/sessions/123456/end")).andExpect(status().isUnauthorized());
        mvc.perform(get("/sessions/123456/snapshot")).andExpect(status().isUnauthorized());
        mvc.perform(get("/sessions/123456/live")).andExpect(status().isUnauthorized());
    }

    @Test
    void studentsCannotUseLecturerRoutes() throws Exception {
        String student = TestAuth.studentBearer(jwt);
        mvc.perform(post("/sessions").header("Authorization", student).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quizId\":1,\"laps\":1}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("forbidden"));
        mvc.perform(get("/sessions/123456/snapshot").header("Authorization", student))
                .andExpect(status().isForbidden());
        mvc.perform(post("/admin/invites").header("Authorization", student).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"a@b.cd\"}")).andExpect(status().isForbidden());
    }

    @Test
    void lecturersAndAdminsReachLecturerRoutes() throws Exception {
        long lecturer = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("sec"), "correct-horse-1");
        mvc.perform(get("/sessions/000000/snapshot").header("Authorization", TestAuth.bearer(jwt, lecturer, "LECTURER")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("unknown_pin"));
        mvc.perform(get("/sessions/000000/snapshot").header("Authorization", TestAuth.adminBearer(jwt, jdbc)))
                .andExpect(status().isNotFound());
    }

    @Test
    void forgedExpiredAndWrongIssuerTokensAreRejected() throws Exception {
        String valid = TestAuth.bearer(jwt, 1, "ADMIN");
        String forged = valid.substring(0, valid.length() - 4) + (valid.endsWith("AAAA") ? "BBBB" : "AAAA");
        mvc.perform(get("/auth/me").header("Authorization", forged))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("unauthenticated"));

        JwtService otherKey = new JwtService("another-secret-that-is-long-enough-0123456789", "classquiz", Clock.systemUTC());
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + otherKey.issue("1", "LECTURER", "ADMIN", false).value()))
                .andExpect(status().isUnauthorized());

        Clock past = Clock.fixed(Instant.now().minus(Duration.ofMinutes(20)), ZoneOffset.UTC);
        JwtService old = new JwtService(TEST_JWT_SECRET, "classquiz", past);
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + old.issue("1", "LECTURER", "ADMIN", false).value()))
                .andExpect(status().isUnauthorized());

        JwtService otherIssuer = new JwtService(TEST_JWT_SECRET, "someone-else", Clock.systemUTC());
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + otherIssuer.issue("1", "LECTURER", "ADMIN", false).value()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unknownRoutesNeedSignInAndThenGiveNotFound() throws Exception {
        mvc.perform(get("/nothing-here")).andExpect(status().isUnauthorized());
        mvc.perform(get("/nothing-here").header("Authorization", TestAuth.adminBearer(jwt, jdbc)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("not_found"));
    }

    @Test
    void corsAllowsOnlyTheFrontendOrigin() throws Exception {
        mvc.perform(options("/auth/login").header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "content-type"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
        mvc.perform(options("/auth/login").header("Origin", "https://evil.example")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Access-Control-Allow-Origin", nullValue()));
    }
}
