package com.quiz.common;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import org.junit.jupiter.api.Test;

import java.util.List;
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
        mvc.perform(post("/quizzes").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("unauthenticated"))
                .andExpect(jsonPath("$.message").isString());
        mvc.perform(get("/quizzes")).andExpect(status().isUnauthorized());
        mvc.perform(post("/lecture-sessions").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/quiz-runs/1/unlock").contentType(MediaType.APPLICATION_JSON).content("{\"lap\":2}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/quiz-runs/1/end")).andExpect(status().isUnauthorized());
        mvc.perform(get("/quiz-runs/1/state")).andExpect(status().isUnauthorized());
    }

    @Test
    void studentsCannotUseLecturerRoutes() throws Exception {
        String student = TestAuth.studentBearer(jwt);
        String quiz = "{\"courseId\":\"1\",\"title\":\"T\",\"status\":\"draft\",\"randomise\":false,"
                + "\"defaultSeconds\":20,\"laps\":[{\"lap\":1}],\"questions\":[]}";
        mvc.perform(post("/quizzes").header("Authorization", student).contentType(MediaType.APPLICATION_JSON)
                        .content(quiz))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("forbidden"));
        mvc.perform(get("/quizzes").header("Authorization", student)).andExpect(status().isForbidden());
        mvc.perform(post("/quiz-runs/1/end").header("Authorization", student)).andExpect(status().isForbidden());
        mvc.perform(post("/admin/invites").header("Authorization", student).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"a@b.cd\"}")).andExpect(status().isForbidden());
    }

    @Test
    void lecturersAndAdminsReachLecturerRoutes() throws Exception {
        long lecturer = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("sec"), "correct-horse-1");
        mvc.perform(post("/quiz-runs/999999/end").header("Authorization", TestAuth.bearer(jwt, lecturer, "LECTURER")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("run_not_found"));
        mvc.perform(post("/quiz-runs/999999/end").header("Authorization", TestAuth.adminBearer(jwt, jdbc)))
                .andExpect(status().isNotFound());
        mvc.perform(get("/quiz-runs/1/state").header("Authorization", TestAuth.bearer(jwt, lecturer, "LECTURER")))
                .andExpect(status().isForbidden());
    }

    @Test
    void theOldPinRoutesAreGoneAndNotOpen() throws Exception {
        // no longer permitted without a token: signed out is 401, signed in finds nothing (404)
        String staff = TestAuth.adminBearer(jwt, jdbc);
        for (String path : List.of("/sessions/123456/join", "/sessions/123456/unlock", "/sessions/123456/answers")) {
            mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isUnauthorized());
            mvc.perform(post(path).header("Authorization", staff).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isNotFound());
        }
        mvc.perform(get("/sessions/123456/laps/1")).andExpect(status().isUnauthorized());
        mvc.perform(get("/sessions/123456/laps/1").header("Authorization", staff)).andExpect(status().isNotFound());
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
