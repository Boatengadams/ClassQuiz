package com.quiz.attendance;

import com.quiz.venue.VenueDtos.Venue;

import com.quiz.attendance.AttendanceDtos.CheckInVenue;

import com.quiz.attendance.AttendanceDtos.AttendanceOverride;
import com.quiz.attendance.AttendanceDtos.CheckIn;
import com.quiz.attendance.AttendanceDtos.CheckInRequest;
import com.quiz.attendance.AttendanceDtos.CheckInResult;
import com.quiz.attendance.AttendanceDtos.ManualAttendanceRequest;
import com.quiz.attendance.AttendanceDtos.RegisterLookup;
import com.quiz.attendance.LectureSessionRepository.SessionRow;
import org.springframework.security.oauth2.jwt.Jwt;
import com.quiz.common.ApiException;
import com.quiz.identity.RefreshTokenRepository;
import com.quiz.common.AuditService;
import com.quiz.common.AuditService.Actor;
import com.quiz.common.Paging;
import com.quiz.common.Paging.Page;
import com.quiz.common.RateLimiter;
import com.quiz.common.RateLimiter.Limit;
import com.quiz.venue.VenueService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Check-in (the checks in AGENTS.md order) and manual attendance. */
@Service
public class CheckInService {

    private final RefreshTokenRepository refreshTokens;
    private com.quiz.common.AppSettings settings;

    /** B63: the admin's limits (defaults are the constants below). */
    @org.springframework.beans.factory.annotation.Autowired
    void setSettings(com.quiz.common.AppSettings settings) {
        this.settings = settings;
    }

    private int setting(com.quiz.common.AppSettings.Setting s, int fallback) {
        return settings == null ? fallback : settings.get(s);
    }

    private int maxFailures() {
        return setting(com.quiz.common.AppSettings.Setting.CHECKIN_MAX_FAILURES, MAX_FAILURES);
    }

    static final int MAX_FAILURES = 5;
    static final double MAX_ACCURACY_M = 50;
    static final double FLAG_ACCURACY_M = 30;
    /** Below this, or a whole number up to {@link #ROUND_ACCURACY_M}, a phone's accuracy looks made up. */
    static final double MIN_REAL_ACCURACY_M = 3;
    static final double ROUND_ACCURACY_M = 5;
    static final Duration LAST_MINUTE = Duration.ofMinutes(1);
    /** Per student, across sessions: enough for retries, not for guessing codes. */
    static final Limit CHECKIN = new Limit("checkin", 20, Duration.ofMinutes(10));
    /** Per lecturer or admin: a lecturer typing index numbers at the door, not a way to scan the register. */
    static final Limit REGISTER_LOOKUP = new Limit("register-lookup", 120, Duration.ofMinutes(10));

    private final LectureSessionService sessions;
    private final AttendanceRepository attendance;
    private final VenueService venues;
    private final CampusNetwork campus;
    private final SamePoints samePoints;
    private final RateLimiter limiter;
    private final AuditService audit;
    private final Clock clock;

