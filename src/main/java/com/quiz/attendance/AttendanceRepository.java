package com.quiz.attendance;

import com.quiz.attendance.AttendanceDtos.CheckIn;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** SQL for attendance records and check-in attempts. */
@Repository
public class AttendanceRepository {

    private final JdbcTemplate jdbc;

    public AttendanceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The account's linked index number, or empty when the student row is gone. */
    public Optional<String> linkedIndex(long studentId) {
        return jdbc.queryForList("SELECT index_number FROM students WHERE id = ? AND google_sub IS NOT NULL",
                String.class, studentId).stream().findFirst();
    }

    public boolean onRegister(long courseId, String indexNumber) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM register_rows "
                + "WHERE course_id = ? AND index_number = ?)", Boolean.class, courseId, indexNumber));
    }

    /** The student behind a register row of this course. */
    public Optional<Long> registerStudent(long courseId, String indexNumber) {
        return jdbc.queryForList("""
                SELECT s.id FROM register_rows r JOIN students s ON s.index_number = r.index_number
                WHERE r.course_id = ? AND r.index_number = ?""", Long.class, courseId, indexNumber)
                .stream().findFirst();
    }

    /** The register row of this course with exactly this index, and this session's record for it, if any. */
    public Optional<AttendanceDtos.RegisterLookup> registerLookup(long courseId, long sessionId, String indexNumber) {
        return jdbc.query("""
                SELECT r.name, r.index_number, s.id AS student_id, a.status, a.created_at
                FROM register_rows r
                LEFT JOIN students s ON s.index_number = r.index_number
                LEFT JOIN attendance a ON a.student_id = s.id AND a.lecture_session_id = ?
                WHERE r.course_id = ? AND r.index_number = ?""", (rs, n) -> {
            Timestamp at = rs.getTimestamp("created_at");
            long student = rs.getLong("student_id");
            return new AttendanceDtos.RegisterLookup(rs.wasNull() ? null : String.valueOf(student), rs.getString("name"),
                    rs.getString("index_number"), rs.getString("status"), at == null ? null : at.toInstant().toString());
        }, sessionId, courseId, indexNumber).stream().findFirst();
    }

    /** Students with a failed attempt in this session who aren't present (B15: a count, no positions). */
    public int refused(long sessionId) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM check_in_attempts a
                WHERE a.lecture_session_id = ? AND a.failures > 0
                  AND NOT EXISTS (SELECT 1 FROM attendance t WHERE t.lecture_session_id = a.lecture_session_id
                                  AND t.student_id = a.student_id AND t.status = 'present')""",
                Integer.class, sessionId);
        return n == null ? 0 : n;
    }

    public int failures(long sessionId, long studentId) {
        return jdbc.queryForList("SELECT failures FROM check_in_attempts WHERE lecture_session_id = ? "
                + "AND student_id = ?", Integer.class, sessionId, studentId).stream().findFirst().orElse(0);
    }

    /**
     * Takes one attempt if the student is under {@code max}, in one statement (parallel requests can't pass the
     * limit). Returns false when the limit is already reached.
     */
    public boolean takeAttempt(long sessionId, long studentId, int max) {
        jdbc.update("INSERT IGNORE INTO check_in_attempts (lecture_session_id, student_id, failures) VALUES (?, ?, 0)",
                sessionId, studentId);
        return jdbc.update("UPDATE check_in_attempts SET failures = failures + 1 "
                + "WHERE lecture_session_id = ? AND student_id = ? AND failures < ?", sessionId, studentId, max) == 1;
    }

    /** Gives back an attempt taken by {@link #takeAttempt} when it succeeded. */
    public void returnAttempt(long sessionId, long studentId) {
        jdbc.update("UPDATE check_in_attempts SET failures = failures - 1 "
                + "WHERE lecture_session_id = ? AND student_id = ? AND failures > 0", sessionId, studentId);
    }

    /**
     * One check-in, only while the session is still open (checked in the same statement, so a check-in racing a
     * close can't slip in through a cached session). Returns false when the session has closed. Throws
     * DuplicateKeyException when the student already has a record in this session.
     */
    public boolean insertCheckIn(long sessionId, long studentId, boolean inside, double accuracy, double lat,
                                 double lng, List<String> flags, Instant at) {
        return jdbc.update("""
                INSERT INTO attendance (lecture_session_id, student_id, status, source, inside_venue, accuracy_m,
                                        lat, lng, flags, created_at)
                SELECT id, ?, 'present', 'checkin', ?, ?, ?, ?, ?, ?
                FROM lecture_sessions WHERE id = ? AND closed_at IS NULL AND closes_at > ? AND opens_at <= ?""",
                studentId, inside, BigDecimal.valueOf(accuracy).setScale(1, RoundingMode.HALF_UP),
                round3(lat), round3(lng), String.join(",", flags), Timestamp.from(at),
                sessionId, Timestamp.from(at), Timestamp.from(at)) == 1;
    }

    /** Adds a flag to a student's check-in in a session (no-op if it is already there or there is no check-in). */
    public void addFlag(long sessionId, long studentId, String flag) {
        jdbc.update("""
                UPDATE attendance SET flags = CONCAT_WS(',', NULLIF(flags, ''), ?)
                WHERE lecture_session_id = ? AND student_id = ? AND source = 'checkin' AND NOT FIND_IN_SET(?, flags)""",
                flag, sessionId, studentId, flag);
    }

    /** A manual mark. Throws DuplicateKeyException when a record exists. */
    public void insertManual(long sessionId, long studentId, String status, String reason, long markedBy,
                             Instant at) {
        jdbc.update("""
                INSERT INTO attendance (lecture_session_id, student_id, status, source, created_at, reason,
                                        marked_by, marked_at)
                VALUES (?, ?, ?, 'manual', ?, ?, ?, ?)""",
                sessionId, studentId, status, Timestamp.from(at), reason, markedBy, Timestamp.from(at));
    }

    /** Overrides a record; returns its old status, or empty when there is none. */
    public Optional<String> override(long sessionId, long studentId, String status, String reason, long markedBy,
                                     Instant at) {
        Optional<String> old = jdbc.queryForList("SELECT status FROM attendance WHERE lecture_session_id = ? "
                + "AND student_id = ? FOR UPDATE", String.class, sessionId, studentId).stream().findFirst();
        old.ifPresent(o -> jdbc.update("""
                UPDATE attendance SET status = ?, source = 'manual', reason = ?, marked_by = ?, marked_at = ?
                WHERE lecture_session_id = ? AND student_id = ?""",
                status, reason, markedBy, Timestamp.from(at), sessionId, studentId));
        return old;
    }

    public Optional<Instant> checkedInAt(long sessionId, long studentId) {
        return jdbc.queryForList("SELECT created_at FROM attendance WHERE lecture_session_id = ? AND student_id = ?",
                Timestamp.class, sessionId, studentId).stream().findFirst().map(Timestamp::toInstant);
    }

    // ── what the lecturer sees ──

    private static final String VIEW_SELECT = """
            SELECT a.id, a.student_id, COALESCE(r.name, s.index_number) AS name, s.index_number, a.status, a.source,
                   a.created_at, a.accuracy_m, a.flags, a.reason, l.display_name AS marked_by, a.marked_at
            FROM attendance a
            JOIN lecture_sessions ls ON ls.id = a.lecture_session_id
            JOIN students s ON s.id = a.student_id
            LEFT JOIN register_rows r ON r.course_id = ls.course_id AND r.index_number = s.index_number
            LEFT JOIN lecturers l ON l.id = a.marked_by""";

    private static final RowMapper<CheckIn> VIEW = (rs, n) -> {
        BigDecimal accuracy = rs.getBigDecimal("accuracy_m");
        String flags = rs.getString("flags");
        Timestamp markedAt = rs.getTimestamp("marked_at");
        return new CheckIn(String.valueOf(rs.getLong("student_id")), rs.getString("name"),
                rs.getString("index_number"), rs.getString("status"), rs.getString("source"),
                rs.getTimestamp("created_at").toInstant().toString(),
                accuracy == null ? null : accuracy.doubleValue(),
                flags == null || flags.isEmpty() ? List.of() : Arrays.asList(flags.split(",")),
                rs.getString("reason"), rs.getString("marked_by"),
                markedAt == null ? null : markedAt.toInstant().toString());
    };

    public Optional<CheckIn> view(long sessionId, long studentId) {
        return jdbc.query(VIEW_SELECT + " WHERE a.lecture_session_id = ? AND a.student_id = ?", VIEW, sessionId,
                studentId).stream().findFirst();
    }

    /** Oldest first, keyset on the record id; the row id rides along for the cursor. */
    public List<Paged> page(long sessionId, boolean flaggedOnly, Long afterId, int limit) {
        String sql = VIEW_SELECT + " WHERE a.lecture_session_id = ?" + (flaggedOnly ? " AND a.flags <> ''" : "")
                + (afterId != null ? " AND a.id > ?" : "") + " ORDER BY a.id LIMIT ?";
        Object[] args = afterId != null ? new Object[]{sessionId, afterId, limit + 1}
                : new Object[]{sessionId, limit + 1};
        return jdbc.query(sql, (rs, n) -> new Paged(rs.getLong("id"), VIEW.mapRow(rs, n)), args);
    }

    /** Flagged records, newest first. */
    public List<CheckIn> flagged(long sessionId, int max) {
        return jdbc.query(VIEW_SELECT + " WHERE a.lecture_session_id = ? AND a.flags <> '' ORDER BY a.id DESC LIMIT ?",
                VIEW, sessionId, max);
    }

    public record Paged(long rowId, CheckIn checkIn) {
    }

    /** Whether the student has a check-in (present) in the lecture session that runs this quiz run. */
    public boolean checkedInToRun(long studentId, long runId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM attendance a JOIN lecture_sessions ls ON ls.id = a.lecture_session_id
                               WHERE ls.run_id = ? AND a.student_id = ? AND a.status = 'present')""",
                Boolean.class, runId, studentId));
    }

    private static BigDecimal round3(double value) {
        return BigDecimal.valueOf(value).setScale(3, RoundingMode.HALF_UP);
    }
}
