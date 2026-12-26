package com.quiz.identity;

import com.quiz.course.CourseAccess;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** B61: SQL for phone-change requests. */
@Repository
public class PhoneChangeRepository {

    public record Row(long id, long studentId, String studentName, String indexNumber, String reason, String note,
                      String deviceHash, String status, Instant createdAt, Long decidedById, String decidedBy,
                      Instant decidedAt, String decisionReason, Instant approvedUntil, Instant consumedAt) {
    }

    private static final String SELECT = """
            SELECT p.id, p.student_id, COALESCE(s.display_name, s.index_number) AS student_name, s.index_number,
                   p.reason, p.note, p.device_hash, p.status, p.created_at, p.decided_by,
                   l.display_name AS decided_by_name, p.decided_at, p.decision_reason, p.approved_until, p.consumed_at
            FROM phone_change_requests p
            JOIN students s ON s.id = p.student_id
            LEFT JOIN lecturers l ON l.id = p.decided_by""";

    private static final RowMapper<Row> ROW = (rs, n) -> new Row(rs.getLong("id"), rs.getLong("student_id"),
            rs.getString("student_name"), rs.getString("index_number"), rs.getString("reason"), rs.getString("note"),
            rs.getString("device_hash"), rs.getString("status"), rs.getTimestamp("created_at").toInstant(),
            rs.getObject("decided_by", Long.class), rs.getString("decided_by_name"), instant(rs.getTimestamp("decided_at")),
            rs.getString("decision_reason"), instant(rs.getTimestamp("approved_until")),
            instant(rs.getTimestamp("consumed_at")));

    private final JdbcTemplate jdbc;

    public PhoneChangeRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long insert(long studentId, String reason, String note, String deviceHash, Instant at) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("INSERT INTO phone_change_requests (student_id, reason, note, "
                    + "device_hash, created_at) VALUES (?, ?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, studentId);
            ps.setString(2, reason);
            ps.setString(3, note);
            ps.setString(4, deviceHash);
            ps.setTimestamp(5, Timestamp.from(at));
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    public Optional<Row> find(long id) {
        return jdbc.query(SELECT + " WHERE p.id = ?", ROW, id).stream().findFirst();
    }

    public Optional<Row> latest(long studentId) {
        return jdbc.query(SELECT + " WHERE p.student_id = ? ORDER BY p.id DESC LIMIT 1", ROW, studentId).stream()
                .findFirst();
    }

    public boolean hasPending(long studentId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM phone_change_requests "
                + "WHERE student_id = ? AND status = 'pending')", Boolean.class, studentId));
    }

    /** {@code staffId} null for an admin (every request); else students on the registers of courses they teach. */
    public List<Row> list(Long staffId, String status) {
        StringBuilder sql = new StringBuilder(SELECT).append(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (staffId != null) {
            // a register row the approver might have added after the request gives no authority over it
            sql.append(" AND EXISTS (SELECT 1 FROM register_rows r WHERE r.index_number = s.index_number "
                    + "AND r.created_at < p.created_at AND ").append(CourseAccess.teachesClause("r.course_id")).append(")");
            args.add(staffId);
        }
        if (status != null) {
            sql.append(" AND p.status = ?");
            args.add(status);
        }
        sql.append(" ORDER BY p.id DESC LIMIT 200");
        return jdbc.query(sql.toString(), ROW, args.toArray());
    }

    /**
     * True when the staff member teaches (or helps on) a course whose register had this student before the request
     * was made, so adding a student to one's own register never grants the right to move their account.
     */
    public boolean teachesStudent(long staffId, long studentId, Instant requestedAt) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM students s JOIN register_rows r "
                + "ON r.index_number = s.index_number WHERE s.id = ? AND r.created_at < ? AND "
                + CourseAccess.teachesClause("r.course_id") + ")", Boolean.class, studentId,
                Timestamp.from(requestedAt), staffId));
    }

    /** Cancels a pending request and uses up a waiting approval (an unlink or a passkey reset). */
    public void closeOpen(long studentId, Instant at) {
        jdbc.update("UPDATE phone_change_requests SET status = 'cancelled', decided_at = ? WHERE student_id = ? "
                + "AND status = 'pending'", Timestamp.from(at), studentId);
        consume(studentId, at);
    }

    /** True while a lecture on one of the student's registers has check-in open. */
    public boolean checkInOpen(long studentId, Instant now) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM students s
                  JOIN register_rows r ON r.index_number = s.index_number
                  JOIN lecture_sessions ls ON ls.course_id = r.course_id
                  WHERE s.id = ? AND ls.closed_at IS NULL AND ls.opens_at <= ? AND ls.closes_at > ?)""",
                Boolean.class, studentId, Timestamp.from(now), Timestamp.from(now)));
    }

    /** Decides a pending request; false when it was decided meanwhile. */
    public boolean decide(long id, String status, long decidedBy, String reason, Instant at, Instant approvedUntil) {
        return jdbc.update("UPDATE phone_change_requests SET status = ?, decided_by = ?, decision_reason = ?, "
                + "decided_at = ?, approved_until = ? WHERE id = ? AND status = 'pending'", status, decidedBy, reason,
                Timestamp.from(at), approvedUntil == null ? null : Timestamp.from(approvedUntil), id) == 1;
    }

    /** The student's approved request whose new passkey hasn't been added yet, if any. */
    public Optional<Row> openApproval(long studentId) {
        return jdbc.query(SELECT + " WHERE p.student_id = ? AND p.status = 'approved' AND p.consumed_at IS NULL "
                + "ORDER BY p.id DESC LIMIT 1", ROW, studentId).stream().findFirst();
    }

    /** Marks every approved, unused request of the student used (passkey added, or an admin reset). */
    public void consume(long studentId, Instant at) {
        jdbc.update("UPDATE phone_change_requests SET consumed_at = ? WHERE student_id = ? AND status = 'approved' "
                + "AND consumed_at IS NULL", Timestamp.from(at), studentId);
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
