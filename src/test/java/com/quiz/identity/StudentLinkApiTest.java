package com.quiz.identity;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import com.quiz.course.StudentLinks;
import com.quiz.identity.LinkService.LinkRequired;
import com.quiz.identity.LinkService.SignedIn;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B5 linking: index + ref against every register row, lockout per (index + Google account), alerts, sessions. */
class StudentLinkApiTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;
    @Autowired LinkService links;
    @Autowired StudentLinks studentLinks;
    @Autowired StudentRepository studentRepository;

    long lecturer;
    String index;

    @BeforeEach
    void register() {
        lecturer = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b5"), "correct-horse-1");
        index = "8" + (System.nanoTime() % 1_000_000_000L);
        addRow(course(), "Esi Owusu", "REF-77", index);
    }

    private long course() {
        String code = "B5" + UUID.randomUUID().toString().substring(0, 6);
        jdbc.update("INSERT INTO courses (code, title, term, created_by) VALUES (?, 'Finance', '2026/27 S1', ?)",
                code, lecturer);
        TestAuth.teach(jdbc, code);
        return jdbc.queryForObject("SELECT id FROM courses WHERE code = ?", Long.class, code);
    }

    private void addRow(long course, String name, String ref, String idx) {
        jdbc.update("INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, ?, ?, ?)",
                course, name, ref, idx);
    }

    private static String sub() {
        return "google-" + UUID.randomUUID();
    }

    private String pending(String sub) {
        return ((LinkRequired) links.afterGoogle(sub)).linkToken();
    }

    private ResultActions link(String token, String idx, String ref, boolean consent) throws Exception {
        var request = post("/students/link").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(
                Map.of("indexNumber", idx, "refNumber", ref, "consent", consent, "consentVersion", "2026-12")));
        if (token != null) {
            request.cookie(new Cookie(LinkCookies.NAME, token));
        }
        return mvc.perform(request);
    }

    @Test
    void theRightRefLinksSignsInAndStoresOnlyAHash() throws Exception {
        String sub = sub();
        MockHttpServletResponse res = link(pending(sub), index, " ref-77 ", true)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.role").value("STUDENT"))
                .andExpect(jsonPath("$.user.indexNumber").value(index))
                .andExpect(jsonPath("$.user.name").value("Esi Owusu"))
                .andExpect(jsonPath("$.user.passkeyVerified").value(false))
                .andExpect(jsonPath("$.user.passkeyCount").value(0))
                .andReturn().getResponse();
        assertThat(res.getHeaders("Set-Cookie")).anySatisfy(c -> assertThat(c).startsWith("cq_refresh=").contains("HttpOnly"));
        assertThat(res.getHeaders("Set-Cookie")).anySatisfy(c -> assertThat(c).startsWith("cq_link=;").contains("Max-Age=0"));

        Map<String, Object> row = jdbc.queryForMap("SELECT google_sub, ref_hash, consent_at, consent_version FROM students WHERE index_number = ?", index);
        assertThat(row.get("google_sub")).isEqualTo(sub);
        assertThat((String) row.get("ref_hash")).hasSize(64).doesNotContainIgnoringCase("ref-77");
        assertThat(row.get("consent_at")).isNotNull();
        assertThat(row.get("consent_version")).isEqualTo("2026-12");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'student.link' AND details LIKE ?",
                Integer.class, "%" + index + "%")).isEqualTo(1);

        // later sign-ins are automatic
        assertThat(links.afterGoogle(sub)).isInstanceOf(SignedIn.class);
        // the link lives on the student record
        assertThat(studentLinks.linked(java.util.List.of(index))).containsExactly(index.toLowerCase());
        assertThat(studentLinks.refMatches(index, "REF-77")).isTrue();
        assertThat(studentLinks.refMatches(index, "REF-78")).isFalse();
    }

    @Test
    void theRefMustMatchEveryRowHoldingTheIndex() throws Exception {
        addRow(course(), "Esi Owusu", "REF-OTHER", index);
        link(pending(sub()), index, "REF-77", true)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("link_failed"));
        link(pending(sub()), "UNKNOWN-1", "REF-77", true)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("link_failed"));
    }

    @Test
    void threeFailuresLockOnlyThatGoogleAccount() throws Exception {
        String stranger = sub();
        String token = pending(stranger);
        link(token, index, "WRONG", true).andExpect(jsonPath("$.code").value("link_failed"));
        link(token, index, "WRONG", true).andExpect(jsonPath("$.code").value("link_failed"));
        link(token, index, "WRONG", true).andExpect(status().isLocked()).andExpect(jsonPath("$.code").value("link_locked"));
        link(token, index, "REF-77", true).andExpect(status().isLocked());
        // the real student is not affected
        link(pending(sub()), index, "REF-77", true).andExpect(status().isOk());
    }

    @Test
    void tenFailuresOnOneIndexRaiseOneAlert() throws Exception {
        for (int i = 0; i < 10; i++) {
            link(pending(sub()), index, "WRONG-" + i, true).andExpect(status().isBadRequest());
        }
        // B26: the 11th attempt within the hour is refused before it counts, so there is still one alert
        link(pending(sub()), index, "WRONG-10", true).andExpect(status().isTooManyRequests());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'student.link_alert' AND target = ?",
                Integer.class, "index:" + index)).isEqualTo(1);
    }

    // ── B26: failed-link limit per index number, across Google accounts ──

    @Test
    void tenFailuresFromManyAccountsStopFurtherGuessesOnThatIndex() throws Exception {
        for (int i = 0; i < 10; i++) {
            link(pending(sub()), index, "GUESS-" + i, true).andExpect(status().isBadRequest());
        }
        // even the right ref is refused now, from a fresh account, before the ref is checked
        MockHttpServletResponse res = link(pending(sub()), index, "REF-77", true)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("rate_limited"))
                .andReturn().getResponse();
        long retryAfter = Long.parseLong(res.getHeader("Retry-After"));
        assertThat(retryAfter).isBetween(3500L, 3601L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM students WHERE index_number = ? AND google_sub IS NOT NULL",
                Integer.class, index)).isZero();
        // refused attempts are not counted as failures
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM link_attempts WHERE index_number = ?", Integer.class,
                index)).isEqualTo(10);
    }

    @Test
    void theIndexOpensAgainOnceTheOldestFailureIsAnHourOld() throws Exception {
        for (int i = 0; i < 10; i++) {
            link(pending(sub()), index, "GUESS-" + i, true).andExpect(status().isBadRequest());
        }
        link(pending(sub()), index, "REF-77", true).andExpect(status().isTooManyRequests());

        // move the oldest failure just past the hour: 9 failures remain inside the window
        jdbc.update("""
                UPDATE link_attempts SET created_at = created_at - INTERVAL 61 MINUTE
                WHERE index_number = ? ORDER BY created_at LIMIT 1""", index);
        link(pending(sub()), index, "REF-77", true).andExpect(status().isOk());
    }

    @Test
    void anAdminUnlinkEndsTheBlockSoTheStudentCanLinkAtOnce() throws Exception {
        for (int i = 0; i < 10; i++) {
            link(pending(sub()), index, "GUESS-" + i, true).andExpect(status().isBadRequest());
        }
        link(pending(sub()), index, "REF-77", true).andExpect(status().isTooManyRequests());

        long studentId = studentRepository.ensure(index).id();
        mvc.perform(post("/admin/students/" + studentId + "/unlink")
                        .header("Authorization", TestAuth.adminBearer(jwt, jdbc))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("password", MariaDbTestBase.TEST_ADMIN_PASSWORD))))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM link_attempts WHERE index_number = ?", Integer.class,
                index)).isZero();
        // the history stays in the audit log
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'student.link_failed' AND target = ?",
                Integer.class, "index:" + index)).isEqualTo(10);

        link(pending(sub()), index, "REF-77", true).andExpect(status().isOk());
    }

    @Test
    void simultaneousGuessesCantGetPastTheLimit() throws Exception {
        int attempts = 20;
        java.util.List<String> tokens = new java.util.ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            tokens.add(pending(sub()));
        }
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.List<java.util.concurrent.Future<Integer>> results = new java.util.ArrayList<>();
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(attempts)) {
            for (int i = 0; i < attempts; i++) {
                String token = tokens.get(i);
                String guess = "GUESS-" + i;
                results.add(pool.submit(() -> {
                    start.await();
                    return link(token, index, guess, true).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            int refused = 0;
            int failed = 0;
            for (var r : results) {
                int code = r.get();
                if (code == 429) refused++;
                if (code == 400) failed++;
            }
            assertThat(failed).isEqualTo(10);
            assertThat(refused).isEqualTo(10);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM link_attempts WHERE index_number = ?", Integer.class,
                index)).isEqualTo(10);
    }

    @Test
    void fullWidthDigitsNameTheSameIndexAndCountAgainstItsLimit() throws Exception {
        StringBuilder wide = new StringBuilder();
        index.chars().forEach(c -> wide.append(Character.isDigit(c) ? (char) (c - '0' + '０') : (char) c));
        for (int i = 0; i < 5; i++) {
            link(pending(sub()), index, "GUESS-" + i, true).andExpect(status().isBadRequest());
            link(pending(sub()), wide.toString(), "GUESS-W" + i, true).andExpect(status().isBadRequest());
        }
        // stored under the register's own spelling, so all 10 count against one index
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM link_attempts WHERE index_number = BINARY ?",
                Integer.class, index)).isEqualTo(10);
        link(pending(sub()), " " + wide + " ", "REF-77", true).andExpect(status().isTooManyRequests());
    }

    @Test
    void anIndexOutsideTheRegisterFormatIsRefusedAndNotCounted() throws Exception {
        for (String bad : new String[] {index + "́", "8 " + index, index + "​", "é" + index}) {
            link(pending(sub()), bad, "REF-77", true)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("validation_failed"))
                    .andExpect(jsonPath("$.details.fields.indexNumber").exists());
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM link_attempts WHERE index_number = ?", Integer.class,
                index)).isZero();
        link(pending(sub()), index, "REF-77", true).andExpect(status().isOk());
    }

    @Test
    void theLimitOnOneIndexLeavesOtherIndexesAlone() throws Exception {
        String other = "9" + (System.nanoTime() % 1_000_000_000L);
        addRow(course(), "Kofi Mensah", "REF-88", other);
        for (int i = 0; i < 10; i++) {
            link(pending(sub()), index, "GUESS-" + i, true).andExpect(status().isBadRequest());
        }
        link(pending(sub()), index, "REF-77", true).andExpect(status().isTooManyRequests());
        link(pending(sub()), other, "REF-88", true).andExpect(status().isOk());
    }

    @Test
    void aLinkedStudentCannotBeLinkedAgain() throws Exception {
        link(pending(sub()), index, "REF-77", true).andExpect(status().isOk());
        link(pending(sub()), index, "REF-77", true)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("already_linked"));
    }

    @Test
    void consentAndAPendingSignInAreRequired() throws Exception {
        link(pending(sub()), index, "REF-77", false)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("consent_required"));
        link(null, index, "REF-77", true)
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("link_session_missing"));
        link("made-up-token", index, "REF-77", true)
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("link_session_missing"));
    }

    @Test
    void aStudentSessionRefreshesAndKnowsWhoItIs() throws Exception {
        MockHttpServletResponse linked = link(pending(sub()), index, "REF-77", true).andReturn().getResponse();
        String refresh = linked.getCookie("cq_refresh").getValue();
        String access = mapper.readTree(linked.getContentAsString()).get("token").asString();
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + access))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("STUDENT"))
                .andExpect(jsonPath("$.indexNumber").value(index)).andExpect(jsonPath("$.email").doesNotExist());
        mvc.perform(post("/auth/refresh").cookie(new Cookie("cq_refresh", refresh)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.user.role").value("STUDENT"));
        // students can't reach lecturer routes
        mvc.perform(get("/courses").header("Authorization", "Bearer " + access)).andExpect(status().isForbidden());
    }

    @Test
    void theRegisterSeesTheLinkFromTheStudentRecord() throws Exception {
        link(pending(sub()), index, "REF-77", true).andExpect(status().isOk());
        long course = jdbc.queryForObject("SELECT course_id FROM register_rows WHERE index_number = ? LIMIT 1", Long.class, index);
        String lecturerBearer = TestAuth.bearer(jwt, lecturer, "LECTURER");
        mvc.perform(get("/courses/" + course + "/students").header("Authorization", lecturerBearer))
                .andExpect(jsonPath("$.items[0].linked").value(true));
        long other = course();
        mvc.perform(post("/courses/" + other + "/students").header("Authorization", lecturerBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("name", "Esi Owusu", "refId", "REF-99", "indexNumber", index))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ref_mismatch_linked"));
        mvc.perform(post("/courses/" + other + "/students").header("Authorization", lecturerBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("name", "Esi Owusu", "refId", "ref-77", "indexNumber", index))))
                .andExpect(status().isCreated());
    }
}
