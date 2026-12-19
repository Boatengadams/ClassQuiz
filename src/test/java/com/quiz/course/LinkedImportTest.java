package com.quiz.course;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import com.quiz.common.Tokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B50: importing lists with linked students, on a course register and on a class, with the real link lookup. */
class LinkedImportTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;

    String prefix;
    String lecturer;
    String courseId;
    String classId;

    @BeforeEach
    void courseAndClass() throws Exception {
        prefix = UUID.randomUUID().toString().substring(0, 8).toLowerCase();
        lecturer = TestAuth.bearer(jwt, TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b50"), "correct-horse-1"),
                "LECTURER");
        courseId = created("/courses", Map.of("code", "C" + prefix, "title", "Marketing", "term", "2026/27 S1"));
        classId = created("/classes", Map.of("name", "Class " + prefix));
    }

    private ResultActions send(String path, Map<String, String> body) throws Exception {
        return mvc.perform(post(path).header("Authorization", lecturer).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    private String created(String path, Map<String, String> body) throws Exception {
        return mapper.readTree(send(path, body).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString()).get("id").asString();
    }

    private String members(String on) {
        return on.equals("course") ? "/courses/" + courseId + "/students" : "/classes/" + classId + "/members";
    }

    private String index(int n) {
        return prefix + n;
    }

    private void link(int count) {
        for (int n = 0; n < count; n++) {
            jdbc.update("INSERT INTO students (index_number, google_sub, ref_hash) VALUES (?, ?, ?)", index(n),
                    "sub-" + index(n), Tokens.sha256(index(n) + ":r-" + index(n)));
        }
    }

    /** Students {@code from} to {@code to - 1}; the first {@code wrong} of them get a wrong ref. */
    private String csv(int from, int to, int wrong) {
        StringBuilder csv = new StringBuilder("name,refId,indexNumber\n");
        for (int n = from; n < to; n++) {
            csv.append("Ama Student,").append(n < from + wrong ? "X-" : "R-").append(index(n)).append(',')
                    .append(index(n)).append('\n');
        }
        return csv.toString();
    }

    private ResultActions importCsv(String on, String csv) throws Exception {
        return mvc.perform(multipart(members(on) + "/import")
                .file(new MockMultipartFile("file", "list.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                .header("Authorization", lecturer));
    }

    private ResultActions addWrong(String on, int n) throws Exception {
        return send(members(on), Map.of("name", "Ama Student", "refId", "X-" + n + prefix, "indexNumber", index(n)));
    }

    private int saved(String on) {
        return on.equals("course")
                ? jdbc.queryForObject("SELECT COUNT(*) FROM register_rows WHERE course_id = ?", Integer.class, courseId)
                : jdbc.queryForObject("SELECT COUNT(*) FROM class_members WHERE class_id = ?", Integer.class, classId);
    }

    private List<String> refused(String on) {
        return jdbc.queryForList("SELECT CAST(details AS CHAR) FROM audit_log WHERE action = ? AND target = ? "
                        + "AND JSON_VALUE(details, '$.rateLimited') IN ('true', '1') ORDER BY id", String.class,
                on.equals("course") ? "register.ref_mismatch" : "class.ref_mismatch",
                on.equals("course") ? "course:" + courseId : "class:" + classId);
    }

    @ParameterizedTest
    @ValueSource(strings = {"course", "class"})
    void aListOfLinkedStudentsWithTheRightRefsUsesOneAttempt(String on) throws Exception {
        link(510);
        importCsv(on, csv(0, 500, 0)).andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(500)).andExpect(jsonPath("$.skipped").value(0));
        assertThat(saved(on)).isEqualTo(500);
        for (int n = 500; n < 509; n++) {
            addWrong(on, n).andExpect(status().isConflict());
        }
        addWrong(on, 509).andExpect(status().isTooManyRequests());
    }

    @ParameterizedTest
    @ValueSource(strings = {"course", "class"})
    void eachWrongRefUsesAnAttemptAndIsSkipped(String on) throws Exception {
        link(13);
        importCsv(on, csv(0, 12, 9)).andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(3)).andExpect(jsonPath("$.skipped").value(9))
                .andExpect(jsonPath("$.rows[0].reason").value("ref_mismatch_linked"));
        addWrong(on, 12).andExpect(status().isTooManyRequests());
    }

    @ParameterizedTest
    @ValueSource(strings = {"course", "class"})
    void anImportThatRunsOutOfAttemptsSavesNothingAndIsAudited(String on) throws Exception {
        link(12);
        // a student who isn't linked comes first, so a row was already accepted when the attempts run out
        String csv = csv(0, 12, 10).replace("indexNumber\n", "indexNumber\nKofi New,N-" + prefix + ",n" + prefix + "\n");
        importCsv(on, csv).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("rate_limited"));
        assertThat(saved(on)).isZero();
        assertThat(refused(on)).hasSize(1);
        for (int n = 0; n < 10; n++) {
            assertThat(refused(on).getFirst()).contains("\"" + index(n) + "\"");
        }
        assertThat(refused(on).getFirst()).doesNotContain("X-");
    }

    @ParameterizedTest
    @ValueSource(strings = {"course", "class"})
    void aSpentLimitRefusesRightAndWrongRefsAlikeButNotOtherStudents(String on) throws Exception {
        link(12);
        for (int n = 0; n < 10; n++) {
            addWrong(on, n).andExpect(status().isConflict());
        }
        importCsv(on, csv(10, 11, 0)).andExpect(status().isTooManyRequests());
        importCsv(on, csv(10, 11, 1)).andExpect(status().isTooManyRequests());
        assertThat(refused(on)).hasSize(2);
        assertThat(saved(on)).isZero();
        importCsv(on, csv(100, 103, 0)).andExpect(status().isOk()).andExpect(jsonPath("$.imported").value(3));
    }
}
