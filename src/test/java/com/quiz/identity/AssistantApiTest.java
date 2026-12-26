package com.quiz.identity;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import com.quiz.common.Tokens;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B46 against MariaDB: teaching assistants (invites, sign-up, per-course access, removal, admin list, audit). */
class AssistantApiTest extends MariaDbTestBase {

    private static final String PASSWORD = "assistant-pass-1";
    private static final List<List<Double>> HALL = List.of(
            List.of(-1.5730, 6.6740), List.of(-1.5720, 6.6740), List.of(-1.5720, 6.6748),
            List.of(-1.5730, 6.6748), List.of(-1.5730, 6.6740));

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;

    String admin;
    long lecturerId;
    String lecturer;
    long otherLecturerId;
    String otherLecturer;
    String prefix;
    long ticked;
    long unticked;
    long othersCourse;

    @BeforeEach
    void setUp() {
        admin = TestAuth.adminBearer(jwt, jdbc);
        lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b46l"), "pw-123456789");
        jdbc.update("UPDATE lecturers SET display_name = 'Dr Mensah' WHERE id = ?", lecturerId);
        lecturer = TestAuth.bearer(jwt, lecturerId, "LECTURER");
        otherLecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b46o"), "pw-123456789");
        otherLecturer = TestAuth.bearer(jwt, otherLecturerId, "LECTURER");
        prefix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        ticked = course("TA" + prefix + "1", lecturerId);
        unticked = course("TA" + prefix + "2", lecturerId);
        othersCourse = course("TA" + prefix + "3", otherLecturerId);
    }

