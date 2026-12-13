package com.quiz.identity;

import com.quiz.analytics.AnalyticsAccounts;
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
import com.quiz.identity.StudentRepository.Student;
import com.quiz.identity.RefreshTokenRepository.RefreshToken;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Lecturer and admin sign-in: invite-only signup, login, rotating refresh tokens, logout and profile.
 */
@Service
public class AuthService {

    static final Limit SIGNUP = new Limit("signup", 5, Duration.ofHours(1));
    /** B46: invite look-ups by the sign-up screen, per client address. */
    static final Limit INVITE_PREVIEW = new Limit("invite_preview", 30, Duration.ofHours(1));
    /** Attempts to change a password, per account (wrong current passwords included). */
    static final Limit PASSWORD_CHANGE = new Limit("password_change", 5, Duration.ofMinutes(15));

    static final String OWNER_LECTURER = "LECTURER";
    static final String OWNER_STUDENT = "STUDENT";

    /**
     * A token used this recently is a concurrent refresh (two tabs, or two requests that both got a 401), not
     * theft: the caller gets a new access token, the cookie stays as the first refresh set it, nothing is revoked.
     */
    static final Duration REFRESH_GRACE = Duration.ofSeconds(10);

    /** B48: a lecturer or admin is signed in on at most this many devices (refresh families) at once. */
    static final int STAFF_DEVICES = 2;

    /** A signed-in session: the response body and the raw refresh token for the cookie (null: keep the cookie). */
    public record Session(AuthResponse body, String refreshToken) {
    }

    private final LecturerRepository lecturers;
    private final StudentRepository students;
    private final PasskeyCount passkeyCount;
    private final RefreshTokenRepository refreshTokens;
    private final InviteService invites;
    private final AssistantRepository assistants;
    private final AnalyticsAccounts analytics;
    private final PasswordEncoder passwords;
    private final JwtService jwt;
    private final RateLimiter rateLimiter;
    private final LoginThrottle loginThrottle;
    private final AuditService audit;
    private final Clock clock;
    private final TransactionTemplate tx;
    /** Compared against when the email is unknown, so a miss takes as long as a wrong password. */
    private final String dummyHash;

