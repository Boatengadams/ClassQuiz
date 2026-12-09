package com.quiz.course;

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

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B23: course text is cleaned with the OWASP sanitizer before it is stored. */
class CourseTextCleaningTest extends MariaDbTestBase {

    static final String MARKUP = "<img src=x onerror=alert(1)><script>alert(2)</script>";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;

    String lecturer;

    @BeforeEach
    void account() {
        long id = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("clean"), "correct-horse-1");
        lecturer = TestAuth.bearer(jwt, id, "LECTURER");
    }

    @Test
    void markupAndControlCharactersAreRemovedOnCreate() throws Exception {
        String code = uniqueCode();
        JsonNode course = json(send(post("/courses"), body(" <b>" + code + "</b> ",
                MARKUP + "Business\u0007  <i>Strategy</i>",
                "<p>Week 1:\tmarkets</p>\r\nWeek 2: AT&amp;T and R&D\u0000" + MARKUP,
                "2026/27\u0000 S1")).andExpect(status().isCreated()));

        assertThat(course.get("code").asString()).isEqualTo(code);
        assertThat(course.get("title").asString()).isEqualTo("Business Strategy");
        assertThat(course.get("description").asString()).isEqualTo("Week 1:\tmarkets\nWeek 2: AT&T and R&D");
        assertThat(course.get("term").asString()).isEqualTo("2026/27 S1");

        String stored = jdbc.queryForObject("SELECT CONCAT(title, '|', description) FROM courses WHERE id = ?",
                String.class, Long.parseLong(course.get("id").asString()));
        assertThat(stored).doesNotContain("<", ">", "\u0007", "\u0000", "alert");
    }

    @Test
    void markupIsRemovedOnUpdate() throws Exception {
        String code = uniqueCode();
        String id = json(send(post("/courses"), body(code, "Plain title", null, "2026/27 S1"))
                .andExpect(status().isCreated())).get("id").asString();

        send(put("/courses/" + id), body(code, "New <u>title</u>" + MARKUP, MARKUP, "2026/27 S1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("New title"))
                .andExpect(jsonPath("$.description").doesNotExist());
    }

    @Test
    void textThatIsTooShortAfterCleaningIsRefused() throws Exception {
        send(post("/courses"), body(uniqueCode(), MARKUP, null, "2026/27 S1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"))
                .andExpect(jsonPath("$.details.fields.title").exists());
        send(post("/courses"), body("<b>X</b>", "A title", null, "2026/27 S1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.code").exists());
        send(post("/courses"), body(uniqueCode(), "A title", null, "\u0000\u0007<i></i>"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.term").exists());
    }

    private static String uniqueCode() {
        return "CL" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }

    private static Map<String, Object> body(String code, String title, String description, String term) {
        Map<String, Object> body = new HashMap<>();
        body.put("code", code);
        body.put("title", title);
        body.put("description", description);
        body.put("term", term);
        return body;
    }

    private ResultActions send(MockHttpServletRequestBuilder req, Object body) throws Exception {
        return mvc.perform(req.header("Authorization", lecturer).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }
}
