package com.quiz.attendance;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.quiz.attendance.AttendanceDtos.LectureSession;
import com.quiz.attendance.AttendanceDtos.OpenLectureSessionRequest;
import com.quiz.attendance.LectureQuizzes.QuizRef;
import com.quiz.attendance.LectureSessionRepository.SessionRow;
import com.quiz.common.ApiException;
import com.quiz.common.AuditService;
import com.quiz.common.AuditService.Actor;
import com.quiz.common.Paging;
import com.quiz.common.Paging.Page;
import com.quiz.course.CourseAccess;
import com.quiz.push.PushNotifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Lecture sessions: one short code per lecture, open for a window, for the course's lecturer or an admin. */
@Service
public class LectureSessionService {

    static final String CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    static final int DEFAULT_WINDOW_MINUTES = 10;
    /** B55: new lectures rotate their code this often unless the lecturer picks another interval or a fixed code. */
    static final int DEFAULT_ROTATE_SECONDS = 60;
    /** A code that closed this recently answers {@code session_closed} rather than {@code unknown_code}. */
    static final Duration CLOSED_MEMORY = Duration.ofHours(12);

    private final LectureSessionRepository sessions;
    private final LectureQuizzes quizzes;
    private final AuditService audit;
    private final Clock clock;
    private final CourseAccess access;
    private final PushNotifier push;
    private final SecureRandom random = new SecureRandom();

