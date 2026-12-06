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

/** B14: several lecturers per course, set by the admin, and a default room. */
class CourseLecturersApiTest extends MariaDbTestBase {

    static final List<List<Double>> HALL = List.of(
            List.of(-1.5730, 6.6740), List.of(-1.5720, 6.6740), List.of(-1.5720, 6.6748),
            List.of(-1.5730, 6.6748), List.of(-1.5730, 6.6740));

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;

    String admin;
    long aliceId;
    String alice;
    long bobId;
    String bob;

    @BeforeEach
    void accounts() {
        admin = TestAuth.adminBearer(jwt, jdbc);
        aliceId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("alice"), "correct-horse-1");
        alice = TestAuth.bearer(jwt, aliceId, "LECTURER");
        bobId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("bob"), "correct-horse-1");
        bob = TestAuth.bearer(jwt, bobId, "LECTURER");
    }

    // ── creating and assigning ──

    @Test
    void aLecturersNewCourseHasThemAsItsLecturerAndAnAdminsHasNone() throws Exception {
        JsonNode mine = json(createCourse(alice, Map.of()).andExpect(status().isCreated()));
        assertThat(mine.get("lecturers").findValuesAsString("id")).containsExactly(String.valueOf(aliceId));

        JsonNode admins = json(createCourse(admin, Map.of()).andExpect(status().isCreated()));
        assertThat(admins.get("lecturers").size()).isZero();
        assertThat(admins.get("venueId").isNull()).isTrue();
        assertThat(admins.has("lecturerId")).isFalse();
    }

    @Test
    void theAdminSetsTheLecturersAndEachOneManagesTheCourse() throws Exception {
        String course = id(createCourse(admin, Map.of()));
        send(get("/courses/" + course), alice, null).andExpect(status().isNotFound());

        send(put("/courses/" + course + "/lecturers"), admin, Map.of("lecturerIds",
                List.of(String.valueOf(aliceId), String.valueOf(bobId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lecturers.length()").value(2));

        for (String lecturer : List.of(alice, bob)) {
            JsonNode list = json(send(get("/courses"), lecturer, null).andExpect(status().isOk()));
            assertThat(list.findValuesAsString("id")).contains(course);
            send(get("/courses/" + course + "/students"), lecturer, null).andExpect(status().isOk());
        }
        assertThat(audit("course.lecturers", course)).isEqualTo(1);
    }

    @Test
    void aSecondLecturerReachesQuizzesLecturesAndReportsAndLosesThemWhenRemoved() throws Exception {
        String course = id(createCourse(alice, Map.of()));
        String venue = createVenue();
        jdbc.update("INSERT INTO quizzes (title, owner, course_id, status, updated_at) "
                + "VALUES ('Shared quiz', '', ?, 'draft', CURRENT_TIMESTAMP(3))", Long.parseLong(course));
        long quiz = jdbc.queryForObject("SELECT id FROM quizzes WHERE course_id = ?", Long.class, Long.parseLong(course));

        send(get("/quizzes/" + quiz), bob, null).andExpect(status().isNotFound());
        setLecturers(course, aliceId, bobId);

        send(get("/quizzes/" + quiz), bob, null).andExpect(status().isOk());
        JsonNode quizzes = json(send(get("/quizzes"), bob, null).andExpect(status().isOk()));
        assertThat(quizzes.findValuesAsString("id")).contains(String.valueOf(quiz));
        String session = id(send(post("/lecture-sessions"), bob, Map.of("courseId", course, "venueId", venue))
                .andExpect(status().isCreated()));
        send(get("/lecture-sessions/" + session), alice, null).andExpect(status().isOk());
        send(get("/reports/attendance").param("courseId", course).param("from", "2026-11-01")
                .param("to", "2026-11-30").param("format", "csv"), bob, null).andExpect(status().isOk());
        send(post("/lecture-sessions/" + session + "/close"), alice, null).andExpect(status().isOk());

        setLecturers(course, aliceId);
        send(get("/courses/" + course), bob, null).andExpect(status().isNotFound());
        send(get("/quizzes/" + quiz), bob, null).andExpect(status().isNotFound());
        send(get("/lecture-sessions/" + session), bob, null).andExpect(status().isNotFound());
        send(get("/reports/attendance").param("courseId", course).param("from", "2026-11-01")
                .param("to", "2026-11-30").param("format", "csv"), bob, null).andExpect(status().isNotFound());
        JsonNode list = json(send(get("/courses"), bob, null).andExpect(status().isOk()));
        assertThat(list.findValuesAsString("id")).doesNotContain(course);
    }

    @Test
    void aQuizOfACourseTheCallerDoesntTeachIsNotFoundEvenWhenTheCoursesShareALecturer() throws Exception {
        String shared = id(createCourse(alice, Map.of()));
        setLecturers(shared, aliceId, bobId);
        String alicesOnly = id(createCourse(alice, Map.of()));
        jdbc.update("INSERT INTO quizzes (title, owner, course_id, status, updated_at) "
                + "VALUES ('Elsewhere', '', ?, 'draft', CURRENT_TIMESTAMP(3))", Long.parseLong(alicesOnly));
        long quiz = jdbc.queryForObject("SELECT id FROM quizzes WHERE course_id = ?", Long.class,
                Long.parseLong(alicesOnly));
        String venue = createVenue();
        Map<String, Object> open = Map.of("courseId", shared, "venueId", venue, "quizId", String.valueOf(quiz));

        send(post("/lecture-sessions"), bob, open).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("quiz_not_found"));
        send(post("/lecture-sessions"), alice, open).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("quiz_course_mismatch"));
    }

    @Test
    void onlyTheAdminSetsLecturers() throws Exception {
        String course = id(createCourse(alice, Map.of()));
        send(put("/courses/" + course + "/lecturers"), alice, Map.of("lecturerIds", List.of(String.valueOf(bobId))))
                .andExpect(status().isForbidden());
        send(get("/admin/lecturers"), alice, null).andExpect(status().isForbidden());
    }

    @Test
    void unknownIdsAndTheAdminAreNotLecturers() throws Exception {
        String course = id(createCourse(admin, Map.of()));
        for (String bad : List.of("999999999", "abc", String.valueOf(TestAuth.adminId(jdbc)))) {
            send(put("/courses/" + course + "/lecturers"), admin, Map.of("lecturerIds", List.of(bad)))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("lecturer_not_found"));
        }
        send(put("/courses/999999999/lecturers"), admin, Map.of("lecturerIds", List.of()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("course_not_found"));
        send(put("/courses/" + course + "/lecturers"), admin, Map.of())
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
    }

    @Test
    void theAdminListsLecturerAccountsWithoutTheAdminOrPasswords() throws Exception {
        JsonNode list = json(send(get("/admin/lecturers"), admin, null).andExpect(status().isOk()));
        assertThat(list.findValuesAsString("id")).contains(String.valueOf(aliceId), String.valueOf(bobId))
                .doesNotContain(String.valueOf(TestAuth.adminId(jdbc)));
        assertThat(list.get(0).has("email")).isTrue();
        assertThat(list.toString()).doesNotContain("password", "bcrypt");
    }

    // ── the default room ──

    @Test
    void aCourseHasAnOptionalDefaultRoomThatDeletingTheVenueClears() throws Exception {
        String venue = createVenue();
        JsonNode course = json(createCourse(alice, Map.of("venueId", venue)).andExpect(status().isCreated()));
        assertThat(course.get("venueId").asString()).isEqualTo(venue);
        assertThat(course.get("venueName").asString()).startsWith("Hall ");

        createCourse(alice, Map.of("venueId", "999999999")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("venue_not_found"));

        Map<String, Object> edit = courseBody(course.get("code").asString(), Map.of("venueId", ""));
        send(put("/courses/" + course.get("id").asString()), alice, edit).andExpect(status().isOk())
                .andExpect(jsonPath("$.venueId").isEmpty());

        send(put("/courses/" + course.get("id").asString()), alice,
                courseBody(course.get("code").asString(), Map.of("venueId", venue))).andExpect(status().isOk());
        send(delete("/venues/" + venue), admin, null).andExpect(status().isNoContent());
        send(get("/courses/" + course.get("id").asString()), alice, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.venueId").isEmpty());
    }

    // ── helpers ──

    private void setLecturers(String course, long... ids) throws Exception {
        send(put("/courses/" + course + "/lecturers"), admin, Map.of("lecturerIds",
                java.util.Arrays.stream(ids).mapToObj(String::valueOf).toList())).andExpect(status().isOk());
    }

    private Map<String, Object> courseBody(String code, Map<String, Object> extra) {
        Map<String, Object> body = new HashMap<>(Map.of("code", code, "title", "Business Strategy",
                "term", "2026/27 S1"));
        body.putAll(extra);
        return body;
    }

    private ResultActions createCourse(String bearer, Map<String, Object> extra) throws Exception {
        return send(post("/courses"), bearer, courseBody("C" + UUID.randomUUID().toString().substring(0, 8), extra));
    }

    private String createVenue() throws Exception {
        return id(send(post("/venues"), admin, Map.of("name", "Hall " + UUID.randomUUID().toString().substring(0, 6),
                "area", Map.of("type", "Polygon", "coordinates", List.of(HALL)))).andExpect(status().isCreated()));
    }

    private ResultActions send(MockHttpServletRequestBuilder req, String bearer, Object body) throws Exception {
        req.header("Authorization", bearer);
        if (body != null) {
            req.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        }
        return mvc.perform(req);
    }

    private String id(ResultActions result) throws Exception {
        return json(result).get("id").asString();
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private int audit(String action, String course) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = ? AND target = ?", Integer.class,
                action, "course:" + course);
    }
}
