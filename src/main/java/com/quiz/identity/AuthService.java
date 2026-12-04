package com.quiz.identity;

import com.quiz.common.ApiException;
import com.quiz.common.AuditService;
import com.quiz.common.AuditService.Actor;
import com.quiz.common.JwtService;
import com.quiz.common.RateLimiter;
import com.quiz.common.RateLimiter.Limit;
import com.quiz.common.RefreshCookies;
import com.quiz.common.Tokens;
import com.quiz.identity.AuthDtos.AuthResponse;
import com.quiz.identity.AuthDtos.LoginRequest;
import com.quiz.identity.AuthDtos.SignupRequest;
import com.quiz.identity.AuthDtos.User;
import com.quiz.identity.LecturerRepository.Lecturer;
import com.quiz.identity.RefreshTokenRepository.RefreshToken;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Lecturer and admin sign-in: invite-only signup, login, rotating refresh tokens, logout and profile.
 */
@Service
public class AuthService {

    static final Limit SIGNUP = new Limit("signup", 5, Duration.ofHours(1));

    static final String OWNER_LECTURER = "LECTURER";

    /**
     * A token used this recently is a concurrent refresh (two tabs, or two requests that both got a 401), not
     * theft: the caller gets a new access token, the cookie stays as the first refresh set it, nothing is revoked.
     */
    static final Duration REFRESH_GRACE = Duration.ofSeconds(10);

    /** A signed-in session: the response body and the raw refresh token for the cookie (null: keep the cookie). */
    public record Session(AuthResponse body, String refreshToken) {
    }

    private final LecturerRepository lecturers;
    private final RefreshTokenRepository refreshTokens;
    private final InviteService invites;
    private final PasswordEncoder passwords;
    private final JwtService jwt;
    private final RateLimiter rateLimiter;
    private final LoginThrottle loginThrottle;
    private final AuditService audit;
    private final Clock clock;
    /** Compared against when the email is unknown, so a miss takes as long as a wrong password. */
    private final String dummyHash;

    public AuthService(LecturerRepository lecturers, RefreshTokenRepository refreshTokens, InviteService invites,
                       PasswordEncoder passwords, JwtService jwt, RateLimiter rateLimiter,
                       LoginThrottle loginThrottle, AuditService audit, Clock clock) {
        this.lecturers = lecturers;
        this.refreshTokens = refreshTokens;
        this.invites = invites;
        this.passwords = passwords;
        this.jwt = jwt;
        this.rateLimiter = rateLimiter;
        this.loginThrottle = loginThrottle;
        this.audit = audit;
        this.clock = clock;
        this.dummyHash = passwords.encode(Tokens.random());
    }

    @Transactional
    public Session signup(SignupRequest req) {
        String email = normaliseEmail(req.email());
        rateLimiter.check(SIGNUP, email);
        long inviteId = invites.consume(req.inviteToken(), email);
        if (lecturers.emailExists(email)) {
            throw ApiException.conflict("email_taken", "An account with this email already exists.");
        }
        long id;
        try {
            id = lecturers.insert(email, passwords.encode(req.password()), req.name().trim(), "LECTURER");
        } catch (DuplicateKeyException race) {
            throw ApiException.conflict("email_taken", "An account with this email already exists.");
        }
        Lecturer lecturer = lecturers.findById(id).orElseThrow();
        audit.record(new Actor("LECTURER", String.valueOf(id)), "lecturer.signup", "lecturer:" + id, null,
                Map.of("email", email, "inviteId", inviteId));
        return startSession(lecturer);
    }

    /** {@code clientAddress} only keys the failed-login limit (see {@link LoginThrottle}); it is not stored. */
    public Session login(LoginRequest req, String clientAddress) {
        String email = normaliseEmail(req.email());
        loginThrottle.beforeAttempt(email, clientAddress);
        Lecturer lecturer = lecturers.findByEmail(email).orElse(null);
        boolean matches = passwords.matches(req.password(), lecturer == null ? dummyHash : lecturer.passwordHash());
        if (lecturer == null || !matches) {
            loginThrottle.failed(email, clientAddress);
            throw ApiException.unauthorized("invalid_credentials", "The email or password is wrong.");
        }
        loginThrottle.succeeded(email, clientAddress);
        return startSession(lecturer);
    }