    public AuthService(LecturerRepository lecturers, StudentRepository students, PasskeyCount passkeyCount,
                       RefreshTokenRepository refreshTokens, InviteService invites, AssistantRepository assistants,
                       PasswordEncoder passwords, JwtService jwt, RateLimiter rateLimiter,
                       LoginThrottle loginThrottle, AuditService audit, Clock clock,
                       PlatformTransactionManager transactions, AnalyticsAccounts analytics) {
        this.analytics = analytics;
        this.lecturers = lecturers;
        this.students = students;
        this.passkeyCount = passkeyCount;
        this.refreshTokens = refreshTokens;
        this.invites = invites;
        this.assistants = assistants;
        this.passwords = passwords;
        this.jwt = jwt;
        this.rateLimiter = rateLimiter;
        this.loginThrottle = loginThrottle;
        this.audit = audit;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactions);
        this.dummyHash = passwords.encode(Tokens.random());
    }

    @Transactional
    public Session signup(SignupRequest req) {
        String email = normaliseEmail(req.email());
        rateLimiter.check(SIGNUP, email);
        InviteRepository.InviteRow invite = invites.consume(req.inviteToken(), email);
        if (lecturers.emailExists(email)) {
            throw ApiException.conflict("email_taken", "An account with this email already exists.");
        }
        boolean assistant = "TA".equals(invite.kind());
        long id;
        try {
            id = assistant
                    ? lecturers.insertAssistant(email, passwords.encode(req.password()), req.name().trim(),
                            invite.createdBy())
                    : lecturers.insert(email, passwords.encode(req.password()), req.name().trim(), "LECTURER");
        } catch (DuplicateKeyException race) {
            throw ApiException.conflict("email_taken", "An account with this email already exists.");
        }
        if (assistant) {
            // B46: the invite's courses that the lecturer still teaches
            assistants.tickInviteCourses(id, invite);
        }
        Lecturer lecturer = lecturers.findById(id).orElseThrow();
        audit.record(new Actor("LECTURER", String.valueOf(id)), assistant ? "assistant.signup" : "lecturer.signup",
                "lecturer:" + id, null, Map.of("email", email, "inviteId", invite.id()));
        return startSession(lecturer);
    }

    /** B46: what an invite is for, so the sign-up screen can say "assistant to …". */
    public InviteService.InvitePreview previewInvite(String inviteToken, String clientAddress) {
        rateLimiter.check(INVITE_PREVIEW, clientAddress);
        return invites.preview(inviteToken);
    }

    /** {@code clientAddress} only keys the failed-login limit (see {@link LoginThrottle}); it is not stored. */
    public Session login(LoginRequest req, String clientAddress) {
        String email = normaliseEmail(req.email());
        loginThrottle.beforeAttempt(email, clientAddress);
        Lecturer lecturer = lecturers.findByEmail(email).orElse(null);
        boolean matches = passwords.matches(req.password(), lecturer == null ? dummyHash : lecturer.passwordHash());
        // B46: a removed TA gets the same answer as a wrong password, so it doesn't reveal the account
        if (lecturer == null || !matches || lecturer.disabled()) {
            loginThrottle.failed(email, clientAddress);
            throw ApiException.unauthorized("invalid_credentials", "The email or password is wrong.");
        }
        loginThrottle.succeeded(email, clientAddress);
        return startSession(lecturer);
    }

    /**
     * B44: checks a signed-in lecturer's or admin's own password before an account action (unlink, reset or remove
     * passkeys). The same BCrypt check and the same {@link LoginThrottle} limits as {@link #login}: a wrong password
     * here counts as a failed sign-in for the account's email, so guessing is no faster than at /login. The
     * password is never logged, audited or kept. Call it outside a transaction: the throttle may wait.
     */
    public void confirmPassword(long lecturerId, String password, String clientAddress) {
        Lecturer lecturer = lecturers.findById(lecturerId)
                .orElseThrow(() -> ApiException.unauthorized("unauthenticated", "Please sign in."));
        String email = normaliseEmail(lecturer.email());
        loginThrottle.beforeAttempt(email, clientAddress);
        if (!passwords.matches(password, lecturer.passwordHash())) {
            loginThrottle.failed(email, clientAddress);
            throw ApiException.forbidden("password_incorrect", "That password is wrong.");
        }
        loginThrottle.succeeded(email, clientAddress);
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
        AuthResponse body = responseFor(token);
        String raw = Tokens.random();
        long next = refreshTokens.insert(token.ownerType(), token.ownerId(), token.familyId(), Tokens.sha256(raw),
                token.passkeyVerified(), now.plus(RefreshCookies.TTL));
        refreshTokens.setReplacedBy(token.id(), next);
        return new Session(body, raw);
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
        return lecturers.findById(lecturerId).filter(l -> !l.disabled()).map(this::staffUser)
                .orElseThrow(() -> ApiException.unauthorized("unauthenticated", "Please sign in."));
    }

    @Transactional
    public User updateProfile(long lecturerId, String name) {
        lecturers.findById(lecturerId).filter(l -> !l.disabled())
                .orElseThrow(() -> ApiException.unauthorized("unauthenticated", "Please sign in."));
        lecturers.updateDisplayName(lecturerId, name.trim());
        return me(lecturerId);
    }

    /**
     * Changes a lecturer's or admin's password. Every refresh token of the account is revoked (other devices are
     * signed out), and the caller gets a new session so this browser stays signed in.
     */
    @Transactional
    public Session changePassword(long lecturerId, String currentPassword, String newPassword) {
        rateLimiter.check(PASSWORD_CHANGE, String.valueOf(lecturerId));
        Lecturer lecturer = lecturers.findById(lecturerId).filter(l -> !l.disabled())
                .orElseThrow(() -> ApiException.unauthorized("unauthenticated", "Please sign in."));
        if (!passwords.matches(currentPassword, lecturer.passwordHash())) {
            throw ApiException.badRequest("current_password_wrong", "The current password is wrong.");
        }
        if (passwords.matches(newPassword, lecturer.passwordHash())) {
            throw ApiException.badRequest("password_unchanged", "Choose a password you aren't using now.");
        }
        lecturers.updatePasswordHash(lecturerId, passwords.encode(newPassword));
        int revoked = refreshTokens.revokeOwner(OWNER_LECTURER, lecturerId, clock.instant());
        audit.record(new Actor(lecturer.role(), String.valueOf(lecturerId)), "lecturer.password_changed",
                "lecturer:" + lecturerId, null, Map.of("signedOutSessions", revoked));
        return startSession(lecturers.findById(lecturerId).orElseThrow());
    }

    /** The response for a refresh token's owner. A student must still be linked (unlink ends their sessions). */
    private AuthResponse responseFor(RefreshToken token) {
        if (OWNER_STUDENT.equals(token.ownerType())) {
            Student student = students.findById(token.ownerId()).filter(Student::linked)
                    .orElseThrow(AuthService::refreshInvalid);
            return studentResponse(student, token.passkeyVerified());
        }
        if (OWNER_LECTURER.equals(token.ownerType())) {
            return response(lecturers.findById(token.ownerId()).filter(l -> !l.disabled())
                    .orElseThrow(AuthService::refreshInvalid));
        }
        throw refreshInvalid();
    }

    /** Signs a linked student in. A passkey ceremony gives {@code passkeyVerified}; Google alone does not. */
    public Session startStudentSession(Student student, boolean passkeyVerified) {
        String raw = Tokens.random();
        refreshTokens.insert(OWNER_STUDENT, student.id(), UUID.randomUUID().toString(), Tokens.sha256(raw),
                passkeyVerified, clock.instant().plus(RefreshCookies.TTL));
        return new Session(studentResponse(student, passkeyVerified), raw);
    }

    private AuthResponse studentResponse(Student student, boolean passkeyVerified) {
        JwtService.AccessToken access = jwt.issue(String.valueOf(student.id()), OWNER_STUDENT, "STUDENT",
                passkeyVerified);
        return new AuthResponse(access.value(), access.expiresAt().toString(),
                studentUser(student, passkeyVerified));
    }

    User studentUser(Student student, boolean passkeyVerified) {
        String name = student.displayName() == null ? student.indexNumber() : student.displayName();
        return new User(String.valueOf(student.id()), name, "STUDENT", null, student.indexNumber(), passkeyVerified,
                passkeyCount.of(student.id()), student.haptics(), null, null, student.consentVersion())
                .withShareUsage(analytics.shareUsage(OWNER_STUDENT, student.id()));
    }

    /** B22: the signed-in student's own vibration setting. Only ever the caller's row. */
    @Transactional
    public User updateStudentSettings(long studentId, boolean passkeyVerified, boolean haptics) {
        studentMe(studentId, passkeyVerified);
        students.setHaptics(studentId, haptics);
        return studentMe(studentId, passkeyVerified);
    }

    /**
     * B41: a student who linked under an older notice accepts the current one (the version they saw). Audited.
     */
    @Transactional
    public void acceptStudentConsent(long studentId, String consentVersion) {
        String version = consentVersion.trim();
        if (version.isEmpty()) {
            throw ApiException.badRequest("validation_failed", "Some fields are invalid.");
        }
        if (!students.acceptConsent(studentId, version, clock.instant())) {
            throw ApiException.unauthorized("unauthenticated", "Please sign in.");
        }
        audit.record(new Actor(OWNER_STUDENT, String.valueOf(studentId)), "student.consent_accepted",
                "student:" + studentId, null, Map.of("consentVersion", version));
    }

    /** The signed-in student, if still linked. */
    public User studentMe(long studentId, boolean passkeyVerified) {
        return students.findById(studentId).filter(Student::linked).map(s -> studentUser(s, passkeyVerified))
                .orElseThrow(() -> ApiException.unauthorized("unauthenticated", "Please sign in."));
    }

    /** Dev profile only ({@link DevTestLoginController}): a lecturer or admin session without a password. */
    Session devSession(Lecturer lecturer) {
        return startSession(lecturer);
    }

    /**
     * A new sign-in (a new refresh family). B48: if that makes more than {@link #STAFF_DEVICES}, the devices used
     * least recently are signed out in the same transaction (joining the caller's, if any). Refresh rotation stays in
     * its family, so it never counts as a new device.
     */
    private Session startSession(Lecturer lecturer) {
        String raw = Tokens.random();
        tx.executeWithoutResult(status -> {
            Instant now = clock.instant();
            lecturers.lock(lecturer.id());
            refreshTokens.insert(OWNER_LECTURER, lecturer.id(), UUID.randomUUID().toString(), Tokens.sha256(raw),
                    false, now.plus(RefreshCookies.TTL));
            List<String> live = refreshTokens.liveFamilies(OWNER_LECTURER, lecturer.id(), now);
            for (String family : live.subList(Math.min(STAFF_DEVICES, live.size()), live.size())) {
                refreshTokens.revokeFamily(family, now);
                audit.record(Actor.SYSTEM, "auth.session_signed_out", "lecturer:" + lecturer.id(), null,
                        Map.of("reason", "device_limit", "limit", STAFF_DEVICES));
            }
        });
        return new Session(response(lecturer), raw);
    }

    private AuthResponse response(Lecturer lecturer) {
        JwtService.AccessToken access = jwt.issue(String.valueOf(lecturer.id()), OWNER_LECTURER, lecturer.role(), false);
        return new AuthResponse(access.value(), access.expiresAt().toString(), staffUser(lecturer));
    }

    private User staffUser(Lecturer lecturer) {
        return User.lecturer(lecturer).withShareUsage(analytics.shareUsage(OWNER_LECTURER, lecturer.id()));
    }

    private Session graceOrReused(RefreshToken token, Instant now) {
        boolean recent = token.usedAt() != null && !token.usedAt().plus(REFRESH_GRACE).isBefore(now);
        if (recent && token.revokedAt() == null) {
            return new Session(responseFor(token), null);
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
