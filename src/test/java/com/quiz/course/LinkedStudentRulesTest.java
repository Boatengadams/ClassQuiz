package com.quiz.course;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Rules that depend on later tasks (B5 links, B7/B8 sessions), with those lookups mocked. */
class LinkedStudentRulesTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;
    @MockitoBean StudentLinks links;
    @MockitoBean CourseUsage usage;

    String lecturer;
    String courseId;
    String rowId;

    @BeforeEach
    void linkedStudent() throws Exception {
        when(links.linked(anyCollection())).thenReturn(Set.of("700"));
        when(links.isLinked(anyString())).thenAnswer(a -> "700".equalsIgnoreCase(a.getArgument(0)));
        when(links.refMatches(anyString(), anyString())).thenAnswer(a ->
                !"700".equalsIgnoreCase(a.getArgument(0)) || "R-700".equalsIgnoreCase(a.getArgument(1)));
        when(usage.inUse(anyLong())).thenReturn(false);
        lecturer = TestAuth.bearer(jwt, TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("lnk"), "correct-horse-1"),
                "LECTURER");
        String code = "L" + UUID.randomUUID().toString().substring(0, 8);
        courseId = mapper.readTree(mvc.perform(post("/courses").header("Authorization", lecturer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code + "\",\"title\":\"Marketing\",\"term\":\"2026/27 S1\"}"))
                .andReturn().getResponse().getContentAsString()).get("id").asString();
        rowId = mapper.readTree(mvc.perform(post("/courses/" + courseId + "/students").header("Authorization", lecturer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Akua Linked\",\"refId\":\"R-700\",\"indexNumber\":\"700\"}"))
                .andExpect(jsonPath("$.linked").value(true))
                .andReturn().getResponse().getContentAsString()).get("id").asString();
    }

    private org.springframework.test.web.servlet.ResultActions edit(String bearer, Map<String, String> body)
            throws Exception {
        return mvc.perform(put("/courses/" + courseId + "/students/" + rowId).header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    @Test
    void theListShowsWhoIsLinked() throws Exception {
        mvc.perform(get("/courses/" + courseId + "/students").header("Authorization", lecturer))
                .andExpect(jsonPath("$.items[0].linked").value(true));
    }

    @Test
    void aLecturerCannotChangeALinkedStudentsIndexOrRefButCanFixTheName() throws Exception {
        edit(lecturer, Map.of("name", "Akua L.", "indexNumber", "701"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("student_linked"));
        edit(lecturer, Map.of("name", "Akua L.", "indexNumber", "700", "refId", "R-701"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("student_linked"));
        edit(lecturer, Map.of("name", "Akua L.", "indexNumber", "700"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Akua L."));
    }

    @Test
    void anAdminMustGiveAReason() throws Exception {
        String admin = TestAuth.adminBearer(jwt, jdbc);
        edit(admin, Map.of("name", "Akua Linked", "indexNumber", "701"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("reason_required"));
        edit(admin, Map.of("name", "Akua Linked", "indexNumber", "701", "reason", "Typo in the faculty list"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.indexNumber").value("701"));
        String reason = jdbc.queryForObject("SELECT reason FROM audit_log WHERE action = 'register.update' "
                + "AND target = ? ORDER BY id DESC LIMIT 1", String.class, "register_row:" + rowId);
        assertThat(reason).isEqualTo("Typo in the faculty list");
    }

    private org.springframework.test.web.servlet.ResultActions remove(String bearer, String reason) throws Exception {
        var request = delete("/courses/" + courseId + "/students/" + rowId).header("Authorization", bearer);
        if (reason != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("reason", reason)));
        }
        return mvc.perform(request);
    }

    private org.springframework.test.web.servlet.ResultActions add(String bearer, String ref, String index)
            throws Exception {
        return mvc.perform(post("/courses/" + courseId + "/students").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("name", "Akua Linked", "refId", ref, "indexNumber", index))));
    }

    @Test
    void onlyAnAdminWithAReasonRemovesALinkedStudent() throws Exception {
        remove(lecturer, null).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("student_linked"));
        remove(lecturer, "Left the course").andExpect(status().isForbidden());
        String admin = TestAuth.adminBearer(jwt, jdbc);
        remove(admin, null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("reason_required"));
        remove(admin, "Hi").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
        remove(admin, "Withdrew from the course").andExpect(status().isNoContent());
        String reason = jdbc.queryForObject("SELECT reason FROM audit_log WHERE action = 'register.remove' "
                + "AND target = ?", String.class, "register_row:" + rowId);
        assertThat(reason).isEqualTo("Withdrew from the course");
    }

    @Test
    void reAddingALinkedIndexNeedsTheLinkedRef() throws Exception {
        remove(TestAuth.adminBearer(jwt, jdbc), "Duplicate entry on the list").andExpect(status().isNoContent());
        add(lecturer, "R-999", "700").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ref_mismatch_linked"));
        add(lecturer, "r-700", "700").andExpect(status().isCreated());
    }

    @Test
    void mismatchAttemptsAreAuditedAndLimited() throws Exception {
        remove(TestAuth.adminBearer(jwt, jdbc), "Duplicate entry on the list").andExpect(status().isNoContent());
        // setUp's own add of index 700 used one attempt of the 10
        for (int i = 0; i < 9; i++) {
            add(lecturer, "R-9" + i, "700").andExpect(status().isConflict());
        }
        add(lecturer, "R-950", "700").andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("rate_limited"));
        // a spent limit answers the right ref the same way, so it can't be used to test refs
        add(lecturer, "R-700", "700").andExpect(status().isTooManyRequests());
        // and an import's attempts are audited even though the import is refused
        importCsv("name,refId,indexNumber\nAkua Linked,R-951,700\n").andExpect(status().isTooManyRequests());
        Integer audited = jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'register.ref_mismatch' "
                + "AND target = ?", Integer.class, "course:" + courseId);
        assertThat(audited).isEqualTo(12);   // 9 wrong refs + 3 refused by the limit
        String details = jdbc.queryForObject("SELECT CAST(details AS CHAR) FROM audit_log WHERE action = "
                + "'register.ref_mismatch' AND target = ? LIMIT 1", String.class, "course:" + courseId);
        assertThat(details).contains("700").doesNotContain("R-9");
    }

    @Test
    void importingALinkedIndexNeedsTheLinkedRef() throws Exception {
        remove(TestAuth.adminBearer(jwt, jdbc), "Duplicate entry on the list").andExpect(status().isNoContent());
        importCsv("name,refId,indexNumber\nAkua Linked,R-999,700\n")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].status").value("skipped"))
                .andExpect(jsonPath("$.rows[0].reason").value("ref_mismatch_linked"))
                .andExpect(jsonPath("$.imported").value(0));
        importCsv("name,refId,indexNumber\nAkua Linked,R-700,700\n")
                .andExpect(jsonPath("$.rows[0].status").value("imported"));
    }

    private org.springframework.test.web.servlet.ResultActions importCsv(String csv) throws Exception {
        return mvc.perform(multipart("/courses/" + courseId + "/students/import")
                .file(new MockMultipartFile("file", "r.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                .header("Authorization", lecturer));
    }

    @Test
    void anEditCannotMoveARowOntoALinkedIndexWithAnotherRef() throws Exception {
        String other = mapper.readTree(add(lecturer, "R-800", "800").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).get("id").asString();
        remove(TestAuth.adminBearer(jwt, jdbc), "Duplicate entry on the list").andExpect(status().isNoContent());
        mvc.perform(put("/courses/" + courseId + "/students/" + other).header("Authorization", lecturer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Someone\",\"indexNumber\":\"700\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ref_mismatch_linked"));
    }

    @Test
    void anAdminWithAReasonMayCorrectALinkedStudentsRef() throws Exception {
        edit(TestAuth.adminBearer(jwt, jdbc), Map.of("name", "Akua Linked", "indexNumber", "700", "refId", "R-701",
                "reason", "Ref was mistyped in the faculty list"))
                .andExpect(status().isOk());
    }

    @Test
    void aCourseInUseCannotBeDeleted() throws Exception {
        when(usage.inUse(anyLong())).thenReturn(true);
        mvc.perform(delete("/courses/" + courseId).header("Authorization", lecturer))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("course_in_use"));
    }
}
