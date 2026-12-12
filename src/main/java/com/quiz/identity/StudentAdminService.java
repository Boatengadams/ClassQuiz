package com.quiz.identity;

import com.quiz.common.ApiException;
import com.quiz.common.AuditService;
import com.quiz.common.AuditService.Actor;
import com.quiz.common.Paging.Page;
import com.quiz.push.PushService;
import com.quiz.identity.PasskeyService.Passkey;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/** Admin view of student accounts: find cases to resolve, unlink, reset passkeys. The ref ID is never returned. */
@Service
public class StudentAdminService {

    public record StudentAccountStatus(String studentId, String indexNumber, List<String> names, List<String> courses,
                                       boolean refConflict, boolean linked, String linkedAt, boolean locked,
                                       int lockedAccounts, int failedAttempts24h, boolean alert, int passkeyCount,
                                       String consentAt) {
    }

    private final JdbcTemplate jdbc;
    private final StudentRepository students;
    private final PasskeyRepository passkeys;
    private final PasskeyCount passkeyCount;
    private final RefreshTokenRepository refreshTokens;
    private final AuditService audit;
    private final Clock clock;
    private final PushService push;

    public StudentAdminService(JdbcTemplate jdbc, StudentRepository students, PasskeyRepository passkeys,
                               PasskeyCount passkeyCount, RefreshTokenRepository refreshTokens, AuditService audit,
                               Clock clock, PushService push) {
        this.push = push;
        this.jdbc = jdbc;
        this.students = students;
        this.passkeys = passkeys;
        this.passkeyCount = passkeyCount;
        this.refreshTokens = refreshTokens;
        this.audit = audit;
        this.clock = clock;
    }

    /** Students matching every filter given, sorted by index number, keyset-paged on it. */
    public Page<StudentAccountStatus> search(String q, boolean refConflict, boolean locked, boolean alerts, int limit,
                                             String cursor) {
        boolean hasQuery = q != null && !q.isBlank();
        if (!hasQuery && !refConflict && !locked && !alerts) {
            throw ApiException.badRequest("filter_required", "Give a search or choose a filter.");
        }
        if (hasQuery && q.strip().length() < 2) {
            throw ApiException.badRequest("validation_failed", "Search for at least 2 characters.");
        }
        Instant since = clock.instant().minus(LinkService.ALERT_WINDOW);
        StringBuilder sql = new StringBuilder("SELECT s.index_number FROM students s WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        String after = decodeCursor(cursor);
        if (after != null) {
            sql.append(" AND s.index_number > ?");
            args.add(after);
        }
        if (hasQuery) {
            String like = escapeLike(q.strip());
            sql.append(" AND (s.index_number LIKE ? OR s.display_name LIKE ? OR EXISTS (SELECT 1 FROM register_rows r "
                    + "WHERE r.index_number = s.index_number AND r.name LIKE ?))");
            args.add(like + "%");
            args.add("%" + like + "%");
            args.add("%" + like + "%");
        }
        if (refConflict) {
            sql.append(" AND (SELECT COUNT(DISTINCT LOWER(TRIM(r.ref_id))) FROM register_rows r "
                    + "WHERE r.index_number = s.index_number) > 1");
        }
        if (locked) {
            sql.append(" AND EXISTS (SELECT 1 FROM link_failures f WHERE f.index_number = s.index_number "
                    + "AND f.failures >= ?)");
            args.add(LinkService.LOCK_AFTER);
        }
        if (alerts) {
            sql.append(" AND (SELECT COUNT(*) FROM link_attempts a WHERE a.index_number = s.index_number "
                    + "AND a.created_at > ?) >= ?");
            args.add(Timestamp.from(since));
            args.add(LinkService.ALERT_AFTER);
        }
        sql.append(" ORDER BY s.index_number LIMIT ?");
        args.add(limit + 1);
        List<String> indexes = jdbc.queryForList(sql.toString(), String.class, args.toArray());
        boolean more = indexes.size() > limit;
        List<String> pageIndexes = more ? indexes.subList(0, limit) : indexes;
        List<StudentAccountStatus> items = pageIndexes.stream()
                .map(i -> status(students.findByIndex(i).orElseThrow())).toList();
        return new Page<>(items, more ? encodeCursor(pageIndexes.getLast()) : null);
    }

    @Transactional
    public StudentAccountStatus unlink(long adminId, long studentId, String reason) {
        StudentRepository.Student student = find(studentId);
        Instant now = clock.instant();
        boolean wasLinked = student.linked();
        students.unlink(studentId);
        int removedPasskeys = passkeys.deleteAll(studentId);
        refreshTokens.revokeOwner(AuthService.OWNER_STUDENT, studentId, now);
        students.clearFailures(student.indexNumber());
        int removedPush = push.deleteAllForStudent(studentId);   // B40 (Act 843): their devices get nothing more
        audit.record(new Actor("LECTURER", String.valueOf(adminId)), "student.unlink", "student:" + studentId,
                reason.strip(), Map.of("indexNumber", student.indexNumber(), "wasLinked", wasLinked,
                        "passkeysRemoved", removedPasskeys, "pushSubscriptionsRemoved", removedPush));
        return status(find(studentId));
    }

    @Transactional
    public StudentAccountStatus resetPasskeys(long adminId, long studentId, String reason) {
        StudentRepository.Student student = find(studentId);
        int removed = passkeys.deleteAll(studentId);
        refreshTokens.revokeOwner(AuthService.OWNER_STUDENT, studentId, clock.instant());
        int removedPush = push.deleteAllForStudent(studentId);
        audit.record(new Actor("LECTURER", String.valueOf(adminId)), "student.passkeys_reset",
                "student:" + studentId, reason.strip(),
                Map.of("indexNumber", student.indexNumber(), "passkeysRemoved", removed,
                        "pushSubscriptionsRemoved", removedPush));
        return status(find(studentId));
    }

    public List<Passkey> passkeys(long studentId) {
        find(studentId);
        return passkeys.forStudent(studentId).stream().map(p -> new Passkey(String.valueOf(p.id()), p.label(),
                p.createdAt().toString(), p.lastUsedAt() == null ? null : p.lastUsedAt().toString())).toList();
    }

    @Transactional
    public StudentAccountStatus removePasskey(long adminId, long studentId, long passkeyId, String reason) {
        StudentRepository.Student student = find(studentId);
        if (passkeys.delete(studentId, passkeyId) != 1) {
            throw ApiException.notFound("passkey_not_found", "No such passkey for this student.");
        }
        refreshTokens.revokeOwner(AuthService.OWNER_STUDENT, studentId, clock.instant());
        audit.record(new Actor("LECTURER", String.valueOf(adminId)), "passkey.remove", "passkey:" + passkeyId,
                reason.strip(), Map.of("studentId", studentId, "indexNumber", student.indexNumber()));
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
                s.consentAt() == null ? null : s.consentAt().toString());
    }

    private static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static String encodeCursor(String index) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(index.getBytes(StandardCharsets.UTF_8));
    }

    private static String decodeCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            String index = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            if (index.isEmpty() || index.length() > 30) {
                throw new IllegalArgumentException();
            }
            return index;
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("invalid_cursor", "That page link is no longer valid.");
        }
    }
}