    public CheckInService(LectureSessionService sessions, AttendanceRepository attendance, VenueService venues,
                          CampusNetwork campus, SamePoints samePoints, RateLimiter limiter, AuditService audit,
                          Clock clock, RefreshTokenRepository refreshTokens) {
        this.refreshTokens = refreshTokens;
        this.sessions = sessions;
        this.attendance = attendance;
        this.venues = venues;
        this.campus = campus;
        this.samePoints = samePoints;
        this.limiter = limiter;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * The room of the open lecture with this code, for the student's map (B15). The same code checks as check-in,
     * but never an attempt and nothing stored: the server still decides inside/outside at check-in.
     */
    public CheckInVenue venue(Who caller, String rawCode) {
        SessionRow session = openForStudent(caller, rawCode);
        Venue room = venues.get(session.venueId());
        return new CheckInVenue(room.name(), room.area(), room.marginM());
    }

    /**
     * B57: the open lecture behind a correct code, for its locked quiz bundles: the room lookup's checks (a
     * student with a passkey, on the course's register; never an attempt, and the same rate limit).
     */
    public SessionRow bundleSession(Jwt jwt, String rawCode) {
        return openForStudent(Who.of(jwt), rawCode);
    }

    /** The checks the room lookup and the bundles share: never an attempt, nothing stored. */
    private SessionRow openForStudent(Who caller, String rawCode) {
        if (!caller.student()) {
            throw ApiException.forbidden("forbidden", "Only students check in.");
        }
        if (!caller.passkeyVerified()) {
            throw ApiException.forbidden("passkey_required", "Sign in with your passkey to check in.");
        }
        String code = rawCode == null ? "" : rawCode.trim().toUpperCase(Locale.ROOT);
        if (code.length() != 6) {
            throw ApiException.badRequest("validation_failed", "The lecture code has 6 characters.");
        }
        // the same bucket as check-in, so looking up rooms never adds to a student's code guesses
        limiter.check(CHECKIN, String.valueOf(caller.id()));
        SessionRow session = sessions.openByCode(code).orElse(null);
        if (session == null) {
            // B55: never an attempt here (looking up the room isn't checking in)
            if (sessions.expiredRotating(code).isPresent()) {
                throw ApiException.conflict("code_expired", "That code has changed. Type the code on the screen now.");
            }
            throw sessions.recentlyEnded(code).isPresent()
                    ? ApiException.conflict("session_closed", "Check-in for this lecture has closed.")
                    : ApiException.notFound("unknown_code", "No open lecture has this code. Check the code.");
        }
        String linked = attendance.linkedIndex(caller.id())
                .orElseThrow(() -> ApiException.unauthorized("unauthenticated", "Please sign in."));
        if (!attendance.onRegister(session.courseId(), linked)) {
            throw ApiException.forbidden("not_enrolled", "You aren't on this course's register. Ask your lecturer.");
        }
        return session;
    }

    /** Not transactional: a failed attempt is counted even though the check-in is refused. */
    public CheckInResult checkIn(Who caller, CheckInRequest req, String ip) {
        // 1. a student signed in on a passkey-verified device
        if (!caller.student()) {
            throw ApiException.forbidden("forbidden", "Only students check in.");
        }
        if (!caller.passkeyVerified()) {
            throw ApiException.forbidden("passkey_required", "Sign in with your passkey to check in.");
        }
        // B52: the sign-in this token came from must still be live (one phone per student), not just the token
        if (caller.family() != null
                && !refreshTokens.familyLive("STUDENT", caller.id(), caller.family(), clock.instant())) {
            throw ApiException.forbidden("session_ended", "You were signed out on this phone. Sign in again.");
        }
        limiter.check(CHECKIN, String.valueOf(caller.id()));

        // 2. an open session with this code
        String code = req.code().trim().toUpperCase(Locale.ROOT);
        SessionRow session = sessions.openByCode(code).orElse(null);
        if (session == null) {
            // B55: a rotating code that has already changed twice counts as a failed attempt on that lecture
            SessionRow expired = sessions.expiredRotating(code).orElse(null);
            if (expired != null) {
                attendance.takeAttempt(expired.id(), caller.id(), maxFailures());
                throw ApiException.conflict("code_expired",
                        "That code has changed. Type the code on the screen now.");
            }
            throw sessions.recentlyEnded(code).isPresent()
                    ? ApiException.conflict("session_closed", "Check-in for this lecture has closed.")
                    : ApiException.notFound("unknown_code", "No open lecture has this code. Check the code.");
        }
        long sessionId = session.id();
        long studentId = caller.id();

        // 3. the linked index, on this course's register
        String linked = attendance.linkedIndex(studentId)
                .orElseThrow(() -> ApiException.unauthorized("unauthenticated", "Please sign in."));
        String index = req.indexNumber().trim();
        if (!index.equalsIgnoreCase(linked)) {
            attendance.takeAttempt(sessionId, studentId, maxFailures());
            throw ApiException.forbidden("index_mismatch", "This isn't the index number linked to your account.");
        }
        if (!attendance.onRegister(session.courseId(), linked)) {
            attendance.takeAttempt(sessionId, studentId, maxFailures());
            throw ApiException.forbidden("not_enrolled", "You aren't on this course's register. Ask your lecturer.");
        }

        // 4. under the attempt limit
        // 4. under the attempt limit: take an attempt now (atomically), give it back if the check-in succeeds
        if (!attendance.takeAttempt(sessionId, studentId, maxFailures())) {
            throw tooManyAttempts();
        }

        // 5. GPS accuracy
        double maxAccuracy = setting(com.quiz.common.AppSettings.Setting.CHECKIN_MAX_ACCURACY_M, (int) MAX_ACCURACY_M);
        if (req.accuracy() > maxAccuracy) {
            int left = attemptsLeft(sessionId, studentId);
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("accuracy", req.accuracy());
            details.put("maxAccuracy", (int) maxAccuracy);
            details.put("attemptsLeft", left);
            throw new ApiException(HttpStatus.valueOf(422), "gps_accuracy_too_low",
                    "Your location isn't accurate enough. Move near a window or outside and try again.", details);
        }

        // 6. inside the venue
        // inside the outline, or within its margin (accepted, flagged near_edge below)
        String place = venues.place(session.venueId(), req.lat(), req.lng()).result();
        if ("outside".equals(place)) {
            int left = attemptsLeft(sessionId, studentId);
            throw new ApiException(HttpStatus.valueOf(422), "outside_venue",
                    "You don't seem to be in the lecture venue.", Map.of("attemptsLeft", left));
        }

        Instant now = clock.instant();
        List<String> flags = new ArrayList<>();
        if (!campus.contains(ip)) {
            flags.add("off_campus_ip");
        }
        if (req.accuracy() > setting(com.quiz.common.AppSettings.Setting.CHECKIN_FLAG_ACCURACY_M, (int) FLAG_ACCURACY_M)) {
            flags.add("low_accuracy");
        }
        if (!now.isBefore(session.closesAt().minusSeconds(
                setting(com.quiz.common.AppSettings.Setting.CHECKIN_LAST_MINUTE_S, (int) LAST_MINUTE.toSeconds())))) {
            flags.add("last_minute");
        }
        if (suspiciousAccuracy(req.accuracy())) {
            flags.add("suspicious_accuracy");
        }
        if ("margin".equals(place)) {
            flags.add("near_edge");
        }
        // raw values, before rounding; held in memory only (SamePoints), never stored
        Long sameAs = samePoints.record(sessionId, studentId, req.lat(), req.lng()).orElse(null);
        if (sameAs != null) {
            flags.add("same_coordinates");
        }
        boolean stored;
        try {
            stored = attendance.insertCheckIn(sessionId, studentId, true, req.accuracy(), req.lat(), req.lng(),
                    flags, now);
        } catch (DuplicateKeyException e) {
            attendance.returnAttempt(sessionId, studentId);
            Instant at = attendance.checkedInAt(sessionId, studentId).orElse(now);
            throw new ApiException(HttpStatus.CONFLICT, "already_checked_in", "You're already checked in.",
                    Map.of("checkedInAt", at.toString()));
        }
        attendance.returnAttempt(sessionId, studentId);
        if (!stored) {
            throw ApiException.conflict("session_closed", "Check-in for this lecture has closed.");
        }
        if (sameAs != null) {
            // both check-ins at the identical point are flagged
            attendance.addFlag(sessionId, sameAs, "same_coordinates");
        }
        return new CheckInResult(String.valueOf(sessionId), session.courseCode(), session.courseTitle(),
                now.toString(), session.runId() == null ? null : String.valueOf(session.runId()));
    }

    /** Accuracy under 3 m, or an exact whole number of 5 m or less: flagged, never refused. */
    static boolean suspiciousAccuracy(double accuracy) {
        return accuracy < MIN_REAL_ACCURACY_M || (accuracy <= ROUND_ACCURACY_M && accuracy == Math.rint(accuracy));
    }

    private int attemptsLeft(long sessionId, long studentId) {
        return Math.max(0, maxFailures() - attendance.failures(sessionId, studentId));
    }

    private static ApiException tooManyAttempts() {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too_many_attempts",
                "Too many failed check-ins for this lecture. Ask your lecturer to mark you.");
    }

