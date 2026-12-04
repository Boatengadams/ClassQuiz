package com.quiz.identity;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Lecturer auth routes: invite-only signup, login, refresh rotation, logout, me and profile. */
class AuthApiTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired JwtDecoder decoder;
    @Autowired ObjectMapper mapper;
    @LocalServerPort int port;

    // ───────── signup ─────────

    @Test
    void signupWithAValidInviteCreatesALecturerAndSignsIn() throws Exception {
        String email = TestAuth.uniqueEmail("new");
        String token = invite(email);

        MvcResult res = mvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(signup(token, email.toUpperCase(), "longpassword1")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.token").isString())
                .andExpect(jsonPath("$.expiresAt").isString())
                .andExpect(jsonPath("$.user.email").value(email))
                .andExpect(jsonPath("$.user.role").value("LECTURER"))
                .andExpect(jsonPath("$.user.name").value("Test Lecturer"))
                .andReturn();
        assertThat(refreshCookie(res)).isNotBlank();
        assertThat(jdbc.queryForObject("SELECT role FROM lecturers WHERE email = ?", String.class, email))
                .isEqualTo("LECTURER");
        assertThat(jdbc.queryForObject("SELECT password_hash FROM lecturers WHERE email = ?", String.class, email))
                .startsWith("{bcrypt}$2").doesNotContain("longpassword1");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'lecturer.signup' "
                + "AND JSON_VALUE(details, '$.email') = ?", Integer.class, email)).isEqualTo(1);
    }

    @Test
    void signupWithoutAnInviteIsRefused() throws Exception {
        mvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(signup("x".repeat(43), TestAuth.uniqueEmail("nobody"), "longpassword1")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("invite_invalid"));
    }

    @Test
    void signupWithAnotherEmailThanTheInvitesIsRefusedAndKeepsTheInvite() throws Exception {
        String email = TestAuth.uniqueEmail("invited");
        String token = invite(email);
        mvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(signup(token, TestAuth.uniqueEmail("other"), "longpassword1")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("invite_invalid"));
        // the rightful owner can still use it
        mvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(signup(token, email, "longpassword1")))
                .andExpect(status().isCreated());
    }

    @Test
    void anInviteWorksOnlyOnce() throws Exception {
        String email = TestAuth.uniqueEmail("once");
        String token = invite(email);
        mvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                .content(signup(token, email, "longpassword1"))).andExpect(status().isCreated());
        mvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(signup(token, email, "longpassword1")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("invite_invalid"));
    }

    @Test
    void expiredAndRevokedInvitesAreRefused() throws Exception {
        String expiredEmail = TestAuth.uniqueEmail("expired");
        String expired = invite(expiredEmail);
        jdbc.update("UPDATE invites SET expires_at = NOW(3) - INTERVAL 1 MINUTE WHERE email = ?", expiredEmail);
        mvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(signup(expired, expiredEmail, "longpassword1")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("invite_invalid"));

        String revokedEmail = TestAuth.uniqueEmail("revoked");
        String revoked = invite(revokedEmail);
        jdbc.update("UPDATE invites SET revoked_at = NOW(3) WHERE email = ?", revokedEmail);
        mvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(signup(revoked, revokedEmail, "longpassword1")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("invite_invalid"));
    }

    @Test
    void signupValidatesEveryField() throws Exception {
        mvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"inviteToken\":\"short\",\"name\":\"A\",\"email\":\"not-an-email\",\"password\":\"short\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"))
                .andExpect(jsonPath("$.details.fields.inviteToken").exists())
                .andExpect(jsonPath("$.details.fields.name").exists())
                .andExpect(jsonPath("$.details.fields.email").exists())
                .andExpect(jsonPath("$.details.fields.password").exists());
    }

    // ───────── login, me, profile ─────────

    @Test
    void loginReturnsATokenAndAnHttpOnlyRefreshCookie() throws Exception {
        String email = TestAuth.uniqueEmail("login");
        TestAuth.createLecturer(jdbc, email, "correct-horse-1");
        MvcResult res = login(email, "correct-horse-1").andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").value(email))
                .andReturn();
        String setCookie = res.getResponse().getHeader("Set-Cookie");
        assertThat(setCookie).startsWith("cq_refresh=").contains("HttpOnly").contains("Secure")
                .contains("SameSite=Strict").contains("Path=/auth").contains("Max-Age=2592000");
    }

    @Test
    void wrongPasswordAndUnknownEmailGiveTheSameError() throws Exception {
        String email = TestAuth.uniqueEmail("wrong");
        TestAuth.createLecturer(jdbc, email, "correct-horse-1");
        login(email, "wrong-password").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("invalid_credentials"));
        login(TestAuth.uniqueEmail("unknown"), "wrong-password").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("invalid_credentials"));
    }

    @Test
    void accessTokensLastFifteenMinutesAndCarryTheRole() throws Exception {
        String email = TestAuth.uniqueEmail("ttl");
        TestAuth.createLecturer(jdbc, email, "correct-horse-1");
        String token = mapper.readTree(login(email, "correct-horse-1").andReturn().getResponse().getContentAsString())
                .get("token").asString();
        Jwt decoded = decoder.decode(token);
        assertThat(Duration.between(decoded.getIssuedAt(), decoded.getExpiresAt())).isEqualTo(Duration.ofMinutes(15));
        assertThat(decoded.getClaimAsString("role")).isEqualTo("LECTURER");
        assertThat(decoded.getClaimAsString("typ")).isEqualTo("LECTURER");
    }

    @Test
    void meAndProfileWorkForTheSignedInLecturer() throws Exception {
        String email = TestAuth.uniqueEmail("me");
        long id = TestAuth.createLecturer(jdbc, email, "correct-horse-1");
        String bearer = TestAuth.bearer(jwt, id, "LECTURER");
        mvc.perform(get("/auth/me").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(String.valueOf(id)))
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.indexNumber").doesNotExist());
        mvc.perform(put("/auth/profile").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"  Dr Ama Mensah  \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Dr Ama Mensah"));
        mvc.perform(put("/auth/profile").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
    }

    @Test
    void meNeedsAToken() throws Exception {
        mvc.perform(get("/auth/me")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("unauthenticated"));
    }

    @Test
    void profileIsForLecturersAndAdminsOnly() throws Exception {
        mvc.perform(put("/auth/profile").header("Authorization", TestAuth.studentBearer(jwt))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Kofi\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("forbidden"));
    }

    // ───────── refresh and logout ─────────

    @Test
    void refreshRotatesTheTokenAndStoresOnlyHashes() throws Exception {
        String first = signedInCookie();
        MvcResult res = mvc.perform(post("/auth/refresh").cookie(new Cookie("cq_refresh", first)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isString())
                .andReturn();
        String second = refreshCookie(res);
        assertThat(second).isNotBlank().isNotEqualTo(first);
        List<String> stored = jdbc.queryForList("SELECT token_hash FROM refresh_tokens", String.class);
        assertThat(stored).doesNotContain(first, second).allMatch(h -> h.matches("[0-9a-f]{64}"));
        // the new one works
        mvc.perform(post("/auth/refresh").cookie(new Cookie("cq_refresh", second))).andExpect(status().isOk());
    }

    @Test
    void reusingARotatedTokenRevokesTheWholeFamily() throws Exception {
        String first = signedInCookie();
        String second = refreshCookie(mvc.perform(post("/auth/refresh").cookie(new Cookie("cq_refresh", first)))
                .andExpect(status().isOk()).andReturn());
        // outside the 10-second grace window for concurrent refreshes
        jdbc.update("UPDATE refresh_tokens SET used_at = NOW(3) - INTERVAL 1 MINUTE WHERE token_hash = ?",
                com.quiz.common.Tokens.sha256(first));

        MvcResult reuse = mvc.perform(post("/auth/refresh").cookie(new Cookie("cq_refresh", first)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("refresh_reused"))
                .andReturn();
        assertThat(reuse.getResponse().getHeader("Set-Cookie")).contains("Max-Age=0");
        // the thief's rotated token is dead too
        mvc.perform(post("/auth/refresh").cookie(new Cookie("cq_refresh", second)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("refresh_invalid"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'refresh.reused'", Integer.class))
                .isPositive();
    }

    @Test
    void aConcurrentRefreshWithinTheGraceWindowDoesNotSignAnyoneOut() throws Exception {
        String first = signedInCookie();
        String second = refreshCookie(mvc.perform(post("/auth/refresh").cookie(new Cookie("cq_refresh", first)))
                .andExpect(status().isOk()).andReturn());
        // a second tab refreshes with the same (just rotated) cookie
        MvcResult other = mvc.perform(post("/auth/refresh").cookie(new Cookie("cq_refresh", first)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isString())
                .andReturn();
        assertThat(other.getResponse().getHeader("Set-Cookie")).isNull();
        // nothing was revoked: the rotated cookie still works
        mvc.perform(post("/auth/refresh").cookie(new Cookie("cq_refresh", second))).andExpect(status().isOk());
    }

    @Test
    void refreshWithoutOrWithAnUnknownCookieFails() throws Exception {
        mvc.perform(post("/auth/refresh")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("refresh_invalid"));
        mvc.perform(post("/auth/refresh").cookie(new Cookie("cq_refresh", "made-up")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("refresh_invalid"))
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("Max-Age=0")));
    }

    @Test
    void anExpiredRefreshTokenFails() throws Exception {
        String cookie = signedInCookie();
        jdbc.update("UPDATE refresh_tokens SET expires_at = NOW(3) - INTERVAL 1 SECOND WHERE token_hash = ?",
                com.quiz.common.Tokens.sha256(cookie));
        mvc.perform(post("/auth/refresh").cookie(new Cookie("cq_refresh", cookie)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("refresh_invalid"));
    }

    @Test
    void logoutRevokesTheFamilyAndClearsTheCookie() throws Exception {
        String cookie = signedInCookie();
        MvcResult res = mvc.perform(post("/auth/logout").cookie(new Cookie("cq_refresh", cookie)))
                .andExpect(status().isNoContent()).andReturn();
        assertThat(res.getResponse().getHeader("Set-Cookie")).startsWith("cq_refresh=;").contains("Max-Age=0");
        mvc.perform(post("/auth/refresh").cookie(new Cookie("cq_refresh", cookie)))
                .andExpect(status().isUnauthorized());
        // logging out again, or with no cookie, still succeeds
        mvc.perform(post("/auth/logout")).andExpect(status().isNoContent());
    }

    @Test
    void theRealServerScopesTheCookieToApiAuth() throws Exception {
        String email = TestAuth.uniqueEmail("real");
        TestAuth.createLecturer(jdbc, email, "correct-horse-1");
        HttpResponse<String> res = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                                URI.create("http://localhost:" + port + "/api/auth/login"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(
                                "{\"email\":\"" + email + "\",\"password\":\"correct-horse-1\"}")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.headers().firstValue("Set-Cookie")).hasValueSatisfying(c -> assertThat(c)
                .contains("Path=/api/auth").contains("HttpOnly").contains("Secure").contains("SameSite=Strict"));
    }

    // ───────── helpers ─────────

    private String invite(String email) throws Exception {
        String body = mvc.perform(post("/admin/invites").header("Authorization", TestAuth.adminBearer(jwt, jdbc))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).get("token").asString();
    }

    private static String signup(String token, String email, String password) {
        return "{\"inviteToken\":\"" + token + "\",\"name\":\"Test Lecturer\",\"email\":\"" + email
                + "\",\"password\":\"" + password + "\"}";
    }

    private org.springframework.test.web.servlet.ResultActions login(String email, String password) throws Exception {
        return mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"));
    }

    private String signedInCookie() throws Exception {
        String email = TestAuth.uniqueEmail("refresh");
        TestAuth.createLecturer(jdbc, email, "correct-horse-1");
        return refreshCookie(login(email, "correct-horse-1").andExpect(status().isOk()).andReturn());
    }

    static String refreshCookie(MvcResult res) {
        String header = res.getResponse().getHeader("Set-Cookie");
        assertThat(header).startsWith("cq_refresh=");
        return header.substring("cq_refresh=".length(), header.indexOf(';'));
    }
}
