package com.quiz.common;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.AuditService.Actor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The insert-only audit log, the one error shape, and per-user rate limits. */
class AuditAndErrorsTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired AuditService audit;
    @Autowired JwtService jwt;

    @Test
    void auditRowsAreWrittenAndCanNeverBeChangedOrDeleted() {
        audit.record(new Actor("ADMIN", "7"), "test.action", "thing:1", "a reason", Map.of("k", "v"));
        Long id = jdbc.queryForObject("SELECT MAX(id) FROM audit_log WHERE action = 'test.action'", Long.class);
        assertThat(jdbc.queryForObject("SELECT CONCAT(actor_type, ':', actor_id, ':', target, ':', reason) "
                + "FROM audit_log WHERE id = ?", String.class, id)).isEqualTo("ADMIN:7:thing:1:a reason");
        assertThat(jdbc.queryForObject("SELECT JSON_VALUE(details, '$.k') FROM audit_log WHERE id = ?", String.class, id))
                .isEqualTo("v");
        assertThat(jdbc.queryForObject("SELECT created_at IS NOT NULL FROM audit_log WHERE id = ?", Boolean.class, id))
                .isTrue();

        assertThatThrownBy(() -> jdbc.update("UPDATE audit_log SET reason = 'edited' WHERE id = ?", id))
                .hasStackTraceContaining("insert-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM audit_log WHERE id = ?", id))
                .hasStackTraceContaining("insert-only");
        assertThat(jdbc.queryForObject("SELECT reason FROM audit_log WHERE id = ?", String.class, id))
                .isEqualTo("a reason");
    }

    @Test
    void theFirstAdminWasCreatedFromTheEnvironmentAndAudited() {
        assertThat(jdbc.queryForObject("SELECT role FROM lecturers WHERE email = ?", String.class, TEST_ADMIN_EMAIL))
                .isEqualTo("ADMIN");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'admin.bootstrap'", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void malformedJsonGivesValidationFailed() throws Exception {
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void containerErrorsUseTheSameShape() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/error")
                        .requestAttr(jakarta.servlet.RequestDispatcher.ERROR_STATUS_CODE, 404))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("not_found"))
                .andExpect(jsonPath("$.message").isString())
                .andExpect(jsonPath("$.timestamp").doesNotExist())
                .andExpect(jsonPath("$.trace").doesNotExist());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/error"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("internal_error"));
    }

    @Test
    void springStatusErrorsKeepTheirStatusInsteadOfBecoming500() throws Exception {
        // 406: the client only accepts a type this route can't produce
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/auth/me")
                        .header("Authorization", TestAuth.adminBearer(jwt, jdbc))
                        .accept(MediaType.IMAGE_PNG))
                .andExpect(status().isNotAcceptable());
    }

    @Test
    void wrongContentTypeGivesItsOwnCode() throws Exception {
        mvc.perform(post("/auth/login").contentType(MediaType.TEXT_PLAIN).content("hello"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("unsupported_media_type"));
    }

    @Test
    void failedLoginsAreLimitedPerEmailAndAddressPair() throws Exception {
        String email = TestAuth.uniqueEmail("limited");
        for (int i = 0; i < 10; i++) {
            login(email, "10.0.0.1").andExpect(status().isUnauthorized());
        }
        login(email, "10.0.0.1").andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("login_rate_limited"))
                .andExpect(jsonPath("$.details.retryAfterSeconds").isNumber())
                .andExpect(header().exists("Retry-After"));
        // the same email from another address is not blocked
        login(email, "10.0.0.2").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("invalid_credentials"));
        // nor is another email from the blocked address
        login(TestAuth.uniqueEmail("other"), "10.0.0.1").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("invalid_credentials"));
    }

    private org.springframework.test.web.servlet.ResultActions login(String email, String address) throws Exception {
        return mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .with(r -> { r.setRemoteAddr(address); return r; })
                .content("{\"email\":\"" + email + "\",\"password\":\"whatever\"}"));
    }
}
