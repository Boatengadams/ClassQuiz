package com.quiz.identity;

import com.quiz.analytics.AnalyticsAccounts;
import com.quiz.common.ApiException;
import com.quiz.common.AuditService;
import com.quiz.common.AuditService.Actor;
import com.quiz.common.Paging.Page;
import com.quiz.push.PushService;
import com.quiz.identity.PasskeyService.Passkey;
import com.quiz.identity.StudentDirectoryRepository.After;
import com.quiz.identity.StudentDirectoryRepository.Filters;
import com.quiz.identity.StudentDirectoryRepository.ListRow;
import com.quiz.identity.StudentDirectoryRepository.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * Admin view of student accounts: the directory (B44), the detail page, unlink, reset passkeys. The ref ID is never
 * returned. The account actions are confirmed with the admin's password before they are called (see
 * {@link AuthService#confirmPassword}).
 */
@Service
public class StudentAdminService {

    private PhoneChangeService phoneChanges;

    /** B61: set after construction. */
    @org.springframework.beans.factory.annotation.Autowired
    void setPhoneChanges(PhoneChangeService phoneChanges) {
        this.phoneChanges = phoneChanges;
    }

    public record StudentAccountStatus(String studentId, String indexNumber, List<String> names, List<String> courses,
                                       boolean refConflict, boolean linked, String linkedAt, boolean locked,
                                       int lockedAccounts, int failedAttempts24h, boolean alert, int passkeyCount,
                                       String consentAt, BigDecimal attendancePercent, String linkCodeExpiresAt) {
    }

    /** B47: a new link code, returned once. */
    public record LinkCode(String code, String expiresAt) {

        @Override
        public String toString() {
            return "LinkCode[code=***, expiresAt=" + expiresAt + "]";
        }
    }

    /** The list's query parameters (api/openapi.yaml searchStudentAccounts). */
    public record Search(String q, boolean refConflict, boolean locked, boolean alerts, String classId,
                         String courseId, String sort, String order) {
    }

    /** B44: the three account actions are confirmed with the admin's own password; the audit row says so. */
    static final String CONFIRMED_REASON = "confirmed with admin password";

    private final JdbcTemplate jdbc;
    private final StudentRepository students;
    private final PasskeyRepository passkeys;
    private final PasskeyCount passkeyCount;
    private final RefreshTokenRepository refreshTokens;
    private final AuditService audit;
    private final Clock clock;
    private final PushService push;
    private final StudentDirectoryRepository directory;
    private final LinkCodeRepository linkCodes;
    private final AnalyticsAccounts analytics;

    public StudentAdminService(JdbcTemplate jdbc, StudentRepository students, PasskeyRepository passkeys,
                               PasskeyCount passkeyCount, RefreshTokenRepository refreshTokens, AuditService audit,
                               Clock clock, PushService push, StudentDirectoryRepository directory,
                               LinkCodeRepository linkCodes, AnalyticsAccounts analytics) {
        this.analytics = analytics;
        this.linkCodes = linkCodes;
        this.push = push;
        this.directory = directory;
        this.jdbc = jdbc;
        this.students = students;
        this.passkeys = passkeys;
        this.passkeyCount = passkeyCount;
        this.refreshTokens = refreshTokens;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * Students matching every filter given (none: every student), sorted as asked with ties broken by index number,
     * keyset-paged. The cursor carries the sort and order it was made for.
     */
    public Page<StudentAccountStatus> search(Search q, int limit, String cursor) {
        boolean hasQuery = q.q() != null && !q.q().isBlank();
        if (hasQuery && q.q().strip().length() < 2) {
            throw ApiException.badRequest("validation_failed", "Search for at least 2 characters.");
        }
        Sort sort = sort(q.sort());
        boolean desc = desc(q.order());
        Instant now = clock.instant();
        Filters filters = new Filters(hasQuery ? escapeLike(q.q().strip()) : null, longId(q.classId(), "classId"),
                longId(q.courseId(), "courseId"), q.refConflict(), q.locked(), q.alerts(),
                now.minus(LinkService.ALERT_WINDOW));
        After after = decodeCursor(cursor, sort, desc);
        List<ListRow> rows = directory.list(filters, sort, desc, after, limit + 1, now);
        boolean more = rows.size() > limit;
        List<ListRow> page = more ? rows.subList(0, limit) : rows;
        List<StudentAccountStatus> items = page.stream()
                .map(r -> status(students.findById(r.studentId()).orElseThrow())).toList();
        return new Page<>(items, more ? encodeCursor(sort, desc, page.getLast()) : null);
    }

    /** B44: the detail page. The ref ID is never part of it. */
    public StudentDetail detail(long studentId) {
        StudentRepository.Student s = find(studentId);
        Instant now = clock.instant();
        List<StudentDetail.CourseAttendance> attendance = directory.attendance(s.id(), s.indexNumber(), now).stream()
                .map(c -> new StudentDetail.CourseAttendance(c.courseId(), c.courseCode(), c.courseTitle(), c.held(),
                        c.attended(), c.excused(), percent(c.attended(), c.held() - c.excused())))
                .toList();
        return new StudentDetail(status(s), directory.classes(s.indexNumber()), passkeys(studentId),
                directory.notificationDevices(s.id()), attendance, directory.recentCheckIns(s.id()),
                directory.quizResults(s.id()), directory.history(s.id()));
    }

    static BigDecimal percent(int attended, int counted) {
        return counted <= 0 ? null : BigDecimal.valueOf(attended * 100L)
                .divide(BigDecimal.valueOf(counted), 1, RoundingMode.HALF_UP);
    }

    private static Sort sort(String sort) {
        return switch (sort == null ? "index" : sort) {
            case "index" -> Sort.INDEX;
            case "name" -> Sort.NAME;
            case "attendance" -> Sort.ATTENDANCE;
            default -> throw ApiException.badRequest("validation_failed", "Sort by name, index or attendance.");
        };
    }

    private static boolean desc(String order) {
        return switch (order == null ? "asc" : order) {
            case "asc" -> false;
            case "desc" -> true;
            default -> throw ApiException.badRequest("validation_failed", "Order is asc or desc.");
        };
    }

    private static Long longId(String id, String field) {
        if (id == null || id.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(id.strip());
        } catch (NumberFormatException e) {
            throw new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST, "validation_failed",
                    "Some fields are invalid.", Map.of("fields", Map.of(field, "must be an id")));
        }
    }

    @Transactional
    public StudentAccountStatus unlink(long adminId, long studentId) {
        StudentRepository.Student student = find(studentId);
        Instant now = clock.instant();
        boolean wasLinked = student.linked();
        students.unlink(studentId);
        int removedPasskeys = passkeys.deleteAll(studentId);
        refreshTokens.revokeOwner(AuthService.OWNER_STUDENT, studentId, now);
        students.clearFailures(student.indexNumber());
        int removedCodes = linkCodes.deletePending(studentId);   // B47: an unlink also cancels a pending code
        int removedPush = push.deleteAllForStudent(studentId);   // B40 (Act 843): their devices get nothing more
        phoneChanges.closeOpen(studentId);   // B61: requests made under the old link end with it
        int removedEvents = analytics.forget(AuthService.OWNER_STUDENT, studentId);   // B41: and their usage events
        audit.record(new Actor("LECTURER", String.valueOf(adminId)), "student.unlink", "student:" + studentId,
                CONFIRMED_REASON, Map.of("indexNumber", student.indexNumber(), "wasLinked", wasLinked,
                        "passkeysRemoved", removedPasskeys, "pushSubscriptionsRemoved", removedPush,
                        "linkCodesCancelled", removedCodes, "usageEventsRemoved", removedEvents));
        return status(find(studentId));
    }

    @Transactional
    public StudentAccountStatus resetPasskeys(long adminId, long studentId) {
        StudentRepository.Student student = find(studentId);
        int removed = passkeys.deleteAll(studentId);
        refreshTokens.revokeOwner(AuthService.OWNER_STUDENT, studentId, clock.instant());
        int removedPush = push.deleteAllForStudent(studentId);
        // B61: open phone-change requests end here: the reset is the way back
        phoneChanges.closeOpen(studentId);
        audit.record(new Actor("LECTURER", String.valueOf(adminId)), "student.passkeys_reset",
                "student:" + studentId, CONFIRMED_REASON,
                Map.of("indexNumber", student.indexNumber(), "passkeysRemoved", removed,
                        "pushSubscriptionsRemoved", removedPush));
        return status(find(studentId));
    }

    /**
     * B47: a one-time code the student links their Google account with, instead of the ref. Replaces any pending
     * code. Only its hash is stored; the code is neither logged nor audited.
     */
    @Transactional
    public LinkCode issueLinkCode(long adminId, long studentId) {
        StudentRepository.Student student = find(studentId);
        String code = LinkCodes.generate();
        Instant expiresAt = clock.instant().plus(LinkCodes.TTL).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        linkCodes.replace(studentId, LinkCodes.hash(code), adminId, expiresAt);
        audit.record(new Actor("LECTURER", String.valueOf(adminId)), "student.link_code_issued",
                "student:" + studentId, CONFIRMED_REASON,
                Map.of("indexNumber", student.indexNumber(), "expiresAt", expiresAt.toString()));
        return new LinkCode(code, expiresAt.toString());
    }

    public List<Passkey> passkeys(long studentId) {
        find(studentId);
        return passkeys.forStudent(studentId).stream().map(p -> new Passkey(String.valueOf(p.id()), p.label(),
                p.createdAt().toString(), p.lastUsedAt() == null ? null : p.lastUsedAt().toString())).toList();
    }

    @Transactional
    public StudentAccountStatus removePasskey(long adminId, long studentId, long passkeyId) {
        StudentRepository.Student student = find(studentId);
        if (passkeys.delete(studentId, passkeyId) != 1) {
            throw ApiException.notFound("passkey_not_found", "No such passkey for this student.");
        }
        refreshTokens.revokeOwner(AuthService.OWNER_STUDENT, studentId, clock.instant());
        audit.record(new Actor("LECTURER", String.valueOf(adminId)), "passkey.remove", "passkey:" + passkeyId,
                CONFIRMED_REASON, Map.of("studentId", studentId, "indexNumber", student.indexNumber()));
        return status(find(studentId));
    }

    private StudentRepository.Student find(long studentId) {
        return students.findById(studentId)
                .orElseThrow(() -> ApiException.notFound("student_not_found", "No such student."));
    }

    StudentAccountStatus status(StudentRepository.Student s) {
        String index = s.indexNumber();
        List<String> names = jdbc.queryForList(
                "SELECT DISTINCT name FROM register_rows WHERE index_number = ? ORDER BY name", String.class, index);
        List<String> courses = jdbc.queryForList("""
                SELECT DISTINCT c.code FROM register_rows r JOIN courses c ON c.id = r.course_id
                WHERE r.index_number = ? ORDER BY c.code""", String.class, index);
        Integer refs = jdbc.queryForObject(
                "SELECT COUNT(DISTINCT LOWER(TRIM(ref_id))) FROM register_rows WHERE index_number = ?", Integer.class,
                index);
        int lockedAccounts = students.lockedAccounts(index, LinkService.LOCK_AFTER);
        int failed = students.failedAttemptsSince(index, clock.instant().minus(LinkService.ALERT_WINDOW));
        return new StudentAccountStatus(String.valueOf(s.id()), index, names, courses, refs != null && refs > 1,
                s.linked(), s.linkedAt() == null ? null : s.linkedAt().toString(), lockedAccounts > 0,
                lockedAccounts, failed, failed >= LinkService.ALERT_AFTER, passkeyCount.of(s.id()),
                s.consentAt() == null ? null : s.consentAt().toString(),
                directory.attendancePercent(s.id(), clock.instant()),
                linkCodes.pendingExpiry(s.id(), clock.instant()).map(Instant::toString).orElse(null));
    }

    private static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /** The cursor: sort, order, the last row's sort key and index, base64url. */
    private static String encodeCursor(Sort sort, boolean desc, ListRow last) {
        String text = sort.name() + "\n" + (desc ? "desc" : "asc") + "\n" + (last.key() == null ? "" : last.key())
                + "\n" + last.indexNumber();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static After decodeCursor(String cursor, Sort sort, boolean desc) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            if (cursor.length() > 600) {
                throw new IllegalArgumentException();
            }
            String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8)
                    .split("\n", -1);
            if (parts.length != 4 || !parts[0].equals(sort.name()) || !parts[1].equals(desc ? "desc" : "asc")
                    || parts[3].isEmpty() || parts[3].length() > 30) {
                throw new IllegalArgumentException();
            }
            if (sort == Sort.ATTENDANCE) {
                new BigDecimal(parts[2]);   // NumberFormatException is an IllegalArgumentException
            }
            return new After(sort == Sort.INDEX ? null : parts[2], parts[3]);
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("invalid_cursor", "That page link is no longer valid.");
        }
    }
}