    /** Open sessions by code: every check-in looks its code up. Short-lived, and cleared on close. */
    private final Cache<String, Optional<SessionRow>> openByCode = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(15))
            .maximumSize(10_000)
            .build();

    private com.quiz.common.AppSettings settings;

    /** B63: the admin's defaults for the window and the code interval. */
    @org.springframework.beans.factory.annotation.Autowired
    void setSettings(com.quiz.common.AppSettings settings) {
        this.settings = settings;
    }

    /** B55: the open rotating lectures, re-read every few seconds (every check-in compares against them). */
    private final Cache<String, List<SessionRow>> rotating = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(5))
            .maximumSize(1)
            .build();

    public LectureSessionService(LectureSessionRepository sessions, LectureQuizzes quizzes, AuditService audit,
                                 Clock clock, CourseAccess access, PushNotifier push) {
        this.access = access;
        this.push = push;
        this.sessions = sessions;
        this.quizzes = quizzes;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public LectureSession open(Who caller, OpenLectureSessionRequest req) {
        long courseId = id(req.courseId(), "course_not_found", "No such course.");
        long venueId = id(req.venueId(), "venue_not_found", "No such venue.");
        if (!sessions.lockCourse(courseId) || !caller.staff()
                || !access.canManage(caller.admin(), caller.id(), courseId)) {
            throw ApiException.notFound("course_not_found", "No such course.");
        }
        if (!sessions.venueExists(venueId)) {
            throw ApiException.notFound("venue_not_found", "No such venue.");
        }
        QuizRef quiz = req.quizId() == null || req.quizId().isBlank() ? null
                : quizzes.prepare(courseId, id(req.quizId(), "quiz_not_found", "No such quiz."), caller.admin(),
                        caller.id());
        Instant now = clock.instant();
        if (sessions.courseHasOpenSession(courseId, now)) {
            throw ApiException.conflict("session_already_open",
                    "This course already has an open lecture session. Close it first.");
        }
        int minutes = req.windowMinutes() != null ? req.windowMinutes() : settings == null ? DEFAULT_WINDOW_MINUTES
                : settings.get(com.quiz.common.AppSettings.Setting.LECTURE_DEFAULT_WINDOW_MIN);
        String code = newCode(now);
        // B55: rotating by default; the stored code is then only an internal name and never accepted
        boolean fixed = Boolean.TRUE.equals(req.fixedCode());
        int defaultRotate = settings == null ? DEFAULT_ROTATE_SECONDS
                : settings.get(com.quiz.common.AppSettings.Setting.CODE_DEFAULT_ROTATE_S);
        Integer rotate = fixed ? null : req.codeRotateSeconds() == null ? defaultRotate : req.codeRotateSeconds();
        String secret = fixed ? null : com.quiz.common.Tokens.random();
        long id = sessions.insert(courseId, venueId, quiz == null ? null : quiz.id(), code, caller.id(), now,
                now.plus(Duration.ofMinutes(minutes)), rotate, secret);
        rotating.invalidateAll();
        if (quiz != null) {
            sessions.setRun(id, quizzes.startRun(id, quiz));
        }
        openByCode.invalidate(code);
        audit.record(new Actor("LECTURER", String.valueOf(caller.id())), "lecture_session.open",
                "lecture_session:" + id, null, Map.of("courseId", courseId, "venueId", venueId, "windowMinutes", minutes,
                        "codeRotateSeconds", rotate == null ? "fixed" : rotate));
        push.checkInOpened(id);   // B40: sent after this transaction commits
        return view(id);
    }

    private String newCode(Instant now) {
        for (int attempt = 0; attempt < 20; attempt++) {
            StringBuilder code = new StringBuilder(6);
            for (int i = 0; i < 6; i++) {
                code.append(CODE_ALPHABET.charAt(random.nextInt(CODE_ALPHABET.length())));
            }
            if (!sessions.codeInUse(code.toString(), now)) {
                return code.toString();
            }
        }
        throw new IllegalStateException("no free lecture code after 20 tries");
    }

    public LectureSession get(Who caller, String lectureSessionId) {
        return view(managed(caller, lectureSessionId).id());
    }

    @Transactional
    public LectureSession close(Who caller, String lectureSessionId) {
        SessionRow row = managed(caller, lectureSessionId);
        sessions.close(row.id(), clock.instant());
        openByCode.invalidate(row.code());
        rotating.invalidateAll();
        return view(row.id());
    }

    public Page<LectureSession> list(Who caller, String courseId, String status, String from, String to, int limit,
                                     String cursor) {
        Long before = Paging.decode(cursor);
        Long course = courseId == null || courseId.isBlank() ? null : id(courseId, "course_not_found", "No such course.");
        Instant fromAt = date(from, 0);
        Instant toAt = date(to, 1);
        return Paging.page(sessions.page(caller.admin() ? null : caller.id(), course, status, fromAt, toAt, before,
                limit, clock.instant(), this::quizTitle), limit, s -> Long.parseLong(s.id()));
    }

    /** The session if the caller is its course's lecturer or an admin; else 404 (no hint that it exists). */
    SessionRow managed(Who caller, String lectureSessionId) {
        long id = id(lectureSessionId, "lecture_session_not_found", "No such lecture session.");
        SessionRow row = sessions.find(id).orElseThrow(LectureSessionService::notFound);
        if (!canManage(caller, row)) {
            throw notFound();
        }
        return row;
    }

    /** An admin, or one of the session's course's lecturers (B14). */
    boolean canManage(Who caller, SessionRow row) {
        return caller.staff() && access.canManage(caller.admin(), caller.id(), row.courseId());
    }

    Optional<SessionRow> find(long id) {
        return sessions.find(id);
    }

    /**
     * The open session for a check-in code, from the cache: a fixed code as stored, or (B55) a rotating lecture's
     * code of this interval or the one just before it. A rotating lecture's stored code is never accepted.
     */
    Optional<SessionRow> openByCode(String code) {
        Instant now = clock.instant();
        Optional<SessionRow> row = openByCode.get(code, c -> sessions.openByCode(c, now))
                .filter(r -> !r.rotates() && r.openAt(now));
        if (row.isPresent()) {
            return row;
        }
        return openRotating(now).stream()
                .filter(r -> r.openAt(now) && RotatingCodes.accepts(r.codeSecret(), r.opensAt(), r.rotateSeconds(), now, code))
                .findFirst();
    }

    /** B55: the open rotating lecture whose code this was a few intervals ago (it has since changed twice). */
    Optional<SessionRow> expiredRotating(String code) {
        Instant now = clock.instant();
        return openRotating(now).stream()
                .filter(r -> r.openAt(now) && RotatingCodes.expired(r.codeSecret(), r.opensAt(), r.rotateSeconds(), now, code))
                .findFirst();
    }

    private List<SessionRow> openRotating(Instant now) {
        return rotating.get("open", k -> sessions.openRotating(now));
    }

    /**
     * A session with this code whose check-in ended in the last 12 hours: a fixed code as stored, or (B55) one of the
     * last codes a rotating lecture showed before it closed.
     */
    Optional<SessionRow> recentlyEnded(String code) {
        Instant now = clock.instant();
        Instant since = now.minus(CLOSED_MEMORY);
        Optional<SessionRow> fixed = sessions.endedByCodeSince(code, since).filter(r -> !r.rotates());
        if (fixed.isPresent()) {
            return fixed;
        }
        return sessions.endedRotatingSince(since, now).stream()
                .filter(r -> RotatingCodes.accepts(r.codeSecret(), r.opensAt(), r.rotateSeconds(), r.endsAt(), code))
                .findFirst();
    }

    LectureSession view(long id) {
        return sessions.view(id, clock.instant(), this::quizTitle).orElseThrow(LectureSessionService::notFound);
    }

    private String quizTitle(long quizId) {
        return quizzes.title(quizId);
    }

    private static Instant date(String value, int plusDays) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value).plusDays(plusDays).atStartOfDay().toInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest("validation_failed", "Dates use the form 2026-12-05.");
        }
    }

    static long id(String value, String code, String message) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException | NullPointerException e) {
            throw ApiException.notFound(code, message);
        }
    }

    static ApiException notFound() {
        return ApiException.notFound("lecture_session_not_found", "No such lecture session.");
    }
}
