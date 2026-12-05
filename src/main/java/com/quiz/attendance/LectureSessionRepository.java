package com.quiz.attendance;

import com.quiz.attendance.AttendanceDtos.LectureSession;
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

/** SQL for lecture sessions. */
@Repository
public class LectureSessionRepository {

    /** What the check-in needs about a session (cached by code). */
    public record SessionRow(long id, long courseId, String courseCode, String courseTitle, long lecturerId,
                             long venueId, Long runId, String code, Instant opensAt, Instant closesAt,
                             Instant closedAt) {

        boolean openAt(Instant now) {
            return closedAt == null && now.isBefore(closesAt) && !now.isBefore(opensAt);
        }

        /** When check-in stopped (or will stop). */
        Instant endsAt() {
            return closedAt != null ? closedAt : closesAt;
        }
    }

    private static final String ROW_SELECT = """
            SELECT ls.id, ls.course_id, c.code AS course_code, c.title AS course_title, c.lecturer_id, ls.venue_id,
                   ls.run_id, ls.code, ls.opens_at, ls.closes_at, ls.closed_at
            FROM lecture_sessions ls JOIN courses c ON c.id = ls.course_id""";

    private static final RowMapper<SessionRow> ROW = (rs, n) -> new SessionRow(rs.getLong("id"),
            rs.getLong("course_id"), rs.getString("course_code"), rs.getString("course_title"),
            rs.getLong("lecturer_id"), rs.getLong("venue_id"), (Long) rs.getObject("run_id", Long.class),
            rs.getString("code"), rs.getTimestamp("opens_at").toInstant(), rs.getTimestamp("closes_at").toInstant(),
            rs.getTimestamp("closed_at") == null ? null : rs.getTimestamp("closed_at").toInstant());

    private final JdbcTemplate jdbc;

    public LectureSessionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<SessionRow> find(long id) {
        return jdbc.query(ROW_SELECT + " WHERE ls.id = ?", ROW, id).stream().findFirst();
    }

    /** The open session with this code, if any. */
    public Optional<SessionRow> openByCode(String code, Instant now) {
        return jdbc.query(ROW_SELECT + " WHERE ls.code = ? AND ls.closed_at IS NULL AND ls.closes_at > ? "
                + "ORDER BY ls.id DESC LIMIT 1", ROW, code, Timestamp.from(now)).stream().findFirst();
    }

    /** The newest session with this code whose check-in ended after {@code since}. */
    public Optional<SessionRow> endedByCodeSince(String code, Instant since) {
        return jdbc.query(ROW_SELECT + " WHERE ls.code = ? AND COALESCE(ls.closed_at, ls.closes_at) > ? "
                + "ORDER BY ls.id DESC LIMIT 1", ROW, code, Timestamp.from(since)).stream().findFirst();
    }

