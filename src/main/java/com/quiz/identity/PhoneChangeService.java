package com.quiz.identity;

import com.quiz.common.ApiException;
import com.quiz.common.AuditService;
import com.quiz.common.AuditService.Actor;
import com.quiz.common.RateLimiter;
import com.quiz.common.RateLimiter.Limit;
import com.quiz.identity.PhoneChangeRepository.Row;
import com.quiz.push.PushService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * B61 (owner's decision, 25 Dec 2026): moving a student's account to a new phone. The student asks from the new phone
 * (a Google-only sign-in is enough); an admin, or a lecturer or TA of one of their courses, decides with a reason and
 * their own password. Never while a lecture of theirs has check-in open. Approval removes the passkey, ends every
 * session and push subscription, and for 24 hours lets only the asking browser add the new passkey, once.
 */
@Service
public class PhoneChangeService {

    static final Set<String> REASONS = Set.of("lost", "broken", "new_phone", "other");
    static final Duration APPROVAL_WINDOW = Duration.ofHours(24);
    static final Limit REQUESTS = new Limit("phone_change", 3, Duration.ofHours(1));

    public record PhoneChange(String id, String studentId, String studentName, String indexNumber, String reason,
                              String note, String status, String createdAt, String decidedAt, String decidedBy,
                              String decisionReason) {
    }

    private final PhoneChangeRepository repo;
    private final StudentRepository students;
    private final PasskeyRepository passkeys;
    private final RefreshTokenRepository refreshTokens;
    private final PushService push;
    private final AuditService audit;
    private final RateLimiter limiter;
    private final Clock clock;

    public PhoneChangeService(PhoneChangeRepository repo, StudentRepository students, PasskeyRepository passkeys,
                              RefreshTokenRepository refreshTokens, PushService push, AuditService audit,
                              RateLimiter limiter, Clock clock) {
        this.repo = repo;
        this.students = students;
        this.passkeys = passkeys;
        this.refreshTokens = refreshTokens;
        this.push = push;
        this.audit = audit;
        this.limiter = limiter;
        this.clock = clock;
    }

    public PhoneChange mine(long studentId) {
        return repo.latest(studentId).map(PhoneChangeService::view).orElse(null);
    }

    @Transactional
    public PhoneChange request(long studentId, String reason, String note, String deviceHash) {
        limiter.check(REQUESTS, String.valueOf(studentId));
        if (!REASONS.contains(reason)) {
            throw ApiException.badRequest("validation_failed", "Choose why you need a new phone.");
        }
        students.findById(studentId).filter(s -> s.googleSub() != null)
                .orElseThrow(() -> ApiException.unauthorized("unauthenticated", "Please sign in."));
        students.lock(studentId);
        Instant now = clock.instant();
        if (repo.hasPending(studentId)) {
            throw ApiException.conflict("phone_change_pending", "You already asked. Wait for an answer.");
        }
        if (repo.checkInOpen(studentId, now)) {
            throw checkInOpen();
        }
        String cleanNote = note == null || note.isBlank() ? null : note.strip().replaceAll("\\p{Cntrl}", " ");
        long id = repo.insert(studentId, reason, cleanNote, deviceHash, now);
        audit.record(new Actor("STUDENT", String.valueOf(studentId)), "student.phone_change_requested",
                "student:" + studentId, null, Map.of("requestId", id, "reason", reason));
        return view(repo.find(id).orElseThrow());
    }

    public List<PhoneChange> list(long staffId, boolean admin, String status) {
        return repo.list(admin ? null : staffId, status).stream().map(PhoneChangeService::view).toList();
    }

    /** The approver's password is checked by the controller first ({@link AuthService#confirmPassword}). */
    @Transactional
    public PhoneChange decide(long staffId, boolean admin, String requestId, boolean approve, String reason) {
        long id;
        try {
            id = Long.parseLong(requestId);
        } catch (NumberFormatException e) {
            throw notFound();
        }
        Row row = repo.find(id).orElseThrow(PhoneChangeService::notFound);
        if (!admin && !repo.teachesStudent(staffId, row.studentId(), row.createdAt())) {
            throw notFound();
        }
        students.lock(row.studentId());
        Instant now = clock.instant();
        String why = reason.strip();
        if (approve && repo.checkInOpen(row.studentId(), now)) {
            throw checkInOpen();
        }
        if (!repo.decide(id, approve ? "approved" : "refused", staffId, why, now,
                approve ? now.plus(APPROVAL_WINDOW) : null)) {
            throw ApiException.conflict("phone_change_decided", "This request was already decided.");
        }
        if (approve) {
            int removed = passkeys.deleteAll(row.studentId());
            int sessions = refreshTokens.revokeOwner(AuthService.OWNER_STUDENT, row.studentId(), now);
            int subscriptions = push.deleteAllForStudent(row.studentId());
            audit.record(new Actor("LECTURER", String.valueOf(staffId)), "student.phone_change_approved",
                    "student:" + row.studentId(), why, Map.of("requestId", id, "passkeysRemoved", removed,
                            "sessionsEnded", sessions, "pushSubscriptionsRemoved", subscriptions));
        } else {
            audit.record(new Actor("LECTURER", String.valueOf(staffId)), "student.phone_change_refused",
                    "student:" + row.studentId(), why, Map.of("requestId", id));
        }
        return view(repo.find(id).orElseThrow());
    }

    /**
     * Before a passkey is added: after an approved phone change, only the asking browser may add it, within 24 hours.
     * Without an approved, unused request nothing changes (the first passkey, or after an admin reset).
     */
    public void checkRegistration(long studentId, String deviceHash) {
        repo.openApproval(studentId).ifPresent(r -> {
            boolean inTime = r.approvedUntil() != null && clock.instant().isBefore(r.approvedUntil());
            if (!inTime || !r.deviceHash().equals(deviceHash)) {
                throw new ApiException(HttpStatus.FORBIDDEN, "phone_not_approved", "Add your passkey on the phone "
                        + "you asked from, within a day of the approval. Otherwise ask your admin to reset it.");
            }
        });
    }

    /** After the new passkey is added, the approval is used up. */
    public void consume(long studentId) {
        repo.consume(studentId, clock.instant());
    }

    /** An unlink or a passkey reset: any open request is cancelled and a waiting approval used up. */
    public void closeOpen(long studentId) {
        repo.closeOpen(studentId, clock.instant());
    }

    private static PhoneChange view(Row r) {
        return new PhoneChange(String.valueOf(r.id()), String.valueOf(r.studentId()), r.studentName(), r.indexNumber(),
                r.reason(), r.note(), r.status(), r.createdAt().toString(),
                r.decidedAt() == null ? null : r.decidedAt().toString(), r.decidedBy(), r.decisionReason());
    }

    private static ApiException checkInOpen() {
        return ApiException.conflict("checkin_open", "A lecture of yours has check-in open. Try again after it.");
    }

    private static ApiException notFound() {
        return ApiException.notFound("phone_change_not_found", "No such request.");
    }
}
