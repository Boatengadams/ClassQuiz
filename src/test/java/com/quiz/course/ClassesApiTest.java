package com.quiz.course;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import com.quiz.common.Tokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B18: classes of students whose courses keep their registers in sync. */
class ClassesApiTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;

    String admin;
    long aliceId;
    String alice;
    long bobId;
    String bob;
    String p;          // a per-test prefix, so names and indexes never clash between tests
    long aliceCourse;
    long bobCourse;

    @BeforeEach
    void setUp() {
        admin = TestAuth.adminBearer(jwt, jdbc);
        aliceId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("alice"), "correct-horse-1");
        alice = TestAuth.bearer(jwt, aliceId, "LECTURER");
        bobId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("bob"), "correct-horse-1");
        bob = TestAuth.bearer(jwt, bobId, "LECTURER");
        p = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
        aliceCourse = course("AL" + p, aliceId);
        bobCourse = course("BO" + p, bobId);
    }

    // ── helpers ──

    private long course(String code, long lecturerId) {
        jdbc.update("INSERT INTO courses (code, title, term, created_by) VALUES (?, 'Course', '2026/27', ?)", code,
                lecturerId);
        TestAuth.teach(jdbc, code);
        return jdbc.queryForObject("SELECT id FROM courses WHERE code = ?", Long.class, code);
    }

    private ResultActions send(MockHttpServletRequestBuilder req, String bearer, Object body) throws Exception {
        req.header("Authorization", bearer);
        if (body != null) {
            req.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        }
        return mvc.perform(req);
    }

    private JsonNode json(ResultActions r) throws Exception {
        return mapper.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private String newClass(String bearer, String name) throws Exception {
        return json(send(post("/classes"), bearer, Map.of("name", name)).andExpect(status().isCreated()))
                .get("id").asString();
    }

    private ResultActions addMember(String bearer, String classId, String index, String ref, String name)
            throws Exception {
        return send(post("/classes/" + classId + "/members"), bearer,
                Map.of("name", name, "refId", ref, "indexNumber", index));
    }

    /** The register rows of a course: index → class id (null when the course added it itself). */
    private Map<String, Object> register(long course) {
        Map<String, Object> out = new java.util.HashMap<>();
        jdbc.query("SELECT index_number, class_id FROM register_rows WHERE course_id = ?",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> out.put(rs.getString(1), rs.getObject(2)),
                course);
        return out;
    }

    private void link(String index, String ref) {
        jdbc.update("INSERT IGNORE INTO students (index_number) VALUES (?)", index);
        jdbc.update("UPDATE students SET google_sub = ?, linked_at = NOW(3), ref_hash = ? WHERE index_number = ?",
                "sub-" + index, Tokens.sha256(index.toLowerCase(Locale.ROOT) + ":" + ref.toLowerCase(Locale.ROOT)),
                index);
    }

    private int audits(String action) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = ?", Integer.class, action);
    }

    // ── tests ──

    @Test
    void membersJoinEveryAssignedCourseAndLeaveOnlyWhatTheClassAdded() throws Exception {
        String cs1 = newClass(alice, "CS1 " + p);
        addMember(alice, cs1, p + "01", "R" + p + "01", "Ama Mensah").andExpect(status().isCreated())
                .andExpect(jsonPath("$.indexNumber").value(p + "01")).andExpect(jsonPath("$.refId").doesNotExist());
        // the course already had one of the future members
        jdbc.update("INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, 'Kofi', ?, ?)",
                aliceCourse, "R" + p + "02", p + "02");
        addMember(alice, cs1, p + "02", "R" + p + "02", "Kofi Boateng").andExpect(status().isCreated());

        send(put("/classes/" + cs1 + "/courses/" + aliceCourse), alice, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.added").value(1)).andExpect(jsonPath("$.kept").value(1));
        assertThat(register(aliceCourse)).containsEntry(p + "01", Long.parseLong(cs1)).containsEntry(p + "02", null);
        // assigning again changes nothing
        send(put("/classes/" + cs1 + "/courses/" + aliceCourse), alice, null).andExpect(jsonPath("$.added").value(0));

        // a member added later joins the course at once
        addMember(alice, cs1, p + "03", "R" + p + "03", "Esi Owusu").andExpect(status().isCreated());
        assertThat(register(aliceCourse)).containsKey(p + "03");

        // removing a member removes the class's row only
        send(delete("/classes/" + cs1 + "/members/" + p + "03"), alice, null).andExpect(status().isNoContent());
        assertThat(register(aliceCourse)).doesNotContainKey(p + "03");
        send(delete("/classes/" + cs1 + "/members/" + p + "02"), alice, null).andExpect(status().isNoContent());
        assertThat(register(aliceCourse)).containsKey(p + "02");   // the course's own row stays

        // unassigning removes the rows the class added
        send(delete("/classes/" + cs1 + "/courses/" + aliceCourse), alice, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.removed").value(1));
        assertThat(register(aliceCourse)).containsOnlyKeys(p + "02");
        assertThat(audits("class.course_unassign")).isPositive();
    }

    @Test
    void aStudentIsInOneClassAndOthersDontLearnWhichUnlessTheyMaySee() throws Exception {
        String cs1 = newClass(alice, "CS1 " + p);
        String cs2 = newClass(bob, "CS2 " + p);
        addMember(alice, cs1, p + "11", "R" + p + "11", "Yaw Mensah").andExpect(status().isCreated());
        addMember(bob, cs2, p + "11", "X" + p + "11", "Yaw Mensah").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("student_in_other_class"))
                .andExpect(jsonPath("$.details.className").doesNotExist());
        // the admin may see every class, so the admin is told which
        addMember(admin, cs2, p + "11", "X" + p + "11", "Yaw Mensah").andExpect(status().isConflict())
                .andExpect(jsonPath("$.details.className").value("CS1 " + p));
        addMember(alice, cs1, p + "11", "Z" + p, "Yaw").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("duplicate_index"));
        addMember(alice, cs1, p + "12", "R" + p + "11", "Adwoa").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("duplicate_ref"));
    }

    @Test
    void creatorsAndAdminsManageClassesAndOnlyTheyCanAttachTheirCourses() throws Exception {
        String cs1 = newClass(alice, "CS1 " + p);
        send(post("/classes"), bob, Map.of("name", "CS1 " + p)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("class_name_taken"));
        JsonNode bobsView = json(send(get("/classes/" + cs1), bob, null).andExpect(status().isOk()));
        assertThat(bobsView.get("canManage").asBoolean()).isFalse();
        assertThat(bobsView.get("canSeeMembers").asBoolean()).isFalse();

        // bob can't change alice's class, or attach his course to it (that would pull her class onto his register)
        send(patch("/classes/" + cs1), bob, Map.of("name", "Mine")).andExpect(status().isForbidden());
        addMember(bob, cs1, p + "21", "R" + p + "21", "Abena").andExpect(status().isForbidden());
        send(put("/classes/" + cs1 + "/courses/" + bobCourse), bob, null).andExpect(status().isForbidden());
        // nor attach alice's course anywhere
        send(put("/classes/" + cs1 + "/courses/" + aliceCourse), bob, null).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("course_not_found"));

        // the admin attaches bob's course to alice's class; then bob may see the members and detach his course
        addMember(alice, cs1, p + "21", "R" + p + "21", "Abena Asante").andExpect(status().isCreated());
        send(put("/classes/" + cs1 + "/courses/" + bobCourse), admin, null).andExpect(status().isOk());
        JsonNode now = json(send(get("/classes/" + cs1), bob, null));
        assertThat(now.get("canSeeMembers").asBoolean()).isTrue();
        assertThat(now.get("members").get(0).get("indexNumber").asString()).isEqualTo(p + "21");
        assertThat(now.get("members").get(0).has("refId")).isFalse();
        send(delete("/classes/" + cs1 + "/courses/" + bobCourse), bob, null).andExpect(status().isOk());

        send(patch("/classes/" + cs1), admin, Map.of("name", "CS1A " + p)).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("CS1A " + p));
        send(get("/classes"), TestAuth.studentBearer(jwt), null).andExpect(status().isForbidden());
    }

    @Test
    void studentsAndAnonymousCannotAddOrRemoveClassMembers() throws Exception {
        String cs = newClass(alice, "CS-S " + p);
        addMember(alice, cs, p + "51", "R" + p + "51", "Esi").andExpect(status().isCreated());
        String student = TestAuth.studentBearer(jwt);
        addMember(student, cs, p + "52", "R" + p + "52", "Yaw").andExpect(status().isForbidden());
        send(post("/classes/" + cs + "/members/existing"), student, Map.of("indexNumbers", java.util.List.of(p + "51")))
                .andExpect(status().isForbidden());
        send(delete("/classes/" + cs + "/members/" + p + "51"), student, null).andExpect(status().isForbidden());
        mvc.perform(post("/classes/" + cs + "/members").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("name", "Yaw", "refId", "R" + p + "52",
                                "indexNumber", p + "52"))))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete("/classes/" + cs + "/members/" + p + "51")).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM class_members WHERE class_id = ?", Integer.class,
                Long.parseLong(cs))).isEqualTo(1);
        // the creator and an admin can remove
        send(delete("/classes/" + cs + "/members/" + p + "51"), admin, null).andExpect(status().isNoContent());
    }

    @Test
    void linkedStudentsKeepTheRegistersProtections() throws Exception {
        String cs1 = newClass(alice, "CS1 " + p);
        send(put("/classes/" + cs1 + "/courses/" + aliceCourse), alice, null).andExpect(status().isOk());
        link(p + "31", "R" + p + "31");
        addMember(alice, cs1, p + "31", "WRONG" + p, "Kwame").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ref_mismatch_linked"));
        assertThat(audits("class.ref_mismatch")).isPositive();
        addMember(alice, cs1, p + "31", "R" + p + "31", "Kwame Asare").andExpect(status().isCreated())
                .andExpect(jsonPath("$.linked").value(true));

        send(delete("/classes/" + cs1 + "/members/" + p + "31"), alice, null).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("student_linked"));
        send(delete("/classes/" + cs1 + "/courses/" + aliceCourse), alice, null).andExpect(status().isForbidden());
        send(delete("/classes/" + cs1), alice, null).andExpect(status().isForbidden());
        send(delete("/classes/" + cs1 + "/members/" + p + "31"), admin, null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("reason_required"));
        send(delete("/classes/" + cs1 + "/members/" + p + "31"), admin, Map.of("reason", "Moved to CS2"))
                .andExpect(status().isNoContent());
        assertThat(register(aliceCourse)).doesNotContainKey(p + "31");
    }

    @Test
    void aClassListImportsWithAPerRowReport() throws Exception {
        String cs1 = newClass(admin, "CS1 " + p);
        String other = newClass(admin, "CS9 " + p);
        addMember(admin, other, p + "44", "R" + p + "44", "Already Elsewhere").andExpect(status().isCreated());
        send(put("/classes/" + cs1 + "/courses/" + aliceCourse), admin, null).andExpect(status().isOk());
        String csv = "name,refId,indexNumber\n"
                + "Ama Mensah,R" + p + "41," + p + "41\n"
                + "Kofi Boateng,R" + p + "42," + p + "42\n"
                + "Kofi Again,R" + p + "43," + p + "42\n"
                + "Already Elsewhere,R" + p + "44," + p + "44\n"
                + ",R" + p + "45," + p + "45\n";
        JsonNode report = json(mvc.perform(multipart("/classes/" + cs1 + "/members/import")
                .file(new MockMultipartFile("file", "cs1.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                .header("Authorization", admin)).andExpect(status().isOk()));
        assertThat(report.get("imported").asInt()).isEqualTo(2);
        assertThat(report.get("skipped").asInt()).isEqualTo(3);
        assertThat(report.get("rows").findValuesAsString("reason"))
                .contains("duplicate_in_file", "student_in_other_class", "missing_field");
        assertThat(register(aliceCourse)).containsKeys(p + "41", p + "42");
    }

    @Test
    void existingStudentsAreCopiedFromRegistersTheCallerCanSee() throws Exception {
        jdbc.update("INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, 'Efua Mine', ?, ?)",
                aliceCourse, "R" + p + "51", p + "51");
        jdbc.update("INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, 'Yaa Bobs', ?, ?)",
                bobCourse, "R" + p + "52", p + "52");
        String cs1 = newClass(alice, "CS1 " + p);

        JsonNode found = json(send(get("/classes/" + cs1 + "/candidates").param("q", p), alice, null)
                .andExpect(status().isOk()));
        assertThat(found.findValuesAsString("indexNumber")).containsExactly(p + "51");   // not bob's student
        assertThat(found.toString()).doesNotContain("R" + p);                             // never a ref

        JsonNode report = json(send(post("/classes/" + cs1 + "/members/existing"), alice,
                Map.of("indexNumbers", List.of(p + "51", p + "52"))).andExpect(status().isOk()));
        assertThat(report.get("imported").asInt()).isEqualTo(1);
        assertThat(report.get("rows").get(1).get("reason").asString()).isEqualTo("not_found");
        assertThat(jdbc.queryForObject("SELECT ref_id FROM class_members WHERE index_number = ?", String.class,
                p + "51")).isEqualTo("R" + p + "51");

        send(get("/classes/" + cs1 + "/candidates").param("q", "x"), alice, null).andExpect(status().isBadRequest());
    }

    @Test
    void deletingAClassRemovesTheRowsItAdded() throws Exception {
        String cs1 = newClass(alice, "CS1 " + p);
        addMember(alice, cs1, p + "61", "R" + p + "61", "Akua Darko").andExpect(status().isCreated());
        send(put("/classes/" + cs1 + "/courses/" + aliceCourse), alice, null).andExpect(status().isOk());
        assertThat(register(aliceCourse)).containsKey(p + "61");
        send(delete("/classes/" + cs1), bob, null).andExpect(status().isForbidden());
        send(delete("/classes/" + cs1), alice, null).andExpect(status().isNoContent());
        assertThat(register(aliceCourse)).doesNotContainKey(p + "61");
        send(get("/classes/" + cs1), alice, null).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("class_not_found"));
    }
}