    public boolean codeInUse(String code, Instant now) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM lecture_sessions WHERE code = ? "
                + "AND closed_at IS NULL AND closes_at > ?)", Boolean.class, code, Timestamp.from(now)));
    }

    public boolean courseHasOpenSession(long courseId, Instant now) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM lecture_sessions "
                + "WHERE course_id = ? AND closed_at IS NULL AND closes_at > ?)", Boolean.class, courseId,
                Timestamp.from(now)));
    }

    /** The course's lecturer, locking the course row so two opens for one course run one after the other. */
    public Optional<Long> lockCourse(long courseId) {
        return jdbc.queryForList("SELECT lecturer_id FROM courses WHERE id = ? FOR UPDATE", Long.class, courseId)
                .stream().findFirst();
    }

    public boolean venueExists(long venueId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM venues WHERE id = ?)",
                Boolean.class, venueId));
    }

    public long insert(long courseId, long venueId, Long quizId, String code, long openedBy, Instant opensAt,
                       Instant closesAt) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    INSERT INTO lecture_sessions (course_id, venue_id, quiz_id, code, opened_by, opens_at, closes_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, courseId);
            ps.setLong(2, venueId);
            ps.setObject(3, quizId);
            ps.setString(4, code);
            ps.setLong(5, openedBy);
            ps.setTimestamp(6, Timestamp.from(opensAt));
            ps.setTimestamp(7, Timestamp.from(closesAt));
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    public void setRun(long id, long runId) {
        jdbc.update("UPDATE lecture_sessions SET run_id = ? WHERE id = ?", runId, id);
    }

    /** Stops check-in now unless it already stopped. */
    public void close(long id, Instant now) {
        jdbc.update("UPDATE lecture_sessions SET closed_at = ? WHERE id = ? AND closed_at IS NULL AND closes_at > ?",
                Timestamp.from(now), id, Timestamp.from(now));
    }

    // ── the contract's LectureSession, with counts ──

    private static final String VIEW_SELECT = """
            SELECT ls.id, ls.course_id, c.code AS course_code, c.title AS course_title, ls.venue_id,
                   v.name AS venue_name, ls.quiz_id, ls.run_id, ls.code, ls.opens_at, ls.closes_at, ls.closed_at,
                   (SELECT COUNT(*) FROM register_rows r WHERE r.course_id = ls.course_id) AS register_size,
                   (SELECT COUNT(*) FROM attendance a WHERE a.lecture_session_id = ls.id AND a.status = 'present')
                       AS checked_in,
                   (SELECT COUNT(*) FROM attendance a WHERE a.lecture_session_id = ls.id AND a.flags <> '')
                       AS flagged
            FROM lecture_sessions ls
            JOIN courses c ON c.id = ls.course_id
            JOIN venues v ON v.id = ls.venue_id""";

    private RowMapper<LectureSession> view(Instant now, java.util.function.LongFunction<String> quizTitle) {
        return (rs, n) -> {
            Instant closesAt = rs.getTimestamp("closes_at").toInstant();
            Timestamp closedAt = rs.getTimestamp("closed_at");
            boolean open = closedAt == null && now.isBefore(closesAt);
            Long quizId = rs.getObject("quiz_id", Long.class);
            Long runId = rs.getObject("run_id", Long.class);
            return new LectureSession(String.valueOf(rs.getLong("id")), String.valueOf(rs.getLong("course_id")),
                    rs.getString("course_code"), rs.getString("course_title"), String.valueOf(rs.getLong("venue_id")),
                    rs.getString("venue_name"), quizId == null ? null : String.valueOf(quizId),
                    quizId == null ? null : quizTitle.apply(quizId), runId == null ? null : String.valueOf(runId),
                    rs.getString("code"), rs.getTimestamp("opens_at").toInstant().toString(),
                    (closedAt != null ? closedAt.toInstant() : closesAt).toString(), open ? "open" : "closed",
                    rs.getInt("register_size"), rs.getInt("checked_in"), rs.getInt("flagged"));
        };
    }

    public Optional<LectureSession> view(long id, Instant now, java.util.function.LongFunction<String> quizTitle) {
        return jdbc.query(VIEW_SELECT + " WHERE ls.id = ?", view(now, quizTitle), id).stream().findFirst();
    }

    /** Newest first, keyset on id. {@code lecturerId} null for an admin (all courses). */
    public List<LectureSession> page(Long lecturerId, Long courseId, String status, Instant from, Instant toExclusive,
                                     Long beforeId, int limit, Instant now,
                                     java.util.function.LongFunction<String> quizTitle) {
        StringBuilder sql = new StringBuilder(VIEW_SELECT).append(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (lecturerId != null) {
            sql.append(" AND c.lecturer_id = ?");
            args.add(lecturerId);
        }
        if (courseId != null) {
            sql.append(" AND ls.course_id = ?");
            args.add(courseId);
        }
        if ("open".equals(status)) {
            sql.append(" AND ls.closed_at IS NULL AND ls.closes_at > ?");
            args.add(Timestamp.from(now));
        } else if ("closed".equals(status)) {
            sql.append(" AND (ls.closed_at IS NOT NULL OR ls.closes_at <= ?)");
            args.add(Timestamp.from(now));
        }
        if (from != null) {
            sql.append(" AND ls.opens_at >= ?");
            args.add(Timestamp.from(from));
        }
        if (toExclusive != null) {
            sql.append(" AND ls.opens_at < ?");
            args.add(Timestamp.from(toExclusive));
        }
        if (beforeId != null) {
            sql.append(" AND ls.id < ?");
            args.add(beforeId);
        }
        sql.append(" ORDER BY ls.id DESC LIMIT ?");
        args.add(limit + 1);
        return jdbc.query(sql.toString(), view(now, quizTitle), args.toArray());
    }
}
