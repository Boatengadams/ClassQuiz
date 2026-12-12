package com.quiz.identity;

import com.quiz.common.ApiException;
import com.quiz.common.AuditService;
import com.quiz.common.AuditService.Actor;
import com.quiz.common.Paging;
import com.quiz.common.Paging.Page;
import com.quiz.common.RateLimiter;
import com.quiz.common.RateLimiter.Limit;
import com.quiz.common.Tokens;
import com.quiz.identity.InviteRepository.InviteRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

/**
 * Lecturer invites: an admin invites one email; the invite is single-use and valid 7 days. The token is shown
 * once and only its hash is stored.
 */
@Service
public class InviteService {

    static final Duration TTL = Duration.ofDays(7);
    static final Limit CREATE = new Limit("invite", 50, Duration.ofHours(1));
    static final Set<String> STATUSES = Set.of("pending", "used", "revoked", "expired");

    public record Invite(String id, String email, String status, String createdAt, String expiresAt,
                         String createdBy, String usedAt) {

        static Invite of(InviteRow row, Instant now) {
            return new Invite(String.valueOf(row.id()), row.email(), row.status(now), row.createdAt().toString(),
                    row.expiresAt().toString(), row.createdByName(),
                    row.usedAt() == null ? null : row.usedAt().toString());
        }
    }

    public record InviteCreated(String id, String email, String status, String createdAt, String expiresAt,
                                String createdBy, String usedAt, String token) {
    }

    private final InviteRepository invites;
    private final LecturerRepository lecturers;
    private final RateLimiter rateLimiter;
    private final AuditService audit;
    private final Clock clock;

    public InviteService(InviteRepository invites, LecturerRepository lecturers, RateLimiter rateLimiter,
                         AuditService audit, Clock clock) {
        this.invites = invites;
        this.lecturers = lecturers;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public InviteCreated create(long adminId, String rawEmail) {
        rateLimiter.check(CREATE, "admin:" + adminId);
        String email = AuthService.normaliseEmail(rawEmail);
        if (lecturers.emailExists(email)) {
            throw ApiException.conflict("email_taken", "An account with this email already exists.");
        }
        Instant now = clock.instant();
        invites.revokePendingForEmail(email, now);
        String token = Tokens.random();
        long id = invites.insert(email, Tokens.sha256(token), adminId, now, now.plus(TTL));
        audit.record(new Actor("ADMIN", String.valueOf(adminId)), "invite.create", "invite:" + id, null,
                Map.of("email", email));
        Invite i = Invite.of(invites.findById(id).orElseThrow(), now);
        return new InviteCreated(i.id(), i.email(), i.status(), i.createdAt(), i.expiresAt(), i.createdBy(),
                i.usedAt(), token);
    }

    public Page<Invite> list(String status, int limit, String cursor) {
        if (status != null && !STATUSES.contains(status)) {
            throw new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST, "validation_failed",
                    "Some fields are invalid.", Map.of("fields", Map.of("status", "must be pending, used, revoked or expired")));
        }
        Long before = Paging.decode(cursor);
        Instant now = clock.instant();
        Page<InviteRow> rows = Paging.page(invites.page(status, before, limit + 1, now), limit, InviteRow::id);
        return new Page<>(rows.items().stream().map(r -> Invite.of(r, now)).toList(), rows.nextCursor());
    }

    @Transactional
    public void revoke(long adminId, long inviteId) {
        InviteRow row = invites.findById(inviteId).filter(r -> "LECTURER".equals(r.kind()))
                .orElseThrow(() -> ApiException.notFound("invite_not_found", "No such invite."));
        if (row.usedAt() != null) {
            throw ApiException.conflict("invite_used", "This invite has already been used.");
        }
        Instant now = clock.instant();
        if ("pending".equals(row.status(now))) {   // revoked or expired: nothing to do
            invites.revoke(inviteId, now);
            audit.record(new Actor("ADMIN", String.valueOf(adminId)), "invite.revoke", "invite:" + inviteId);
        }
    }

    /**
     * Uses the invite for {@code email} inside the signup transaction and returns it (its kind says whether it makes
     * a lecturer or a TA). Unknown, used, revoked, expired and wrong-email invites all give the same 403
     * {@code invite_invalid}.
     */
    @Transactional
    public InviteRow consume(String rawToken, String email) {
        Instant now = clock.instant();
        InviteRow row = invites.findByTokenHash(Tokens.sha256(rawToken)).orElse(null);
        if (row == null || !row.email().equalsIgnoreCase(email) || !"pending".equals(row.status(now))
                || !invites.markUsed(row.id(), now)) {
            throw invalid();
        }
        return row;
    }

    /** B46: what a usable invite is for (the sign-up screen's wording). Changes nothing. */
    public InvitePreview preview(String rawToken) {
        InviteRow row = invites.findByTokenHash(Tokens.sha256(rawToken))
                .filter(r -> "pending".equals(r.status(clock.instant())))
                .orElseThrow(InviteService::invalid);
        return "TA".equals(row.kind()) ? new InvitePreview("TA", row.createdByName())
                : new InvitePreview("LECTURER", null);
    }

    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public record InvitePreview(String kind, String lecturerName) {
    }

    private static ApiException invalid() {
        return ApiException.forbidden("invite_invalid", "This invite is not valid. Ask for a new one.");
    }
}
