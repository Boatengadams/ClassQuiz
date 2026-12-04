package com.quiz.identity;

import com.quiz.MariaDbTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Google sign-in with a (fake) client configured: the redirect to Google and what the callback does. */
class GoogleSignInTest extends MariaDbTestBase {

    @DynamicPropertySource
    static void google(DynamicPropertyRegistry registry) {
        registry.add("GOOGLE_CLIENT_ID", () -> "test-client.apps.googleusercontent.com");
        registry.add("GOOGLE_CLIENT_SECRET", () -> "test-only-secret");
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired GoogleSignIn google;

    @Test
    void startRedirectsToGoogleAskingOnlyForOpenId() throws Exception {
        String location = mvc.perform(get("/oauth2/authorization/google"))
                .andExpect(status().isFound()).andReturn().getResponse().getRedirectedUrl();
        assertThat(location).startsWith("https://accounts.google.com/o/oauth2/v2/auth")
                .contains("client_id=test-client.apps.googleusercontent.com")
                .contains("scope=openid&").contains("state=")
                .contains("/login/oauth2/code/google&").contains("code_challenge_method=S256");
    }

    @Test
    void aValidStateFromAnotherBrowserIsRejected() throws Exception {
        MockHttpServletResponse start = mvc.perform(get("/oauth2/authorization/google")).andReturn().getResponse();
        assertThat(start.getHeader("Set-Cookie")).startsWith("cq_oauth=").contains("HttpOnly").contains("Secure")
                .contains("SameSite=Lax").contains("Path=/login/oauth2/code");
        String state = java.net.URLDecoder.decode(
                start.getRedirectedUrl().replaceAll(".*[?&]state=([^&]+).*", "$1"), java.nio.charset.StandardCharsets.UTF_8);
        // the attacker's callback link opened in the victim's browser: right state, no (or another) browser cookie
        assertThat(mvc.perform(get("/login/oauth2/code/google").param("code", "x").param("state", state))
                .andReturn().getResponse().getRedirectedUrl()).endsWith("#result=error");
        assertThat(mvc.perform(get("/login/oauth2/code/google").param("code", "x").param("state", state)
                        .cookie(new jakarta.servlet.http.Cookie("cq_oauth", "someone-else")))
                .andReturn().getResponse().getRedirectedUrl()).endsWith("#result=error");
    }

    @Test
    void theStateStoreReturnsARequestOnlyToItsBrowserAndOnlyOnce() {
        GoogleSignIn.StateStore store = new GoogleSignIn.StateStore();
        org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest auth =
                org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest.authorizationCode()
                        .authorizationUri("https://accounts.google.com/o/oauth2/v2/auth").clientId("c")
                        .state("state-1").build();
        MockHttpServletResponse saved = new MockHttpServletResponse();
        store.saveAuthorizationRequest(auth, new MockHttpServletRequest(), saved);
        String browser = saved.getCookie("cq_oauth").getValue();

        MockHttpServletRequest stranger = new MockHttpServletRequest();
        stranger.setParameter("state", "state-1");
        assertThat(store.removeAuthorizationRequest(stranger, new MockHttpServletResponse())).isNull();

        MockHttpServletRequest same = new MockHttpServletRequest();
        same.setParameter("state", "state-1");
        same.setCookies(new jakarta.servlet.http.Cookie("cq_oauth", browser));
        assertThat(store.loadAuthorizationRequest(same)).isSameAs(auth);
        assertThat(store.removeAuthorizationRequest(same, new MockHttpServletResponse())).isSameAs(auth);
        assertThat(store.removeAuthorizationRequest(same, new MockHttpServletResponse())).isNull();
    }

    @Test
    void aCallbackWithAnUnknownStateGoesBackWithAnError() throws Exception {
        String location = mvc.perform(get("/login/oauth2/code/google").param("code", "x").param("state", "unknown"))
                .andExpect(status().isFound()).andReturn().getResponse().getRedirectedUrl();
        assertThat(location).endsWith("/student/signin#result=error");
    }

    @Test
    void anUnlinkedAccountGetsALinkCookieAndALinkedOneASession() throws Exception {
        String sub = "google-" + UUID.randomUUID();
        MockHttpServletResponse first = callback(sub);
        assertThat(first.getRedirectedUrl()).isEqualTo("http://localhost:5173/student/signin#result=link_required");
        assertThat(first.getHeader("Set-Cookie")).startsWith("cq_link=").contains("HttpOnly").contains("SameSite=Lax")
                .contains("Path=/api/students/link").contains("Max-Age=600");

        String index = "7" + (System.nanoTime() % 1_000_000_000L);
        jdbc.update("INSERT INTO students (index_number, google_sub, display_name, linked_at) VALUES (?, ?, 'A', NOW())",
                index, sub);
        MockHttpServletResponse second = callback(sub);
        assertThat(second.getRedirectedUrl()).endsWith("#result=signed_in");
        assertThat(second.getHeader("Set-Cookie")).startsWith("cq_refresh=");
    }

    private MockHttpServletResponse callback(String sub) throws Exception {
        OidcIdToken token = new OidcIdToken("id-token", Instant.now(), Instant.now().plusSeconds(60),
                Map.of("sub", sub, "iss", "https://accounts.google.com"));
        DefaultOidcUser user = new DefaultOidcUser(AuthorityUtils.createAuthorityList("OIDC_USER"), token);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setContextPath("/api");
        MockHttpServletResponse res = new MockHttpServletResponse();
        google.succeeded(req, res, new OAuth2AuthenticationToken(user, user.getAuthorities(), "google"));
        return res;
    }
}
