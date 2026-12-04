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
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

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

    @Test
    void aCourseInUseCannotBeDeleted() throws Exception {
        when(usage.inUse(anyLong())).thenReturn(true);
        mvc.perform(delete("/courses/" + courseId).header("Authorization", lecturer))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("course_in_use"));
    }
}
