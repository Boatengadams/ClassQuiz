package com.quiz.identity;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Admin invite routes: create (token once, hash stored), list with paging and status, revoke. */
class InviteApiTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;

    @Test
    void createsASingleUseInviteValidForSevenDaysAndStoresOnlyTheHash() throws Exception {
        String email = TestAuth.uniqueEmail("inv");
        JsonNode created = create(email);
        String token = created.get("token").asString();
        assertThat(token).hasSizeGreaterThanOrEqualTo(43);
        assertThat(created.get("status").asString()).isEqualTo("pending");
        assertThat(created.get("email").asString()).isEqualTo(email);
        assertThat(created.get("createdBy").asString()).isEqualTo("Administrator");
        Duration ttl = Duration.between(Instant.parse(created.get("createdAt").asString()),
                Instant.parse(created.get("expiresAt").asString()));
        assertThat(ttl).isEqualTo(Duration.ofDays(7));
        String stored = jdbc.queryForObject("SELECT token_hash FROM invites WHERE email = ?", String.class, email);
        assertThat(stored).isEqualTo(com.quiz.common.Tokens.sha256(token)).isNotEqualTo(token);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'invite.create' AND target = ?",
                Integer.class, "invite:" + created.get("id").asString())).isEqualTo(1);
    }

    @Test
    void aNewInviteForTheSameEmailRevokesTheOldOne() throws Exception {
        String email = TestAuth.uniqueEmail("again");
        String first = create(email).get("id").asString();
        create(email);
        assertThat(jdbc.queryForObject("SELECT revoked_at IS NOT NULL FROM invites WHERE id = ?", Boolean.class,
                Long.parseLong(first))).isTrue();
    }

    @Test
    void cannotInviteAnEmailThatHasAnAccount() throws Exception {
        String email = TestAuth.uniqueEmail("taken");
        TestAuth.createLecturer(jdbc, email, "correct-horse-1");
        mvc.perform(post("/admin/invites").header("Authorization", admin()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("email_taken"));
    }

    @Test
    void onlyAdminsManageInvites() throws Exception {
        long lecturer = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("lect"), "correct-horse-1");
        String lecturerBearer = TestAuth.bearer(jwt, lecturer, "LECTURER");
        mvc.perform(post("/admin/invites").header("Authorization", lecturerBearer)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"x@uni.test\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("forbidden"));
        mvc.perform(get("/admin/invites").header("Authorization", lecturerBearer))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/admin/invites/1").header("Authorization", TestAuth.studentBearer(jwt)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/admin/invites")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("unauthenticated"));
    }

    @Test
    void listsInvitesNewestFirstInPagesWithoutTokens() throws Exception {
        for (int i = 0; i < 5; i++) {
            create(TestAuth.uniqueEmail("page"));
        }
        Set<String> seen = new HashSet<>();
        String cursor = null;
        int pages = 0;
        long previousId = Long.MAX_VALUE;
        do {
            String url = "/admin/invites?limit=2" + (cursor == null ? "" : "&cursor=" + cursor);
            JsonNode page = mapper.readTree(mvc.perform(get(url).header("Authorization", admin()))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertThat(page.get("items").size()).isLessThanOrEqualTo(2);
            for (JsonNode item : page.get("items")) {
                assertThat(item.has("token")).isFalse();
                long id = Long.parseLong(item.get("id").asString());
                assertThat(id).isLessThan(previousId);
                previousId = id;
                assertThat(seen.add(item.get("id").asString())).isTrue();
            }
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
            pages++;
        } while (cursor != null && pages < 100);
        assertThat(seen).hasSizeGreaterThanOrEqualTo(5);
        assertThat(cursor).isNull();
    }

    @Test
    void filtersByStatus() throws Exception {
        String email = TestAuth.uniqueEmail("status");
        String id = create(email).get("id").asString();
        mvc.perform(delete("/admin/invites/" + id).header("Authorization", admin())).andExpect(status().isNoContent());
        JsonNode revoked = mapper.readTree(mvc.perform(get("/admin/invites?status=revoked&limit=200")
                .header("Authorization", admin())).andReturn().getResponse().getContentAsString());
        assertThat(revoked.get("items").valueStream().map(n -> n.get("id").asString())).contains(id);
        assertThat(revoked.get("items").valueStream().map(n -> n.get("status").asString())).containsOnly("revoked");
        mvc.perform(get("/admin/invites?status=bogus").header("Authorization", admin()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
    }

    @Test
    void rejectsBadPaging() throws Exception {
        mvc.perform(get("/admin/invites?limit=201").header("Authorization", admin()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
        mvc.perform(get("/admin/invites?limit=0").header("Authorization", admin()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
        mvc.perform(get("/admin/invites?cursor=not-a-cursor").header("Authorization", admin()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_cursor"));
    }

    @Test
    void revokingAnExpiredInviteChangesNothing() throws Exception {
        String email = TestAuth.uniqueEmail("old");
        String id = create(email).get("id").asString();
        jdbc.update("UPDATE invites SET expires_at = NOW(3) - INTERVAL 1 DAY WHERE id = ?", Long.parseLong(id));
        mvc.perform(delete("/admin/invites/" + id).header("Authorization", admin())).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT revoked_at IS NULL FROM invites WHERE id = ?", Boolean.class,
                Long.parseLong(id))).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'invite.revoke' AND target = ?",
                Integer.class, "invite:" + id)).isZero();
    }

    @Test
    void revokingIsIdempotentButAUsedInviteCannotBeRevoked() throws Exception {
        String id = create(TestAuth.uniqueEmail("rev")).get("id").asString();
        mvc.perform(delete("/admin/invites/" + id).header("Authorization", admin())).andExpect(status().isNoContent());
        mvc.perform(delete("/admin/invites/" + id).header("Authorization", admin())).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'invite.revoke' AND target = ?",
                Integer.class, "invite:" + id)).isEqualTo(1);

        String usedEmail = TestAuth.uniqueEmail("used");
        JsonNode used = create(usedEmail);
        mvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                .content("{\"inviteToken\":\"" + used.get("token").asString() + "\",\"name\":\"New One\",\"email\":\""
                        + usedEmail + "\",\"password\":\"longpassword1\"}")).andExpect(status().isCreated());
        mvc.perform(delete("/admin/invites/" + used.get("id").asString()).header("Authorization", admin()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("invite_used"));

        mvc.perform(delete("/admin/invites/999999999").header("Authorization", admin()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("invite_not_found"));
        mvc.perform(delete("/admin/invites/abc").header("Authorization", admin()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("invite_not_found"));
    }

    private JsonNode create(String email) throws Exception {
        return mapper.readTree(mvc.perform(post("/admin/invites").header("Authorization", admin())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    private String admin() {
        return TestAuth.adminBearer(jwt, jdbc);
    }
}
