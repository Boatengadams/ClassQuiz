package com.quiz.attendance;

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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B45 against MariaDB: GET /lecture-sessions/{id}/register-lookup?indexNumber= for quick manual attendance. */
class RegisterLookupTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;

    String admin;
    String lecturer;
    String otherLecturer;
    long lecturerId;
    long courseId;
    long venueId;
    String prefix;
    String sessionId;

    @BeforeEach
    void setUp() throws Exception {
        admin = TestAuth.adminBearer(jwt, jdbc);
        lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b45"), "pw-123456789");
        lecturer = TestAuth.bearer(jwt, lecturerId, "LECTURER");
        otherLecturer = TestAuth.bearer(jwt, TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b45o"),
                "pw-123456789"), "LECTURER");
        prefix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        courseId = course("BS" + prefix);
        TestAuth.teach(jdbc, "BS" + prefix);
        List<List<Double>> hall = AttendanceApiTest.HALL;
        JsonNode venue = json(mvc.perform(post("/venues").header("Authorization", admin)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("name", "Hall " + prefix,
                        "area", Map.of("type", "Polygon", "coordinates", List.of(hall)))))).andExpect(status().isCreated()));
        venueId = venue.get("id").asLong();
        sessionId = open(courseId).get("id").asString();
    }

    private long course(String code) {
        jdbc.update("INSERT INTO courses (code, title, term, created_by) VALUES (?, 'Business Strategy', '2026/27', ?)",
                code, lecturerId);
        return jdbc.queryForObject("SELECT id FROM courses WHERE code = ?", Long.class, code);
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private JsonNode open(long forCourse) throws Exception {
        return json(mvc.perform(post("/lecture-sessions").header("Authorization", lecturer)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of(
                        "courseId", String.valueOf(forCourse), "venueId", String.valueOf(venueId)))))
                .andExpect(status().isCreated()));
    }

    private void row(long forCourse, String index, String name) {
        jdbc.update("INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, ?, ?, ?)",
                forCourse, name, "REF" + index, index);
    }

    private long account(String index) {
        jdbc.update("INSERT IGNORE INTO students (index_number) VALUES (?)", index);
        jdbc.update("UPDATE students SET google_sub = ?, linked_at = NOW(3) WHERE index_number = ?", "sub-" + index, index);
        return jdbc.queryForObject("SELECT id FROM students WHERE index_number = ?", Long.class, index);
    }

    private ResultActions lookup(String token, String session, String index) throws Exception {
        var req = get("/lecture-sessions/" + session + "/register-lookup");
        if (index != null) {
            req.param("indexNumber", index);
        }
        if (token != null) {
            req.header("Authorization", token);
        }
        return mvc.perform(req);
    }

    private void markManually(String index, String status) throws Exception {
        mvc.perform(post("/lecture-sessions/" + sessionId + "/check-ins/manual").header("Authorization", lecturer)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of(
                        "indexNumber", index, "status", status, "reason", "Quick mark at the door"))))
                .andExpect(status().isCreated());
    }

    @Test
    void anExactIndexFindsTheStudentWithNoRecordYet() throws Exception {
        String index = prefix + "01";
        row(courseId, index, "Esi Quaye");
        long id = account(index);
        lookup(lecturer, sessionId, index).andExpect(status().isOk())
                .andExpect(jsonPath("$.studentId").value(String.valueOf(id)))
                .andExpect(jsonPath("$.name").value("Esi Quaye"))
                .andExpect(jsonPath("$.indexNumber").value(index))
                .andExpect(jsonPath("$.status").isEmpty())
                .andExpect(jsonPath("$.checkedInAt").isEmpty());
    }

    @Test
    void aRegisterRowWithoutAnAccountComesBackWithANullStudentId() throws Exception {
        String index = prefix + "02";
        row(courseId, index, "Kojo Mensah");
        lookup(lecturer, sessionId, index).andExpect(status().isOk())
                .andExpect(jsonPath("$.studentId").isEmpty())
                .andExpect(jsonPath("$.name").value("Kojo Mensah"))
                .andExpect(jsonPath("$.status").isEmpty());
    }

    @Test
    void statusAndTimeComeFromThisSessionsRecordOnly() throws Exception {
        String index = prefix + "03";
        row(courseId, index, "Ama Boateng");
        account(index);
        markManually(index, "excused");
        JsonNode body = json(lookup(lecturer, sessionId, index).andExpect(status().isOk()));
        assertThat(body.get("status").asString()).isEqualTo("excused");
        assertThat(body.get("checkedInAt").isNull()).isFalse();
        // another lecture of the same course has no record for them
        mvc.perform(post("/lecture-sessions/" + sessionId + "/close").header("Authorization", lecturer))
                .andExpect(status().isOk());
        String second = open(courseId).get("id").asString();
        lookup(lecturer, second, index).andExpect(status().isOk()).andExpect(jsonPath("$.status").isEmpty())
                .andExpect(jsonPath("$.checkedInAt").isEmpty());
    }

    @Test
    void everySpellingOfTheIndexFindsTheSameRow() throws Exception {
        String index = prefix + "04";
        row(courseId, index, "Yaw Owusu");
        String fullWidth = prefix + "０４"; // full-width 0 and 4 (NFKC → 04)
        for (String spelling : List.of(index, "  " + index + "  ", fullWidth, index.toLowerCase())) {
            lookup(lecturer, sessionId, spelling).andExpect(status().isOk())
                    .andExpect(jsonPath("$.indexNumber").value(index));
        }
    }

    @Test
    void theRefNumberNeverFindsAStudentAndIsNeverReturned() throws Exception {
        String index = prefix + "05";
        row(courseId, index, "Efua Asante");
        lookup(lecturer, sessionId, "REF" + index).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("not_enrolled"));
        String body = lookup(lecturer, sessionId, index).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        assertThat(body).doesNotContain("REF" + index).doesNotContain("refId").doesNotContain("refNumber");
    }

    @Test
    void anIndexMustMatchExactlyAndOnThisCoursesRegister() throws Exception {
        String index = prefix + "06";
        row(courseId, index, "Nana Ofori");
        long otherCourse = course("EC" + prefix);
        String elsewhere = prefix + "07";
        row(otherCourse, elsewhere, "Abena Darko");
        lookup(lecturer, sessionId, elsewhere).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("not_enrolled"));
        lookup(lecturer, sessionId, prefix + "0").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("not_enrolled"));
        lookup(lecturer, sessionId, prefix + "%").andExpect(status().isBadRequest());
        lookup(lecturer, sessionId, "NOPE" + prefix).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("not_enrolled"));
    }

    @Test
    void onlyTheCoursesLecturerOrAnAdminMayLookUp() throws Exception {
        String index = prefix + "08";
        row(courseId, index, "Kwame Adu");
        long student = account(index);
        lookup(admin, sessionId, index).andExpect(status().isOk());
        lookup(lecturer, sessionId, index).andExpect(status().isOk());
        lookup(null, sessionId, index).andExpect(status().isUnauthorized());
        lookup("Bearer " + jwt.issue(String.valueOf(student), "STUDENT", "STUDENT", true).value(), sessionId, index)
                .andExpect(status().isForbidden());
        // same answer as the manual route gives a lecturer who does not teach this course
        lookup(otherLecturer, sessionId, index).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("lecture_session_not_found"));
    }

    @Test
    void anUnknownLectureSessionIsNotFound() throws Exception {
        lookup(lecturer, "999999999", prefix + "09").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("lecture_session_not_found"));
        lookup(lecturer, "abc", prefix + "09").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("lecture_session_not_found"));
    }

    @Test
    void aMissingBlankOrMalformedIndexIsAValidationError() throws Exception {
        lookup(lecturer, sessionId, null).andExpect(status().isBadRequest());
        lookup(lecturer, sessionId, "   ").andExpect(status().isBadRequest());
        lookup(lecturer, sessionId, "x".repeat(31)).andExpect(status().isBadRequest());
        lookup(lecturer, sessionId, "12 34;DROP").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"));
    }

    @Test
    void lookUpsAreRateLimitedPerCaller() throws Exception {
        String index = prefix + "10";
        row(courseId, index, "Akosua Frimpong");
        for (int i = 0; i < 120; i++) {
            lookup(lecturer, sessionId, index).andExpect(status().isOk());
        }
        lookup(lecturer, sessionId, index).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("rate_limited"));
        lookup(otherLecturer, sessionId, index).andExpect(status().isNotFound()); // own budget, not 429
        lookup(admin, sessionId, index).andExpect(status().isOk());
    }

    @Test
    void theLookUpChangesNothing() throws Exception {
        String index = prefix + "11";
        row(courseId, index, "Yaa Serwaa");
        account(index);
        int audits = jdbc.queryForObject("SELECT COUNT(*) FROM audit_log", Integer.class);
        lookup(lecturer, sessionId, index).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attendance WHERE lecture_session_id = ?", Integer.class,
                Long.parseLong(sessionId))).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log", Integer.class)).isEqualTo(audits);
    }

    /** The look-up normalises like linking does. LinkService's method is package-private, so compare by reflection. */
    @Test
    void theNormalisationMatchesLinking() throws Exception {
        Method link = Class.forName("com.quiz.identity.LinkService").getDeclaredMethod("canonicalIndex", String.class);
        link.setAccessible(true);
        for (String raw : List.of("AB/12-3", "  ab12  ", "ＡＢ１２", "x".repeat(30))) {
            assertThat(IndexNumbers.canonical(raw)).isEqualTo(link.invoke(null, raw));
        }
        for (String bad : List.of("", "   ", "a b", "a;b", "x".repeat(31), "é1")) {
            org.junit.jupiter.api.Assertions.assertThrows(com.quiz.common.ApiException.class,
                    () -> IndexNumbers.canonical(bad));
            org.junit.jupiter.api.Assertions.assertThrows(java.lang.reflect.InvocationTargetException.class,
                    () -> link.invoke(null, bad));
        }
    }
}
