package com.quiz.course;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Courses and registers (B4): ownership, duplicates per course, write-only ref, paging, import, audit. */
class CourseRegisterApiTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;

    String owner;
    String other;
    long ownerId;

    @BeforeEach
    void lecturers() {
        ownerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("own"), "correct-horse-1");
        owner = TestAuth.bearer(jwt, ownerId, "LECTURER");
        other = TestAuth.bearer(jwt, TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("oth"), "correct-horse-1"),
                "LECTURER");
    }

    // ── courses ──

    @Test
    void lecturerCreatesListsEditsAndDeletesOwnCourse() throws Exception {
        String id = createCourse(owner);
        JsonNode list = json(mvc.perform(get("/courses").header("Authorization", owner)).andExpect(status().isOk()));
        assertThat(list.findValuesAsString("id")).contains(id);
        mvc.perform(put("/courses/" + id).header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"BMGT 352\",\"title\":\"Operations\",\"term\":\"2026/27 S1\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("BMGT 352"))
                .andExpect(jsonPath("$.lecturers[0].id").value(String.valueOf(ownerId)))
                .andExpect(jsonPath("$.lecturers.length()").value(1));
        mvc.perform(delete("/courses/" + id).header("Authorization", owner)).andExpect(status().isNoContent());
        assertThat(audits("course.%", "course:" + id)).isEqualTo(3);
    }

    @Test
    void sameCodeAndTermIsAConflict() throws Exception {
        String code = uniqueCode();
        createCourse(owner, code);
        course(other, code).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("course_exists"));
    }

    @Test
    void anotherLecturersCourseIsNotFoundButAnAdminSeesIt() throws Exception {
        String id = createCourse(owner);
        mvc.perform(get("/courses/" + id).header("Authorization", other))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("course_not_found"));
        mvc.perform(get("/courses/" + id + "/students").header("Authorization", other))
                .andExpect(status().isNotFound());
        mvc.perform(get("/courses").header("Authorization", other))
                .andExpect(jsonPath("$[?(@.id == '" + id + "')]").isEmpty());
        mvc.perform(get("/courses/" + id).header("Authorization", TestAuth.adminBearer(jwt, jdbc)))
                .andExpect(status().isOk());
    }

    @Test
    void studentsAndAnonymousCannotReachCourses() throws Exception {
        mvc.perform(get("/courses")).andExpect(status().isUnauthorized());
        mvc.perform(get("/courses").header("Authorization", TestAuth.studentBearer(jwt)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/courses/1/students").header("Authorization", TestAuth.studentBearer(jwt)))
                .andExpect(status().isForbidden());
    }

    @Test
    void invalidCourseInputIsRejected() throws Exception {
        mvc.perform(post("/courses").header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"B\",\"title\":\"\",\"term\":\"x\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
    }

    // ── register rows ──

    @Test
    void addsARowWithoutEverReturningTheRef() throws Exception {
        String id = createCourse(owner);
        String body = addRow(owner, id, "Ama Mensah", "REF-SECRET-1", "20123456")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.refSet").value(true)).andExpect(jsonPath("$.linked").value(false))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("REF-SECRET-1").doesNotContain("refId");
        String list = mvc.perform(get("/courses/" + id + "/students").header("Authorization", owner))
                .andExpect(jsonPath("$.total").value(1)).andReturn().getResponse().getContentAsString();
        assertThat(list).doesNotContain("REF-SECRET-1");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM students WHERE index_number = '20123456'",
                Integer.class)).isEqualTo(1);
        String audit = jdbc.queryForObject(
                "SELECT CAST(details AS CHAR) FROM audit_log WHERE action = 'register.add' ORDER BY id DESC LIMIT 1",
                String.class);
        assertThat(audit).contains("20123456").doesNotContain("REF-SECRET-1");
    }

    @Test
    void onlyTheCoursesLecturersAndAdminsAddEditImportAndRemoveStudents() throws Exception {
        String id = createCourse(owner);
        String row = json(addRow(owner, id, "Ama Mensah", "R-1", "301").andExpect(status().isCreated()))
                .get("id").asString();
        String student = TestAuth.studentBearer(jwt);
        String rowBody = "{\"name\":\"Kofi\",\"indexNumber\":\"302\",\"refId\":\"R-2\"}";
        String csv = "name,refId,indexNumber\nKofi,R-2,302\n";

        // students: refused on every change
        addRow(student, id, "Kofi", "R-2", "302").andExpect(status().isForbidden());
        mvc.perform(put("/courses/" + id + "/students/" + row).header("Authorization", student)
                .contentType(MediaType.APPLICATION_JSON).content(rowBody)).andExpect(status().isForbidden());
        importCsv(student, id, csv, "r.csv").andExpect(status().isForbidden());
        mvc.perform(delete("/courses/" + id + "/students/" + row).header("Authorization", student))
                .andExpect(status().isForbidden());

        // no sign-in: refused on every change
        mvc.perform(post("/courses/" + id + "/students").contentType(MediaType.APPLICATION_JSON).content(rowBody))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/courses/" + id + "/students/" + row).contentType(MediaType.APPLICATION_JSON)
                .content(rowBody)).andExpect(status().isUnauthorized());
        mvc.perform(delete("/courses/" + id + "/students/" + row)).andExpect(status().isUnauthorized());

        // a lecturer who doesn't teach the course: as if it didn't exist
        addRow(other, id, "Kofi", "R-2", "302").andExpect(status().isNotFound());
        mvc.perform(put("/courses/" + id + "/students/" + row).header("Authorization", other)
                .contentType(MediaType.APPLICATION_JSON).content(rowBody)).andExpect(status().isNotFound());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM register_rows WHERE course_id = ?", Integer.class,
                Long.parseLong(id))).isEqualTo(1);

        // an admin adds and removes on any lecturer's course
        String admin = TestAuth.adminBearer(jwt, jdbc);
        String added = json(addRow(admin, id, "Kofi Boateng", "R-2", "302").andExpect(status().isCreated()))
                .get("id").asString();
        mvc.perform(delete("/courses/" + id + "/students/" + added).header("Authorization", admin))
                .andExpect(status().isNoContent());
        mvc.perform(delete("/courses/" + id + "/students/" + row).header("Authorization", admin))
                .andExpect(status().isNoContent());
    }

    @Test
    void duplicatesAreCheckedPerCourseOnly() throws Exception {
        String first = createCourse(owner);
        String second = createCourse(owner);
        addRow(owner, first, "Ama Mensah", "R-1", "111").andExpect(status().isCreated());
        addRow(owner, first, "Kofi Boateng", "R-2", "111")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("duplicate_index"));
        addRow(owner, first, "Kofi Boateng", "r-1", "222")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("duplicate_ref"));
        addRow(owner, second, "Ama Mensah", "R-1", "111").andExpect(status().isCreated());
    }

    @Test
    void editsAndRemovesRowsWithAudit() throws Exception {
        String id = createCourse(owner);
        String row = json(addRow(owner, id, "Ama Mensah", "R-1", "111")).get("id").asString();
        mvc.perform(put("/courses/" + id + "/students/" + row).header("Authorization", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Ama K. Mensah\",\"indexNumber\":\"112\",\"refId\":\"R-9\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.indexNumber").value("112"))
                .andExpect(jsonPath("$.name").value("Ama K. Mensah"));
        assertThat(jdbc.queryForObject("SELECT ref_id FROM register_rows WHERE id = ?", String.class,
                Long.parseLong(row))).isEqualTo("R-9");
        String audit = jdbc.queryForObject("SELECT CAST(details AS CHAR) FROM audit_log WHERE action = "
                + "'register.update' AND target = ?", String.class, "register_row:" + row);
        assertThat(audit).contains("\"refChanged\":true").doesNotContain("R-9").doesNotContain("R-1");

        // leaving refId out keeps the stored ref
        mvc.perform(put("/courses/" + id + "/students/" + row).header("Authorization", owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Ama Mensah\",\"indexNumber\":\"112\"}"))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT ref_id FROM register_rows WHERE id = ?", String.class,
                Long.parseLong(row))).isEqualTo("R-9");

        mvc.perform(delete("/courses/" + id + "/students/" + row).header("Authorization", other))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/courses/" + id + "/students/" + row).header("Authorization", owner))
                .andExpect(status().isNoContent());
        mvc.perform(delete("/courses/" + id + "/students/" + row).header("Authorization", owner))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("row_not_found"));
        assertThat(audits("register.remove", "register_row:" + row)).isEqualTo(1);
    }

    @Test
    void aRowOfAnotherCourseIsNotFound() throws Exception {
        String mine = createCourse(owner);
        String also = createCourse(owner);
        String row = json(addRow(owner, mine, "Ama Mensah", "R-1", "111")).get("id").asString();
        mvc.perform(delete("/courses/" + also + "/students/" + row).header("Authorization", owner))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("row_not_found"));
    }

    @Test
    void invalidRowsAreRejected() throws Exception {
        String id = createCourse(owner);
        addRow(owner, id, "Ama Mensah", "R 1", "111").andExpect(status().isBadRequest());
        addRow(owner, id, "  A  ", "R1", "111").andExpect(status().isBadRequest());
        addRow(owner, id, "Ama Mensah", "R1", "1;DROP").andExpect(status().isBadRequest());
    }

    @Test
    void pagesByNameWithCursorAndFilter() throws Exception {
        String id = createCourse(owner);
        List<String> names = List.of("Esi", "Abena", "Kojo", "Abena", "Yaw");
        for (int i = 0; i < names.size(); i++) {
            addRow(owner, id, names.get(i) + " Test", "R" + i, "90" + i).andExpect(status().isCreated());
        }
        List<String> seen = new ArrayList<>();
        String cursor = null;
        do {
            var request = get("/courses/" + id + "/students").header("Authorization", owner).param("limit", "2");
            if (cursor != null) {
                request.param("cursor", cursor);
            }
            JsonNode page = json(mvc.perform(request).andExpect(status().isOk()));
            assertThat(page.get("total").asInt()).isEqualTo(5);
            page.get("items").forEach(item -> seen.add(item.get("name").asString()));
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
        } while (cursor != null);
        assertThat(seen).containsExactly("Abena Test", "Abena Test", "Esi Test", "Kojo Test", "Yaw Test");

        mvc.perform(get("/courses/" + id + "/students").header("Authorization", owner).param("q", "kOj"))
                .andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].name").value("Kojo Test"));
        mvc.perform(get("/courses/" + id + "/students").header("Authorization", owner).param("q", "%"))
                .andExpect(jsonPath("$.total").value(0));
        mvc.perform(get("/courses/" + id + "/students").header("Authorization", owner).param("limit", "201"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/courses/" + id + "/students").header("Authorization", owner).param("cursor", "bogus"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_cursor"));
    }

    @Test
    void aCursorFromAnotherCourseIsInvalid() throws Exception {
        String mine = createCourse(owner);
        String also = createCourse(owner);
        String row = json(addRow(owner, mine, "Ama Mensah", "R-1", "111")).get("id").asString();
        mvc.perform(get("/courses/" + also + "/students").header("Authorization", owner)
                        .param("cursor", com.quiz.common.Paging.encode(Long.parseLong(row))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_cursor"));
    }

    // ── import ──

    @Test
    void importsGoodRowsAndReportsEveryRow() throws Exception {
        String id = createCourse(owner);
        addRow(owner, id, "Existing Student", "R-OLD", "500").andExpect(status().isCreated());
        String csv = """
                indexNumber,name,refId
                501,Ama Mensah,R-1
                502,Kofi Boateng,R-2
                501,Ama Again,R-3
                500,Clash Index,R-4
                503,Clash Ref,r-old
                504,X,R-5
                """;
        JsonNode report = json(importCsv(owner, id, csv, "register.csv").andExpect(status().isOk()));
        assertThat(report.get("imported").asInt()).isEqualTo(2);
        assertThat(report.get("skipped").asInt()).isEqualTo(4);
        List<String> reasons = new ArrayList<>();
        report.get("rows").forEach(r -> reasons.add(r.get("row").asInt() + ":" + r.get("status").asString() + ":"
                + (r.get("reason").isNull() ? "" : r.get("reason").asString())));
        assertThat(reasons).containsExactly("2:imported:", "3:imported:", "4:skipped:duplicate_in_file",
                "5:skipped:duplicate_index", "6:skipped:duplicate_ref", "7:skipped:invalid_name");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM register_rows WHERE course_id = ?", Integer.class,
                Long.parseLong(id))).isEqualTo(3);
        String audit = jdbc.queryForObject("SELECT CAST(details AS CHAR) FROM audit_log WHERE action = "
                + "'register.import' AND target = ?", String.class, "course:" + id);
        assertThat(audit).contains("\"imported\":2").contains("\"skipped\":4");
    }

    @Test
    void importRejectsBadFiles() throws Exception {
        String id = createCourse(owner);
        importCsv(owner, id, "name,ref\nA,B\n", "r.csv")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("csv_header_invalid"))
                .andExpect(jsonPath("$.details.missing[0]").value("refId"));
        mvc.perform(multipart("/courses/" + id + "/students/import").file(new MockMultipartFile("file", "r.csv",
                        "text/csv", new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 0}))
                        .header("Authorization", owner))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("unsupported_file_type"));
        mvc.perform(multipart("/courses/" + id + "/students/import").file(new MockMultipartFile("file", "r.csv",
                        "text/csv", new byte[(int) RegisterCsv.MAX_BYTES + 1]))
                        .header("Authorization", owner))
                .andExpect(status().isContentTooLarge()).andExpect(jsonPath("$.code").value("file_too_large"))
                .andExpect(jsonPath("$.details.maxBytes").value(RegisterCsv.MAX_BYTES));
        importCsv(other, id, "name,refId,indexNumber\nAma,R1,1\n", "r.csv").andExpect(status().isNotFound());
    }

    // ── helpers ──

    private String uniqueCode() {
        return "C" + UUID.randomUUID().toString().substring(0, 8);
    }

    private ResultActions course(String bearer, String code) throws Exception {
        return mvc.perform(post("/courses").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + code + "\",\"title\":\"Business Strategy\",\"term\":\"2026/27 S1\"}"));
    }

    private String createCourse(String bearer) throws Exception {
        return createCourse(bearer, uniqueCode());
    }

    private String createCourse(String bearer, String code) throws Exception {
        return json(course(bearer, code).andExpect(status().isCreated())).get("id").asString();
    }

    private ResultActions addRow(String bearer, String courseId, String name, String ref, String index)
            throws Exception {
        String body = mapper.writeValueAsString(java.util.Map.of("name", name, "refId", ref, "indexNumber", index));
        return mvc.perform(post("/courses/" + courseId + "/students").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions importCsv(String bearer, String courseId, String csv, String filename) throws Exception {
        return mvc.perform(multipart("/courses/" + courseId + "/students/import")
                .file(new MockMultipartFile("file", filename, "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                .header("Authorization", bearer));
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private int audits(String actionLike, String target) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action LIKE ? AND target = ?",
                Integer.class, actionLike, target);
        return n == null ? 0 : n;
    }
}
