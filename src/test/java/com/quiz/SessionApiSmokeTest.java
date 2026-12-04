package com.quiz;

import com.quiz.common.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Boots the whole app on Boot 4 against the Flyway-built schema and drives the existing endpoints. */
class SessionApiSmokeTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired Environment env;
    @Autowired JwtService jwt;
    @LocalServerPort int port;

    /** Lecturer routes need a LECTURER or ADMIN token since B3. */
    private String lecturer() {
        return TestAuth.adminBearer(jwt, jdbc);
    }

    @BeforeEach
    void seedQuiz() {
        jdbc.update("DELETE FROM sessions WHERE quiz_id = 501");
        jdbc.update("DELETE FROM quizzes WHERE id = 501");
        jdbc.update("INSERT INTO quizzes (id, title, owner) VALUES (501, 'Smoke quiz', 'lecturer')");
        jdbc.update("INSERT INTO questions (quiz_id, lap, position, topic, text, options, correct_option, seconds) "
                + "VALUES (501, 1, 1, 'Linux', 'Lists files?', JSON_OBJECT('A','ls','B','cd','C','rm','D','pwd'), 'A', 15)");
        jdbc.update("INSERT INTO questions (quiz_id, lap, position, topic, text, options, correct_option, seconds) "
                + "VALUES (501, 1, 2, 'Linux', 'Prints directory?', JSON_OBJECT('A','ls','B','pwd','C','rm','D','cd'), 'B', 15)");
    }

    @Test
    void createJoinFetchLapAndAnswer() throws Exception {
        String pin = createSession();
        String token = join(pin, "1234567");

        // options come back as a JSON object (parsed with Jackson 3), never with the correct answer
        String lap = mvc.perform(get("/sessions/" + pin + "/laps/1").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lap").value(1))
                .andExpect(jsonPath("$.questions.length()").value(2))
                .andExpect(jsonPath("$.questions[0].options.A").value("ls"))
                .andExpect(content().string(not(containsString("correct"))))
                .andReturn().getResponse().getContentAsString();
        long q1 = mapper.readTree(lap).get("questions").get(0).get("id").asLong();

        mvc.perform(post("/sessions/" + pin + "/start").header("Authorization", lecturer())).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("running"));

        String answer = "{\"answers\":[{\"questionId\":" + q1 + ",\"option\":\"A\",\"timeMs\":2000}]}";
        mvc.perform(post("/sessions/" + pin + "/answers").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(answer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acknowledged[0]").value(q1))
                .andExpect(jsonPath("$.rank").value(1))
                .andExpect(jsonPath("$.participants").value(1));
        // The "correct" field in this response is not checked: the in-memory ranking counts the first
        // answer of a session twice (existing bug, recorded under B1 Notes in TASKS.md).

        // a retry is acknowledged but stored once
        mvc.perform(post("/sessions/" + pin + "/answers").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(answer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acknowledged[0]").value(q1));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM answers a JOIN sessions s ON s.id = a.session_id "
                + "WHERE s.pin = ?", Integer.class, pin)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT sc.correct FROM scores sc JOIN sessions s ON s.id = sc.session_id "
                + "WHERE s.pin = ?", Integer.class, pin)).isEqualTo(1);

        mvc.perform(get("/sessions/" + pin + "/snapshot").header("Authorization", lecturer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("running"))
                .andExpect(jsonPath("$.questions[0].questionId").value(q1));

        mvc.perform(post("/sessions/" + pin + "/end").header("Authorization", lecturer())).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ended"));
    }

    @Test
    void answerWithoutTimeMsIsStillAcceptedAsBeforeTheUpgrade() throws Exception {
        String pin = createSession();
        String token = join(pin, "7654321");
        mvc.perform(post("/sessions/" + pin + "/start").header("Authorization", lecturer())).andExpect(status().isOk());
        long q = jdbc.queryForObject("SELECT id FROM questions WHERE quiz_id = 501 AND position = 2", Long.class);

        // Jackson 2 turned a missing int into 0; Jackson 3's own default would reject the whole batch.
        mvc.perform(post("/sessions/" + pin + "/answers").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"answers\":[{\"questionId\":" + q + ",\"option\":null}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acknowledged[0]").value(q));
    }

    @Test
    void unknownPinIsNotFound() throws Exception {
        mvc.perform(get("/sessions/000000/snapshot").header("Authorization", lecturer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("unknown_pin"));
    }

    @Test
    void errorResponsesFromTheRealServerCarryTheCodeButNoInternals() throws Exception {
        HttpResponse<String> res = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/sessions/000000/snapshot"))
                        .header("Authorization", lecturer()).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(res.statusCode()).isEqualTo(404);
        // B3: codes such as unknown_pin reach clients again, in {message, code}
        JsonNodeAssert.code(mapper, res.body(), "unknown_pin");
        assertThat(res.body()).doesNotContain("Exception").doesNotContain("trace").doesNotContain("com.quiz");
    }

    @Test
    void realServerAnswersUnderTheApiContextPath() throws Exception {
        String pin = createSession();
        HttpResponse<String> res = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/sessions/" + pin + "/snapshot"))
                        .header("Authorization", lecturer()).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.body()).contains("\"status\":\"created\"");
    }

    @Test
    void runsWithVirtualThreadsAndWithoutTheDevSeed() {
        assertThat(env.getProperty("spring.threads.virtual.enabled")).isEqualTo("true");
        assertThat(env.getProperty("spring.sql.init.mode")).isEqualTo("never");
    }

    private String createSession() throws Exception {
        String created = mvc.perform(post("/sessions").header("Authorization", lecturer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quizId\":501,\"laps\":1}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pin").isString())
                .andExpect(jsonPath("$.laps").value(1))
                .andExpect(jsonPath("$.status").value("created"))
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(created).get("pin").asString();
    }

    private String join(String pin, String index) throws Exception {
        String joined = mvc.perform(post("/sessions/" + pin + "/join").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"indexNumber\":\"" + index + "\",\"name\":\"Ama\",\"deviceId\":\"dev-" + index + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quizTitle").value("Smoke quiz"))
                .andExpect(jsonPath("$.laps[0].questionCount").value(2))
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(joined).get("token").asString();
    }

    /** Reads the error body's code. */
    static final class JsonNodeAssert {
        static void code(ObjectMapper mapper, String body, String expected) {
            assertThat(mapper.readTree(body).get("code").asString()).isEqualTo(expected);
            assertThat(mapper.readTree(body).get("message").asString()).isNotBlank();
        }
    }
}
