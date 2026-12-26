package com.quiz.identity;

import com.quiz.analytics.AnalyticsAccounts;
import com.quiz.common.ApiException;
import com.quiz.common.AuditService;
import com.quiz.common.AuditService.Actor;
import com.quiz.common.RateLimiter;
import com.quiz.common.RateLimiter.Limit;
import com.quiz.common.Tokens;
import com.quiz.identity.AssistantRepository.AssistantRow;
import com.quiz.identity.AssistantRepository.CourseRef;
import com.quiz.identity.InviteRepository.InviteRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Teaching assistants (B46). A lecturer invites a TA by email for some of their own courses, changes the ticks, and
 * removes them; an admin lists and removes any TA. Course access itself is {@code course_staff} (CourseAccess).
 */
@Service
public class AssistantService {

    static final Limit INVITE = new Limit("assistant_invite", 30, Duration.ofHours(1));

    public record Lecturer(String id, String name) {
    }

    public record Assistant(String id, String name, String email, Lecturer lecturer, List<CourseRef> courses,
                            boolean mayExport, String createdAt) {
    }

    public record AssistantInvite(String id, String email, List<CourseRef> courses, String createdAt,
                                  String expiresAt) {
    }

    public record AssistantInviteCreated(String id, String email, List<CourseRef> courses, String createdAt,
                                         String expiresAt, String token) {

        @Override
        public String toString() {
            return "AssistantInviteCreated[id=" + id + "]";
        }
    }

    public record AssistantList(List<Assistant> assistants, List<AssistantInvite> invites) {
    }

    private final AssistantRepository assistants;
    private final InviteRepository invites;
    private final LecturerRepository lecturers;
    private final RefreshTokenRepository refreshTokens;
    private final RateLimiter rateLimiter;
    private final AuditService audit;
    private final Clock clock;
    private final AnalyticsAccounts analytics;

    public AssistantService(AssistantRepository assistants, InviteRepository invites, LecturerRepository lecturers,
                            RefreshTokenRepository refreshTokens, RateLimiter rateLimiter, AuditService audit,
                            Clock clock, AnalyticsAccounts analytics) {
        this.analytics = analytics;
        this.assistants = assistants;
        this.invites = invites;
        this.lecturers = lecturers;
        this.refreshTokens = refreshTokens;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        this.clock = clock;
    }

    /** The lecturer's TAs and pending TA invites. */
    public AssistantList list(long lecturerId) {
        Instant now = clock.instant();
        List<InviteRow> pending = invites.pendingAssistantInvites(lecturerId, now);
        Map<Long, List<CourseRef>> inviteCourses = assistants.inviteCourses(pending.stream().map(InviteRow::id).toList());
        return new AssistantList(views(assistants.assistantsOf(lecturerId)), pending.stream()
                .map(r -> new AssistantInvite(String.valueOf(r.id()), r.email(),
                        inviteCourses.getOrDefault(r.id(), List.of()), r.createdAt().toString(),
                        r.expiresAt().toString()))
                .toList());
    }

    @Transactional
    public AssistantInviteCreated invite(long lecturerId, String rawEmail, List<String> courseIds) {
        rateLimiter.check(INVITE, "lecturer:" + lecturerId);
        Set<Long> courses = ownCourses(lecturerId, courseIds);
        String email = AuthService.normaliseEmail(rawEmail);
        if (lecturers.emailExists(email)) {
            throw ApiException.conflict("email_taken", "An account with this email already exists.");
        }
        Instant now = clock.instant();
        invites.revokePendingAssistantInvites(email, lecturerId, now);
        String token = Tokens.random();
        long id = invites.insert("TA", email, Tokens.sha256(token), lecturerId, now, now.plus(InviteService.TTL));
        invites.addCourses(id, List.copyOf(courses));
        audit.record(new Actor("LECTURER", String.valueOf(lecturerId)), "assistant.invite", "invite:" + id, null,
                Map.of("email", email, "courseIds", courses.stream().map(String::valueOf).toList()));
        InviteRow row = invites.findById(id).orElseThrow();
        return new AssistantInviteCreated(String.valueOf(id), email,
                assistants.inviteCourses(List.of(id)).getOrDefault(id, List.of()), row.createdAt().toString(),
                row.expiresAt().toString(), token);
    }