    private long course(String code, long owner) {
        jdbc.update("INSERT INTO courses (code, title, term, created_by) VALUES (?, 'Business Strategy', '2026/27', ?)",
                code, owner);
        TestAuth.teach(jdbc, code);
        return jdbc.queryForObject("SELECT id FROM courses WHERE code = ?", Long.class, code);
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private ResultActions invite(String token, String email, List<String> courses) throws Exception {
        return mvc.perform(post("/assistants/invites").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("email", email, "courseIds", courses))));
    }

    private ResultActions signup(String inviteToken, String email) throws Exception {
        return mvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("inviteToken", inviteToken, "name", "Ama Owusu",
                        "email", email, "password", PASSWORD))));
    }

    /** Invites and signs up a TA on {@code ticked}; returns its id. */
    private long assistant(String email) throws Exception {
        String token = json(invite(lecturer, email, List.of(String.valueOf(ticked))).andExpect(status().isCreated()))
                .get("token").asString();
        return json(signup(token, email).andExpect(status().isCreated())).get("user").get("id").asLong();
    }

    private String taBearer(long taId) {
        return TestAuth.bearer(jwt, taId, "TA");
    }

    @Test
    void aLecturerInvitesAnAssistantWhoSignsUpOnTheTickedCourses() throws Exception {
        String email = TestAuth.uniqueEmail("b46ta");
        JsonNode created = json(invite(lecturer, email.toUpperCase(), List.of(String.valueOf(ticked)))
                .andExpect(status().isCreated()));
        assertThat(created.get("email").asString()).isEqualTo(email);
        assertThat(created.get("courses").get(0).get("id").asString()).isEqualTo(String.valueOf(ticked));
        String token = created.get("token").asString();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM invites WHERE token_hash = ? AND kind = 'TA' "
                + "AND created_by = ?", Integer.class, Tokens.sha256(token), lecturerId)).isOne();

        mvc.perform(post("/auth/invite-preview").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("inviteToken", token))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("TA"))
                .andExpect(jsonPath("$.lecturerName").value("Dr Mensah"));

        MvcResult done = signup(token, email).andExpect(status().isCreated())
                .andExpect(jsonPath("$.user.role").value("TA"))
                .andExpect(jsonPath("$.user.lecturerName").value("Dr Mensah")).andReturn();
        long taId = mapper.readTree(done.getResponse().getContentAsString()).get("user").get("id").asLong();
        assertThat(jdbc.queryForObject("SELECT lecturer_id FROM lecturers WHERE id = ? AND role = 'TA'", Long.class,
                taId)).isEqualTo(lecturerId);
        assertThat(jdbc.queryForList("SELECT course_id FROM course_assistants WHERE ta_id = ?", Long.class, taId))
                .containsExactly(ticked);
        // audited as the TA, with their lecturer
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'assistant.signup' "
                + "AND actor_type = 'TA' AND actor_id = ? AND JSON_VALUE(details, '$.lecturerId') = ?", Integer.class,
                String.valueOf(taId), String.valueOf(lecturerId))).isOne();

        // the lecturer's list shows them with the course; the invite is no longer pending
        JsonNode list = json(mvc.perform(get("/assistants").header("Authorization", lecturer))
                .andExpect(status().isOk()));
        assertThat(list.get("assistants")).hasSize(1);
        assertThat(list.get("assistants").get(0).get("courses").get(0).get("code").asString())
                .isEqualTo("TA" + prefix + "1");
        assertThat(list.get("invites")).isEmpty();
        // a used invite can't be previewed any more
        mvc.perform(post("/auth/invite-preview").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("inviteToken", token))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("invite_invalid"));
    }

    @Test
    void invitesAreOnlyForTheCallersOwnCoursesAndNewEmails() throws Exception {
        invite(lecturer, TestAuth.uniqueEmail("b46x"), List.of(String.valueOf(othersCourse)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("course_not_found"));
        invite(lecturer, TestAuth.uniqueEmail("b46x"), List.of("nope"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("course_not_found"));
        invite(lecturer, TestAuth.uniqueEmail("b46x"), List.of()).andExpect(status().isBadRequest());
        String taken = jdbc.queryForObject("SELECT email FROM lecturers WHERE id = ?", String.class, otherLecturerId);
        invite(lecturer, taken, List.of(String.valueOf(ticked)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("email_taken"));
        // one lecturer per TA: another lecturer can't invite an existing TA
        String email = TestAuth.uniqueEmail("b46one");
        assistant(email);
        invite(otherLecturer, email, List.of(String.valueOf(othersCourse)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("email_taken"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM invites WHERE kind = 'TA' AND created_by = ?",
                Integer.class, lecturerId)).isOne();
    }

    @Test
    void onlyLecturersManageAssistants() throws Exception {
        long taId = assistant(TestAuth.uniqueEmail("b46r"));
        for (String token : List.of(admin, taBearer(taId), TestAuth.studentBearer(jwt))) {
            mvc.perform(get("/assistants").header("Authorization", token)).andExpect(status().isForbidden());
            invite(token, TestAuth.uniqueEmail("b46y"), List.of(String.valueOf(ticked)))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(get("/assistants")).andExpect(status().isUnauthorized());
        mvc.perform(get("/admin/assistants").header("Authorization", lecturer)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/assistants").header("Authorization", taBearer(taId))).andExpect(status().isForbidden());
        // another lecturer can't see, retick or remove this lecturer's TA
        assertThat(json(mvc.perform(get("/assistants").header("Authorization", otherLecturer))).get("assistants"))
                .isEmpty();
        mvc.perform(put("/assistants/" + taId + "/courses").header("Authorization", otherLecturer)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"courseIds\":[]}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("assistant_not_found"));
        mvc.perform(delete("/assistants/" + taId).header("Authorization", otherLecturer))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("assistant_not_found"));
    }

    @Test
    void aTaWorksOnTickedCoursesOnlyAndIsAuditedAsTheTa() throws Exception {
        long taId = assistant(TestAuth.uniqueEmail("b46w"));
        String ta = taBearer(taId);
        JsonNode courses = json(mvc.perform(get("/courses").header("Authorization", ta)).andExpect(status().isOk()));
        assertThat(courses).hasSize(1);
        assertThat(courses.get(0).get("id").asString()).isEqualTo(String.valueOf(ticked));
        mvc.perform(get("/courses/" + ticked).header("Authorization", ta)).andExpect(status().isOk());
        mvc.perform(get("/courses/" + unticked).header("Authorization", ta))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("course_not_found"));
        mvc.perform(get("/courses/" + othersCourse).header("Authorization", ta)).andExpect(status().isNotFound());
        mvc.perform(get("/courses/" + ticked + "/students").header("Authorization", ta)).andExpect(status().isOk());
        mvc.perform(get("/courses/" + unticked + "/students").header("Authorization", ta))
                .andExpect(status().isNotFound());
        mvc.perform(post("/courses/" + ticked + "/students").header("Authorization", ta)
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of(
                                "name", "Kofi Asare", "refId", "R" + prefix, "indexNumber", "7" + Math.abs(prefix.hashCode() % 1000000)))))
                .andExpect(status().isCreated());
        mvc.perform(get("/quizzes").param("courseId", String.valueOf(ticked)).header("Authorization", ta))
                .andExpect(status().isOk());
        // B65: exports wait for the lecturer's switch
        mvc.perform(get("/reports/attendance").param("courseId", String.valueOf(ticked)).param("from", "2026-01-01")
                        .param("to", "2026-12-31").param("format", "csv").header("Authorization", ta))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("export_not_allowed"));
        mvc.perform(put("/assistants/" + taId + "/export").header("Authorization", lecturer)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"mayExport\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mayExport").value(true));
        mvc.perform(get("/reports/attendance").param("courseId", String.valueOf(ticked)).param("from", "2026-01-01")
                        .param("to", "2026-12-31").param("format", "csv").header("Authorization", ta))
                .andExpect(status().isOk());
        mvc.perform(get("/reports/attendance").param("courseId", String.valueOf(unticked)).param("from", "2026-01-01")
                        .param("to", "2026-12-31").param("format", "csv").header("Authorization", ta))
                .andExpect(status().isNotFound());

        // opens a lecture on the ticked course (rooms are readable), audited as TA under the lecturer
        long venueId = json(mvc.perform(post("/venues").header("Authorization", admin)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("name",
                        "Hall " + prefix, "area", Map.of("type", "Polygon", "coordinates", List.of(HALL))))))
                .andExpect(status().isCreated())).get("id").asLong();
        mvc.perform(get("/venues").header("Authorization", ta)).andExpect(status().isOk());
        String session = json(mvc.perform(post("/lecture-sessions").header("Authorization", ta)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of(
                        "courseId", String.valueOf(ticked), "venueId", String.valueOf(venueId)))))
                .andExpect(status().isCreated())).get("id").asString();
        // the live view's stream ticket, and a quick-mark look-up
        mvc.perform(post("/stream-tickets").header("Authorization", ta).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("stream", "lecture", "id", session))))
                .andExpect(status().isCreated());
        mvc.perform(get("/lecture-sessions/" + session + "/register-lookup").param("indexNumber", "NOPE1")
                        .header("Authorization", ta))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("not_enrolled"));
        mvc.perform(post("/lecture-sessions").header("Authorization", ta)
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of(
                                "courseId", String.valueOf(unticked), "venueId", String.valueOf(venueId)))))
                .andExpect(status().is4xxClientError());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'lecture_session.open' "
                + "AND actor_type = 'TA' AND actor_id = ? AND JSON_VALUE(details, '$.lecturerId') = ?", Integer.class,
                String.valueOf(taId), String.valueOf(lecturerId))).isOne();
    }

    @Test
    void onlyTheTasOwnLecturerSetsTheExportSwitchAndItIsAudited() throws Exception {
        long taId = assistant(TestAuth.uniqueEmail("b65e"));
        mvc.perform(put("/assistants/" + taId + "/export").header("Authorization", otherLecturer)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"mayExport\":true}"))
                .andExpect(status().isNotFound());
        mvc.perform(put("/assistants/" + taId + "/export").header("Authorization", taBearer(taId))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"mayExport\":true}"))
                .andExpect(status().isForbidden());
        mvc.perform(put("/assistants/" + taId + "/export").header("Authorization", lecturer)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"mayExport\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mayExport").value(false));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'assistant.export' AND target = ?",
                Integer.class, "lecturer:" + taId)).isEqualTo(1);
    }

    @Test
    void aTasQuestionsWaitAsDraftsAndOnlyTheLecturerApprovesThem() throws Exception {
        long taId = assistant(TestAuth.uniqueEmail("b65a"));
        String ta = taBearer(taId);
        Map<String, Object> q = new java.util.HashMap<>(Map.of("lap", 1, "text", "A pricing case", "options",
                List.of("A", "B", "C", "D"), "correct", "A", "seconds", 30));
        JsonNode quiz = json(mvc.perform(post("/quizzes").header("Authorization", ta)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of(
                        "courseId", String.valueOf(ticked), "title", "TA quiz " + prefix, "status", "draft",
                        "randomise", false, "defaultSeconds", 30, "laps", List.of(Map.of("lap", 1)),
                        "questions", List.of(q))))).andExpect(status().isCreated()));
        // the TA's new question is a draft, not served until approved
        assertThat(quiz.get("questions").get(0).get("status").asString()).isEqualTo("draft");
        String id = quiz.get("questions").get(0).get("id").asString();
        // an AI-written draft re-entered as a new question is a draft too (the B65 security review's path)
        jdbc.update("UPDATE questions SET ai_generated = TRUE WHERE id = ?", Long.parseLong(id));
        Map<String, Object> reentered = new java.util.HashMap<>(q);
        JsonNode updated = json(mvc.perform(put("/quizzes/" + quiz.get("id").asString()).header("Authorization", ta)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of(
                        "courseId", String.valueOf(ticked), "title", "TA quiz " + prefix, "status", "draft",
                        "randomise", false, "defaultSeconds", 30, "laps", List.of(Map.of("lap", 1)),
                        "questions", List.of(reentered), "version", quiz.get("version").asInt()))))
                .andExpect(status().isOk()));
        assertThat(updated.get("questions").get(0).get("status").asString()).isEqualTo("draft");
        String newId = updated.get("questions").get(0).get("id").asString();
        String path = "/quizzes/" + quiz.get("id").asString() + "/questions/approve";
        mvc.perform(post(path).header("Authorization", ta).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("questionIds", List.of(newId)))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ai_needs_lecturer"));
        mvc.perform(post(path).header("Authorization", lecturer).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("questionIds", List.of(newId)))))
                .andExpect(status().isOk());
    }

    @Test
    void aTaCantDoLecturerOnlyOrAdminThings() throws Exception {
        long taId = assistant(TestAuth.uniqueEmail("b46n"));
        String ta = taBearer(taId);
        String course = mapper.writeValueAsString(Map.of("code", "N" + prefix, "title", "New", "term", "2026/27"));
        mvc.perform(post("/courses").header("Authorization", ta).contentType(MediaType.APPLICATION_JSON)
                .content(course)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("forbidden"));
        mvc.perform(put("/courses/" + ticked).header("Authorization", ta).contentType(MediaType.APPLICATION_JSON)
                .content(course)).andExpect(status().isForbidden());
        mvc.perform(delete("/courses/" + ticked).header("Authorization", ta)).andExpect(status().isForbidden());
        mvc.perform(put("/courses/" + ticked + "/lecturers").header("Authorization", ta)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lecturerIds\":[\"" + taId + "\"]}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/classes").header("Authorization", ta)).andExpect(status().isForbidden());
        mvc.perform(post("/venues").header("Authorization", ta).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("name", "TA hall " + prefix, "area",
                        Map.of("type", "Polygon", "coordinates", List.of(HALL)))))).andExpect(status().isForbidden());
        mvc.perform(get("/admin/students").header("Authorization", ta)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/invites").header("Authorization", ta)).andExpect(status().isForbidden());
        mvc.perform(delete("/push/subscriptions").header("Authorization", ta).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"endpoint\":\"https://fcm.googleapis.com/fcm/send/ta-" + taId + "\"}"))
                .andExpect(status().isForbidden());
        // the course is untouched
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM courses WHERE id = ?", Integer.class, ticked)).isOne();
    }

    @Test
    void aTaLosesACourseWhenUntickedOrWhenTheirLecturerStopsTeachingIt() throws Exception {
        long taId = assistant(TestAuth.uniqueEmail("b46u"));
        String ta = taBearer(taId);
        mvc.perform(put("/assistants/" + taId + "/courses").header("Authorization", lecturer)
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of(
                                "courseIds", List.of(String.valueOf(unticked))))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.courses[0].id").value(String.valueOf(unticked)));
        mvc.perform(get("/courses/" + ticked).header("Authorization", ta)).andExpect(status().isNotFound());
        mvc.perform(get("/courses/" + unticked).header("Authorization", ta)).andExpect(status().isOk());
        // a course the lecturer doesn't teach can't be ticked
        mvc.perform(put("/assistants/" + taId + "/courses").header("Authorization", lecturer)
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of(
                                "courseIds", List.of(String.valueOf(othersCourse))))))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("course_not_found"));

        jdbc.update("DELETE FROM course_lecturers WHERE course_id = ? AND lecturer_id = ?", unticked, lecturerId);
        mvc.perform(get("/courses/" + unticked).header("Authorization", ta)).andExpect(status().isNotFound());
        assertThat(json(mvc.perform(get("/courses").header("Authorization", ta)))).isEmpty();
        assertThat(json(mvc.perform(get("/assistants").header("Authorization", lecturer))).get("assistants").get(0)
                .get("courses")).isEmpty();

        // all unticked: still signed in, sees no courses
        mvc.perform(put("/assistants/" + taId + "/courses").header("Authorization", lecturer)
                .contentType(MediaType.APPLICATION_JSON).content("{\"courseIds\":[]}")).andExpect(status().isOk());
        mvc.perform(get("/auth/me").header("Authorization", ta)).andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("TA"));
    }

    @Test
    void removingATaSignsThemOutEverywhereAndBlocksSignIn() throws Exception {
        String email = TestAuth.uniqueEmail("b46d");
        long taId = assistant(email);
        String cookie = AuthApiTest.refreshCookie(mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.user.role").value("TA")).andReturn());

        mvc.perform(delete("/assistants/" + taId).header("Authorization", lecturer)).andExpect(status().isNoContent());

        mvc.perform(post("/auth/refresh").cookie(new Cookie("cq_refresh", cookie)))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("refresh_invalid"));
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("invalid_credentials"));
        // an access token issued before the removal reaches nothing
        mvc.perform(get("/courses/" + ticked).header("Authorization", taBearer(taId))).andExpect(status().isNotFound());
        mvc.perform(get("/auth/me").header("Authorization", taBearer(taId))).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM course_assistants WHERE ta_id = ?", Integer.class, taId))
                .isZero();
        assertThat(json(mvc.perform(get("/assistants").header("Authorization", lecturer))).get("assistants")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'assistant.remove' "
                + "AND actor_type = 'LECTURER' AND actor_id = ? AND target = ?", Integer.class,
                String.valueOf(lecturerId), "lecturer:" + taId)).isOne();
        mvc.perform(delete("/assistants/" + taId).header("Authorization", lecturer))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("assistant_not_found"));
    }

    @Test
    void theAdminListsAndRemovesAnyTa() throws Exception {
        long taId = assistant(TestAuth.uniqueEmail("b46a"));
        JsonNode all = json(mvc.perform(get("/admin/assistants").header("Authorization", admin))
                .andExpect(status().isOk()));
        JsonNode mine = null;
        for (JsonNode a : all) {
            if (a.get("id").asString().equals(String.valueOf(taId))) {
                mine = a;
            }
        }
        assertThat(mine).isNotNull();
        assertThat(mine.get("lecturer").get("name").asString()).isEqualTo("Dr Mensah");
        assertThat(mine.get("courses")).hasSize(1);
        assertThat(mine.has("passwordHash")).isFalse();

        mvc.perform(delete("/admin/assistants/" + taId).header("Authorization", admin))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT disabled_at IS NOT NULL FROM lecturers WHERE id = ?", Boolean.class,
                taId)).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'assistant.remove' "
                + "AND actor_type = 'ADMIN' AND target = ?", Integer.class, "lecturer:" + taId)).isOne();
        mvc.perform(delete("/admin/assistants/" + taId).header("Authorization", admin))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("assistant_not_found"));
        // a lecturer can't be removed through this route
        mvc.perform(delete("/admin/assistants/" + lecturerId).header("Authorization", admin))
                .andExpect(status().isNotFound());
    }

    @Test
    void assistantInvitesStayOutOfTheAdminsInvitesAndCanBeRevokedByTheirLecturer() throws Exception {
        String email = TestAuth.uniqueEmail("b46i");
        JsonNode created = json(invite(lecturer, email, List.of(String.valueOf(ticked))).andExpect(status().isCreated()));
        String id = created.get("id").asString();
        JsonNode page = json(mvc.perform(get("/admin/invites").param("limit", "100").header("Authorization", admin)));
        for (JsonNode i : page.get("items")) {
            assertThat(i.get("id").asString()).isNotEqualTo(id);
        }
        mvc.perform(delete("/admin/invites/" + id).header("Authorization", admin)).andExpect(status().isNotFound());
        mvc.perform(delete("/assistants/invites/" + id).header("Authorization", otherLecturer))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("invite_not_found"));

        JsonNode list = json(mvc.perform(get("/assistants").header("Authorization", lecturer)));
        assertThat(list.get("invites")).hasSize(1);
        assertThat(list.get("invites").get(0).has("token")).isFalse();

        mvc.perform(delete("/assistants/invites/" + id).header("Authorization", lecturer))
                .andExpect(status().isNoContent());
        signup(created.get("token").asString(), email)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("invite_invalid"));
        assertThat(json(mvc.perform(get("/assistants").header("Authorization", lecturer))).get("invites")).isEmpty();
    }

    @Test
    void aTaSpendsTheirLecturersAiAllowance() throws Exception {
        long taId = assistant(TestAuth.uniqueEmail("b46ai"));
        String month = YearMonth.now(ZoneOffset.UTC).toString();
        jdbc.update("INSERT INTO ai_usage (lecturer_id, month, used) VALUES (?, ?, 7) "
                + "ON DUPLICATE KEY UPDATE used = 7", lecturerId, month);
        mvc.perform(get("/ai/usage").header("Authorization", taBearer(taId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.used").value(7));
        mvc.perform(get("/ai/usage").header("Authorization", lecturer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.used").value(7));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_usage WHERE lecturer_id = ?", Integer.class, taId))
                .isZero();
    }

    @Test
    void anAdminsLecturerInvitePreviewsAsLecturerAndUnknownTokensAreRefused() throws Exception {
        String token = json(mvc.perform(post("/admin/invites").header("Authorization", admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + TestAuth.uniqueEmail("b46lec") + "\"}")).andExpect(status().isCreated()))
                .get("token").asString();
        mvc.perform(post("/auth/invite-preview").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("inviteToken", token))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("LECTURER"))
                .andExpect(jsonPath("$.lecturerName").doesNotExist());
        mvc.perform(post("/auth/invite-preview").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("inviteToken", "x".repeat(40)))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("invite_invalid"));
    }
}