    /**
     * Swaps a refresh token for a new access token and a new refresh token in the same family. Reusing a token
     * that was already swapped revokes the whole family (it may have been stolen). The revocation must survive the
     * error, so ApiExceptions don't roll back.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public Session refresh(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw refreshInvalid();
        }
        Instant now = clock.instant();
        RefreshToken token = refreshTokens.findByHash(Tokens.sha256(rawToken)).orElseThrow(AuthService::refreshInvalid);
        if (token.revokedAt() != null) {
            throw refreshInvalid();
        }
        if (!OWNER_LECTURER.equals(token.ownerType())) {
            throw refreshInvalid();   // student sessions arrive with B5
        }
        if (token.usedAt() != null) {
            return graceOrReused(token, now);
        }
        if (!token.expiresAt().isAfter(now)) {
            throw refreshInvalid();
        }
        if (!refreshTokens.markUsed(token.id(), now)) {
            // another request used it a moment ago
            return graceOrReused(refreshTokens.findByHash(Tokens.sha256(rawToken)).orElseThrow(AuthService::refreshInvalid), now);
        }
        Lecturer lecturer = lecturers.findById(token.ownerId()).orElseThrow(AuthService::refreshInvalid);
        String raw = Tokens.random();
        long next = refreshTokens.insert(OWNER_LECTURER, lecturer.id(), token.familyId(), Tokens.sha256(raw),
                token.passkeyVerified(), now.plus(RefreshCookies.TTL));
        refreshTokens.setReplacedBy(token.id(), next);
        return new Session(response(lecturer), raw);
    }

    /** Revokes the token's family. Unknown or missing tokens are ignored: logout always succeeds. */
    @Transactional
    public void logout(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return;
        }
        refreshTokens.findByHash(Tokens.sha256(rawToken))
                .ifPresent(t -> refreshTokens.revokeFamily(t.familyId(), clock.instant()));
    }

    public User me(long lecturerId) {
        return lecturers.findById(lecturerId).map(User::lecturer)
                .orElseThrow(() -> ApiException.unauthorized("unauthenticated", "Please sign in."));
    }

    @Transactional
    public User updateProfile(long lecturerId, String name) {
        lecturers.findById(lecturerId).orElseThrow(() -> ApiException.unauthorized("unauthenticated", "Please sign in."));
        lecturers.updateDisplayName(lecturerId, name.trim());
        return me(lecturerId);
    }

    private Session startSession(Lecturer lecturer) {
        String raw = Tokens.random();
        refreshTokens.insert(OWNER_LECTURER, lecturer.id(), UUID.randomUUID().toString(), Tokens.sha256(raw), false,
                clock.instant().plus(RefreshCookies.TTL));
        return new Session(response(lecturer), raw);
    }

    private AuthResponse response(Lecturer lecturer) {
        JwtService.AccessToken access = jwt.issue(String.valueOf(lecturer.id()), OWNER_LECTURER, lecturer.role(), false);
        return new AuthResponse(access.value(), access.expiresAt().toString(), User.lecturer(lecturer));
    }

    private Session graceOrReused(RefreshToken token, Instant now) {
        boolean recent = token.usedAt() != null && !token.usedAt().plus(REFRESH_GRACE).isBefore(now);
        if (recent && token.revokedAt() == null) {
            Lecturer lecturer = lecturers.findById(token.ownerId()).orElseThrow(AuthService::refreshInvalid);
            return new Session(response(lecturer), null);
        }
        throw reused(token, now);
    }

    private ApiException reused(RefreshToken token, Instant now) {
        refreshTokens.revokeFamily(token.familyId(), now);
        audit.record(new Actor(token.ownerType(), String.valueOf(token.ownerId())), "refresh.reused",
                "refresh_family:" + token.familyId());
        return ApiException.unauthorized("refresh_reused", "This sign-in was used elsewhere. Please sign in again.");
    }

    private static ApiException refreshInvalid() {
        return ApiException.unauthorized("refresh_invalid", "Your session has ended. Please sign in again.");
    }

    static String normaliseEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
