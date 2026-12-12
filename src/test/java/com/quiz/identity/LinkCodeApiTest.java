package com.quiz.identity;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import com.quiz.common.Tokens;
import com.quiz.identity.LinkService.LinkRequired;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B47: an admin's one-time link code, and linking with index + code instead of index + ref. */
class LinkCodeApiTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;
    @Autowired LinkService links;
    @Autowired LinkCodePurge purge;
    @Autowired com.quiz.course.StudentLinks studentLinks;

    String adminBearer;
    String index;
    long studentId;

    @BeforeEach
    void student() {
        adminBearer = TestAuth.adminBearer(jwt, jdbc);
        long lecturer = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b47"), "correct-horse-1");
        String code = "B47" + UUID.randomUUID().toString().substring(0, 6);
        jdbc.update("INSERT INTO courses (code, title, term, created_by) VALUES (?, 'Finance', '2026/27 S1', ?)",
                code, lecturer);
        long course = jdbc.queryForObject("SELECT id FROM courses WHERE code = ?", Long.class, code);
        index = "7" + (System.nanoTime() % 1_000_000_000L);
        jdbc.update("INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, 'Kofi Asare', 'REF-1', ?)",
                course, index);
        jdbc.update("INSERT IGNORE INTO students (index_number) VALUES (?)", index);
        studentId = jdbc.queryForObject("SELECT id FROM students WHERE index_number = ?", Long.class, index);
    }

    private ResultActions issue(String bearer, String password, Object id) throws Exception {
        var request = post("/admin/students/" + id + "/link-code").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("password", password)));
        if (bearer != null) {
            request.header("Authorization", bearer);
        }
        return mvc.perform(request);
    }

    private String issueCode() throws Exception {
        String body = issue(adminBearer, TEST_ADMIN_PASSWORD, studentId).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).get("code").asString();
    }

    private String pending(String sub) {
        return ((LinkRequired) links.afterGoogle(sub)).linkToken();
    }

    private ResultActions link(String sub, String ref, String code, boolean consent) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("indexNumber", index, "consent", consent,
                "consentVersion", "2026-12"));
        if (ref != null) {
            body.put("refNumber", ref);
        }
        if (code != null) {
            body.put("linkCode", code);
        }
        return mvc.perform(post("/students/link").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)).cookie(new Cookie(LinkCookies.NAME, pending(sub))));
    }

    private JsonNode detail() throws Exception {
        return mapper.readTree(mvc.perform(get("/admin/students/" + studentId).header("Authorization", adminBearer))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private static String sub() {
        return "google-" + UUID.randomUUID();
    }

    @Test
    void anAdminIssuesACodeShownOnceStoredAsAHashAndAudited() throws Exception {
        Instant before = Instant.now();
        String body = issue(adminBearer, TEST_ADMIN_PASSWORD, studentId).andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value(org.hamcrest.Matchers.matchesPattern(
                        "^[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{8}$")))
                .andReturn().getResponse().getContentAsString();
        JsonNode json = mapper.readTree(body);
        String code = json.get("code").asString();
        Instant expires = Instant.parse(json.get("expiresAt").asString());
        assertThat(Duration.between(before, expires)).isBetween(Duration.ofHours(23), Duration.ofHours(25));

        assertThat(jdbc.queryForList("SELECT code_hash FROM student_link_codes WHERE student_id = ?", String.class,
                studentId)).containsExactly(Tokens.sha256(code));
        Map<String, Object> audit = jdbc.queryForMap("SELECT actor_type, reason, details FROM audit_log "
                + "WHERE action = 'student.link_code_issued' AND target = ?", "student:" + studentId);
        assertThat(audit.get("actor_type")).isEqualTo("LECTURER");
        assertThat(audit.get("reason")).isEqualTo("confirmed with admin password");
        assertThat(String.valueOf(audit.get("details"))).doesNotContain(code).doesNotContain(TEST_ADMIN_PASSWORD);
        assertThat(Instant.parse(detail().at("/account/linkCodeExpiresAt").asString()))
                .isEqualTo(expires.truncatedTo(java.time.temporal.ChronoUnit.MILLIS));
        assertThat(detail().toString()).doesNotContain(code);
    }

    @Test
    void aNewCodeReplacesThePendingOne() throws Exception {
        String first = issueCode();
        String second = issueCode();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM student_link_codes WHERE student_id = ?", Integer.class,
                studentId)).isEqualTo(1);
        link(sub(), null, first, true).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("link_code_invalid"));
        link(sub(), null, second, true).andExpect(status().isOk());
    }

    @Test
    void aCodeLinksOnceEvenWhenTheRegisterRowsDisagreeOnRef() throws Exception {
        long lecturer = jdbc.queryForObject("SELECT c.created_by FROM courses c JOIN register_rows r ON r.course_id = c.id "
                + "WHERE r.index_number = ?", Long.class, index);
        String other = "B47" + UUID.randomUUID().toString().substring(0, 6);
        jdbc.update("INSERT INTO courses (code, title, term, created_by) VALUES (?, 'Audit', '2026/27 S1', ?)",
                other, lecturer);
        long course2 = jdbc.queryForObject("SELECT id FROM courses WHERE code = ?", Long.class, other);
        jdbc.update("INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, 'Kofi Asare', 'REF-2', ?)",
                course2, index);
        String code = issueCode();
        String typed = code.substring(0, 4).toLowerCase() + "-" + code.substring(4) + " ";
        String sub = sub();
        link(sub, null, typed, true).andExpect(status().isOk())
                .andExpect(jsonPath("$.user.indexNumber").value(index))
                .andExpect(jsonPath("$.user.name").value("Kofi Asare"))
                .andExpect(jsonPath("$.user.passkeyVerified").value(false));
        Map<String, Object> row = jdbc.queryForMap("SELECT google_sub, ref_hash FROM students WHERE id = ?", studentId);
        assertThat(row.get("google_sub")).isEqualTo(sub);
        assertThat(row.get("ref_hash")).isNull();   // the rows disagree: no single ref to keep
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'student.link' AND target = ? "
                + "AND JSON_VALUE(details, '$.method') = 'link_code'", Integer.class, "student:" + studentId)).isEqualTo(1);
        assertThat(detail().at("/account/linkCodeExpiresAt").isNull()).isTrue();

        // used up: another Google account can't reuse it
        link(sub(), null, code, true).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("link_code_invalid"));
    }

    @Test
    void aCodeLinkKeepsTheRegisterRefSoTheRefCheckStillApplies() throws Exception {
        link(sub(), null, issueCode(), true).andExpect(status().isOk());
        assertThat(studentLinks.refMatches(index, "ref-1")).isTrue();
        assertThat(studentLinks.refMatches(index, "REF-9")).isFalse();
    }

    @Test
    void unlinkAndARefLinkCancelThePendingCode() throws Exception {
        String code = issueCode();
        mvc.perform(post("/admin/students/" + studentId + "/unlink").header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("password", TEST_ADMIN_PASSWORD))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.linkCodeExpiresAt").isEmpty());
        link(sub(), null, code, true).andExpect(jsonPath("$.code").value("link_code_invalid"));

        String second = issueCode();
        link(sub(), "REF-1", null, true).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM student_link_codes WHERE student_id = ? AND used_at IS NULL",
                Integer.class, studentId)).isZero();
        assertThat(second).isNotBlank();
    }

    @Test
    void anExpiredCodeIsRefusedAndCountedAsAFailure() throws Exception {
        String code = issueCode();
        jdbc.update("UPDATE student_link_codes SET expires_at = DATE_SUB(NOW(3), INTERVAL 1 SECOND) WHERE student_id = ?",
                studentId);
        link(sub(), null, code, true).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("link_code_invalid"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'student.link_failed' "
                + "AND target = ?", Integer.class, "index:" + index)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT google_sub FROM students WHERE id = ?", String.class, studentId)).isNull();
    }

    @Test
    void wrongCodesLockTheGoogleAccountAndThenTheIndex() throws Exception {
        issueCode();
        String sub = sub();
        link(sub, null, "AAAAAAAA", true).andExpect(jsonPath("$.code").value("link_code_invalid"));
        link(sub, null, "AAAAAAAB", true).andExpect(jsonPath("$.code").value("link_code_invalid"));
        link(sub, null, "AAAAAAAC", true).andExpect(status().isLocked())
                .andExpect(jsonPath("$.code").value("link_locked"));
        // 10 failures on the index within the hour, from any accounts, block it for everyone (B26)
        for (int i = 0; i < 7; i++) {
            link(sub(), null, "BBBBBBB" + i, true).andExpect(status().isBadRequest());
        }
        link(sub(), null, "CCCCCCCC", true).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("rate_limited"));
    }

    @Test
    void consentIsStillRequiredAndARefusalDoesNotUseTheCode() throws Exception {
        String code = issueCode();
        link(sub(), null, code, false).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("consent_required"));
        link(sub(), null, code, true).andExpect(status().isOk());
    }

    @Test
    void exactlyOneOfRefAndCode() throws Exception {
        String code = issueCode();
        link(sub(), "REF-1", code, true).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"));
        link(sub(), null, null, true).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"));
        link(sub(), "  ", null, true).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"));
        // the ref path still works
        link(sub(), "REF-1", null, true).andExpect(status().isOk());
    }

    @Test
    void onlyAnAdminWithTheirPasswordIssuesCodes() throws Exception {
        long lecturer = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b47-l"), "correct-horse-1");
        issue(null, TEST_ADMIN_PASSWORD, studentId).andExpect(status().isUnauthorized());
        issue(TestAuth.studentBearer(jwt), TEST_ADMIN_PASSWORD, studentId).andExpect(status().isForbidden());
        issue(TestAuth.bearer(jwt, lecturer, "LECTURER"), "correct-horse-1", studentId)
                .andExpect(status().isForbidden());
        issue(adminBearer, "wrong-password", studentId).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("password_incorrect"));
        issue(adminBearer, TEST_ADMIN_PASSWORD, 999_999_999L).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("student_not_found"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM student_link_codes WHERE student_id = ?", Integer.class,
                studentId)).isZero();
    }

    @Test
    void thePurgeDeletesUsedAndExpiredCodesOnly() throws Exception {
        String used = issueCode();
        link(sub(), null, used, true).andExpect(status().isOk());
        jdbc.update("INSERT IGNORE INTO students (index_number) VALUES (?)", index + "9");
        long other = jdbc.queryForObject("SELECT id FROM students WHERE index_number = ?", Long.class, index + "9");
        jdbc.update("INSERT INTO student_link_codes (student_id, code_hash, expires_at) "
                + "VALUES (?, ?, DATE_SUB(NOW(3), INTERVAL 1 HOUR))", other, Tokens.sha256("expired-" + other));
        jdbc.update("INSERT INTO student_link_codes (student_id, code_hash, expires_at) "
                + "VALUES (?, ?, DATE_ADD(NOW(3), INTERVAL 1 HOUR))", other, Tokens.sha256("pending-" + other));
        purge.purge();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM student_link_codes WHERE student_id IN (?, ?)",
                Integer.class, studentId, other)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT code_hash FROM student_link_codes WHERE student_id = ?", String.class,
                other)).isEqualTo(Tokens.sha256("pending-" + other));
    }
}