    @Transactional
    public void revokeInvite(long lecturerId, String inviteId) {
        InviteRow row = parse(inviteId).flatMap(invites::findById)
                .filter(r -> "TA".equals(r.kind()) && r.createdBy() == lecturerId)
                .orElseThrow(() -> ApiException.notFound("invite_not_found", "No such invite."));
        if (row.usedAt() != null) {
            throw ApiException.conflict("invite_used", "This invite has already been used.");
        }
        Instant now = clock.instant();
        if ("pending".equals(row.status(now))) {
            invites.revoke(row.id(), now);
            audit.record(new Actor("LECTURER", String.valueOf(lecturerId)), "assistant.invite_revoke",
                    "invite:" + row.id());
        }
    }

    @Transactional
    public Assistant setCourses(long lecturerId, String assistantId, List<String> courseIds) {
        AssistantRow ta = own(lecturerId, assistantId);
        Set<Long> courses = ownCourses(lecturerId, courseIds);
        assistants.setCourses(ta.id(), courses);
        audit.record(new Actor("LECTURER", String.valueOf(lecturerId)), "assistant.courses", "lecturer:" + ta.id(),
                null, Map.of("courseIds", courses.stream().map(String::valueOf).toList()));
        return views(List.of(ta)).getFirst();
    }

    /** B65: their lecturer lets a TA download attendance exports, or not. */
    @Transactional
    public Assistant setMayExport(long lecturerId, String assistantId, boolean mayExport) {
        AssistantRow ta = own(lecturerId, assistantId);
        assistants.setMayExport(ta.id(), mayExport);
        audit.record(new Actor("LECTURER", String.valueOf(lecturerId)), "assistant.export", "lecturer:" + ta.id(),
                null, Map.of("mayExport", mayExport));
        return views(List.of(assistants.find(ta.id()).orElseThrow())).getFirst();
    }

    /** The lecturer removes one of their own TAs. */
    @Transactional
    public void remove(long lecturerId, String assistantId) {
        disable(own(lecturerId, assistantId), new Actor("LECTURER", String.valueOf(lecturerId)));
    }

    public List<Assistant> all() {
        return views(assistants.all());
    }

    /** An admin removes any TA. */
    @Transactional
    public void adminRemove(long adminId, String assistantId) {
        AssistantRow ta = parse(assistantId).flatMap(assistants::find).orElseThrow(AssistantService::notFound);
        disable(ta, new Actor("ADMIN", String.valueOf(adminId)));
    }

    /** Disables the account, drops every course tick and ends every session. */
    private void disable(AssistantRow ta, Actor by) {
        Instant now = clock.instant();
        if (!lecturers.disableAssistant(ta.id(), now)) {
            throw notFound();
        }
        assistants.setCourses(ta.id(), List.of());
        int sessions = refreshTokens.revokeOwner(AuthService.OWNER_LECTURER, ta.id(), now);
        int events = analytics.forget(AuthService.OWNER_LECTURER, ta.id());   // B41: their usage events too
        audit.record(by, "assistant.remove", "lecturer:" + ta.id(), null,
                Map.of("lecturerId", String.valueOf(ta.lecturerId()), "signedOutSessions", sessions,
                        "usageEventsRemoved", events));
    }

    private AssistantRow own(long lecturerId, String assistantId) {
        return parse(assistantId).flatMap(assistants::find).filter(t -> t.lecturerId() == lecturerId)
                .orElseThrow(AssistantService::notFound);
    }

    /** Every id must be a course the lecturer teaches, else 404 {@code course_not_found} (no hint which). */
    private Set<Long> ownCourses(long lecturerId, List<String> courseIds) {
        Set<Long> out = new LinkedHashSet<>();
        for (String raw : courseIds) {
            Long id = parse(raw).orElse(null);
            if (id == null || !assistants.lecturerTeaches(lecturerId, id)) {
                throw ApiException.notFound("course_not_found", "No such course.");
            }
            out.add(id);
        }
        return out;
    }

    private List<Assistant> views(List<AssistantRow> rows) {
        Map<Long, List<CourseRef>> courses = assistants.courses(rows.stream().map(AssistantRow::id).toList());
        return rows.stream().map(r -> new Assistant(String.valueOf(r.id()), r.name(), r.email(),
                new Lecturer(String.valueOf(r.lecturerId()), r.lecturerName()),
                courses.getOrDefault(r.id(), List.of()), r.mayExport(), r.createdAt().toString())).toList();
    }

    private static java.util.Optional<Long> parse(String id) {
        try {
            return java.util.Optional.of(Long.parseLong(id));
        } catch (NumberFormatException | NullPointerException e) {
            return java.util.Optional.empty();
        }
    }

    private static ApiException notFound() {
        return ApiException.notFound("assistant_not_found", "No such assistant.");
    }
}
