package com.quiz.identity;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.quiz.common.RefreshCookies;
import com.quiz.common.SecurityExtension;
import com.quiz.common.Tokens;
import com.quiz.identity.LinkService.LinkRequired;
import com.quiz.identity.LinkService.SignedIn;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;

/**
 * "Continue with Google" for students, on only when {@code GOOGLE_CLIENT_ID} and {@code GOOGLE_CLIENT_SECRET}
 * are set. Google's callback ends with a redirect to the frontend's {@code /student/signin#result=…}:
 * {@code signed_in} (refresh cookie set), {@code link_required} ({@code cq_link} cookie set) or {@code error}.
 *
 * <p>The API is stateless, so the OAuth {@code state} is kept for 10 minutes in memory instead of in an HTTP
 * session, bound to the starting browser by a cookie ({@link StateStore}). One server instance; several instances
 * would need a shared store.
 */
@Configuration
@ConditionalOnExpression("!'${GOOGLE_CLIENT_ID:}'.isBlank() && !'${GOOGLE_CLIENT_SECRET:}'.isBlank()")
public class GoogleSignIn implements SecurityExtension {

    private static final Logger log = LoggerFactory.getLogger(GoogleSignIn.class);

    private final String clientId;
    private final String clientSecret;
    private final String frontendOrigin;
    private final LinkService links;
    private final RefreshCookies refreshCookies;
    private final LinkCookies linkCookies;

    public GoogleSignIn(@Value("${GOOGLE_CLIENT_ID}") String clientId,
                        @Value("${GOOGLE_CLIENT_SECRET}") String clientSecret,
                        @Value("${app.frontend-origin}") String frontendOrigin,
                        LinkService links, RefreshCookies refreshCookies, LinkCookies linkCookies) {
        this.clientId = clientId.trim();
        this.clientSecret = clientSecret.trim();
        this.frontendOrigin = frontendOrigin.replaceAll("/+$", "");
        this.links = links;
        this.refreshCookies = refreshCookies;
        this.linkCookies = linkCookies;
    }

    @Bean
    ClientRegistrationRepository googleClientRegistrations() {
        ClientRegistration google = CommonOAuth2Provider.GOOGLE.getBuilder("google")
                .clientId(clientId)
                .clientSecret(clientSecret)
                .scope("openid")   // the sub is all ClassQuiz needs: no email or profile
                .build();
        return new InMemoryClientRegistrationRepository(google);
    }

    @Override
    public void apply(HttpSecurity http) throws Exception {
        http.oauth2Login(o -> o
                .clientRegistrationRepository(googleClientRegistrations())
                .authorizationEndpoint(a -> a.authorizationRequestRepository(new StateStore()))
                .successHandler(this::succeeded)
                .failureHandler((req, res, e) -> {
                    log.info("Google sign-in failed: {}", e.getClass().getSimpleName());
                    redirect(res, "error");
                }));
    }

    void succeeded(HttpServletRequest req, HttpServletResponse res, Authentication authentication)
            throws IOException {
        String sub = authentication.getPrincipal() instanceof OidcUser user ? user.getSubject() : null;
        if (sub == null) {
            redirect(res, "error");
            return;
        }
        switch (links.afterGoogle(sub)) {
            case SignedIn signedIn -> {
                refreshCookies.set(req, res, signedIn.session().refreshToken());
                redirect(res, "signed_in");
            }
            case LinkRequired required -> {
                linkCookies.set(req, res, required.linkToken());
                redirect(res, "link_required");
            }
        }
    }

    private void redirect(HttpServletResponse res, String result) throws IOException {
        res.sendRedirect(frontendOrigin + "/student/signin#result=" + result);
    }

    /**
     * OAuth authorization requests keyed by their state, for 10 minutes, used once, and bound to the browser that
     * started sign-in: saving sets a random {@code cq_oauth} cookie, and only a callback carrying that cookie (its
     * SHA-256 is kept with the request) gets the request back. Without this, someone could start sign-in, send
     * their own callback link to a student, and have the student link the attacker's Google account (login CSRF).
     */
    static final class StateStore implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {

        static final String COOKIE = "cq_oauth";
        private static final Duration TTL = Duration.ofMinutes(10);

        private record Pending(OAuth2AuthorizationRequest request, String browserHash) {
        }

        private final Cache<String, Pending> requests = Caffeine.newBuilder()
                .expireAfterWrite(TTL)
                .maximumSize(100_000)
                .build();

        @Override
        public OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
            String state = request.getParameter("state");
            Pending pending = state == null ? null : requests.getIfPresent(state);
            return pending != null && sameBrowser(pending, request) ? pending.request() : null;
        }

        @Override
        public void saveAuthorizationRequest(OAuth2AuthorizationRequest authorizationRequest,
                                             HttpServletRequest request, HttpServletResponse response) {
            if (authorizationRequest == null) {
                return;
            }
            String browser = Tokens.random();
            requests.put(authorizationRequest.getState(), new Pending(authorizationRequest, Tokens.sha256(browser)));
            response.addHeader(HttpHeaders.SET_COOKIE, cookie(request, browser, TTL).toString());
        }

        @Override
        public OAuth2AuthorizationRequest removeAuthorizationRequest(HttpServletRequest request,
                                                                     HttpServletResponse response) {
            String state = request.getParameter("state");
            Pending pending = state == null ? null : requests.getIfPresent(state);
            if (pending == null || !sameBrowser(pending, request)) {
                return null;
            }
            requests.asMap().remove(state, pending);
            response.addHeader(HttpHeaders.SET_COOKIE, cookie(request, "", Duration.ZERO).toString());
            return pending.request();
        }

        private static boolean sameBrowser(Pending pending, HttpServletRequest request) {
            Cookie[] cookies = request.getCookies();
            if (cookies == null) {
                return false;
            }
            for (Cookie c : cookies) {
                if (COOKIE.equals(c.getName()) && c.getValue() != null && !c.getValue().isEmpty()
                        && MessageDigest.isEqual(Tokens.sha256(c.getValue()).getBytes(StandardCharsets.US_ASCII),
                        pending.browserHash().getBytes(StandardCharsets.US_ASCII))) {
                    return true;
                }
            }
            return false;
        }

        /** Lax, so the top-level redirect back from Google carries it; only the callback path sees it. */
        private static ResponseCookie cookie(HttpServletRequest request, String value, Duration maxAge) {
            return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(true).sameSite("Lax")
                    .path(request.getContextPath() + "/login/oauth2/code").maxAge(maxAge).build();
        }
    }
}