    public Page<CheckIn> list(Who caller, String lectureSessionId, boolean flagged, int limit, String cursor) {
        SessionRow session = sessions.managed(caller, lectureSessionId);
        Long after = Paging.decode(cursor);
        List<AttendanceRepository.Paged> rows = attendance.page(session.id(), flagged, after, limit);
        Page<AttendanceRepository.Paged> page = Paging.page(rows, limit, AttendanceRepository.Paged::rowId);
        return new Page<>(page.items().stream().map(AttendanceRepository.Paged::checkIn).toList(), page.nextCursor());
    }

    public RegisterLookup lookUpRegisterStudent(Who caller, String lectureSessionId, String indexNumber) {
        SessionRow session = sessions.managed(caller, lectureSessionId);
        limiter.check(REGISTER_LOOKUP, caller.type() + ":" + caller.id());
        String index = IndexNumbers.canonical(indexNumber);
        return attendance.registerLookup(session.courseId(), session.id(), index)
                .orElseThrow(() -> ApiException.notFound("not_enrolled", "No one with that index number is on this "
                        + "course's register."));
    }

    @Transactional
    public CheckIn markManually(Who caller, String lectureSessionId, ManualAttendanceRequest req) {
        SessionRow session = sessions.managed(caller, lectureSessionId);
        String index = req.indexNumber().trim();
        long studentId = attendance.registerStudent(session.courseId(), index)
                .orElseThrow(() -> ApiException.notFound("not_enrolled", "No one with that index number is on this "
                        + "course's register."));
        Instant now = clock.instant();
        String reason = req.reason().strip();
        try {
            attendance.insertManual(session.id(), studentId, req.status(), reason, caller.id(), now);
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("already_checked_in", "This student already has a record. Change it instead.");
        }
        audit.record(actor(caller), "attendance.manual", "lecture_session:" + session.id(), reason,
                Map.of("studentId", studentId, "status", req.status()));
        return attendance.view(session.id(), studentId).orElseThrow();
    }

    @Transactional
    public CheckIn override(Who caller, String lectureSessionId, String studentId, AttendanceOverride req) {
        SessionRow session = sessions.managed(caller, lectureSessionId);
        long student = LectureSessionService.id(studentId, "attendance_not_found", "No record for this student.");
        String reason = req.reason().strip();
        String old = attendance.override(session.id(), student, req.status(), reason, caller.id(), clock.instant())
                .orElseThrow(() -> ApiException.notFound("attendance_not_found",
                        "This student has no record yet. Mark them instead."));
        audit.record(actor(caller), "attendance.override", "lecture_session:" + session.id(), reason,
                Map.of("studentId", student, "oldStatus", old, "newStatus", req.status()));
        return attendance.view(session.id(), student).orElseThrow();
    }

    private static Actor actor(Who caller) {
        return new Actor("LECTURER", String.valueOf(caller.id()));
    }
}
