package com.quiz.analytics;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** B62: SQL for the admin's activity log (the audit table, read-only) and live monitor. */
@Repository
public class AdminActivityRepository {

    public record Activity(long id, Instant at, String actorType, String actorId, String actorName, String action,
                           String target, String reason, String detailsJson) {
    }

    public record Live(long sessionId, String courseCode, String courseTitle, String venueName, String lecturerName,
                       Instant opensAt, Instant closesAt, boolean checkInOpen, int checkedIn, int registerSize,
                       int flagged, Long runId, String quizTitle, Integer unlockedLap, Integer laps, Integer playing) {
    }

    private final JdbcTemplate jdbc;

    public AdminActivityRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Newest first, keyset on id; every filter optional. An {@code action} ending in "." matches as a prefix. */
    public List<Activity> page(String actorType, String actorId, String action, String target, Instant from,
                               Instant toExclusive, Long beforeId, int limit) {
        StringBuilder sql = new StringBuilder("""
                SELECT a.id, a.created_at, a.actor_type, a.actor_id, a.action, a.target, a.reason, a.details,
                       CASE WHEN a.actor_type IN ('ADMIN', 'LECTURER', 'TA')
                              THEN (SELECT l.display_name FROM lecturers l WHERE l.id = a.actor_id)
                            WHEN a.actor_type = 'STUDENT'
                              THEN (SELECT COALESCE(s.display_name, s.index_number) FROM students s WHERE s.id = a.actor_id)
                       END AS actor_name
                FROM audit_log a WHERE 1 = 1""");
        List<Object> args = new ArrayList<>();
        if (actorType != null) {
            sql.append(" AND a.actor_type = ?");
            args.add(actorType);
        }
        if (actorId != null) {
            sql.append(" AND a.actor_id = ?");
            args.add(actorId);
        }
        if (action != null) {
            if (action.endsWith(".")) {
                sql.append(" AND a.action LIKE ?");
                args.add(action.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
            } else {
                sql.append(" AND a.action = ?");
                args.add(action);
            }
        }
        if (target != null) {
            sql.append(" AND a.target = ?");
            args.add(target);
        }
        if (from != null) {
            sql.append(" AND a.created_at >= ?");
            args.add(Timestamp.from(from));
        }
        if (toExclusive != null) {
            sql.append(" AND a.created_at < ?");
            args.add(Timestamp.from(toExclusive));
        }
        if (beforeId != null) {
            sql.append(" AND a.id < ?");
            args.add(beforeId);
        }
        sql.append(" ORDER BY a.id DESC LIMIT ?");
        args.add(limit + 1);
        return jdbc.query(sql.toString(), (rs, n) -> new Activity(rs.getLong("id"),
                rs.getTimestamp("created_at").toInstant(), rs.getString("actor_type"), rs.getString("actor_id"),
                rs.getString("actor_name"), rs.getString("action"), rs.getString("target"), rs.getString("reason"),
                rs.getString("details")), args.toArray());
    }

    /** Lectures with check-in open, or whose quiz is still running (started and not ended). */
    public List<Live> live(Instant now) {
        return jdbc.query("""
                SELECT ls.id, c.code, c.title, v.name AS venue_name, l.display_name AS lecturer_name, ls.opens_at,
                       ls.closes_at, (ls.closed_at IS NULL AND ls.closes_at > ?) AS checkin_open,
                       (SELECT COUNT(*) FROM attendance a WHERE a.lecture_session_id = ls.id AND a.status = 'present')
                           AS checked_in,
                       (SELECT COUNT(*) FROM register_rows r WHERE r.course_id = ls.course_id) AS register_size,
                       (SELECT COUNT(*) FROM attendance a WHERE a.lecture_session_id = ls.id AND a.flags <> '')
                           AS flagged,
                       r.id AS run_id, q.title AS quiz_title, r.unlocked_lap, r.laps,
                       (SELECT COUNT(DISTINCT sl.student_id) FROM served_laps sl WHERE sl.run_id = r.id) AS playing
                FROM lecture_sessions ls
                JOIN courses c ON c.id = ls.course_id
                JOIN venues v ON v.id = ls.venue_id
                JOIN lecturers l ON l.id = ls.opened_by
                LEFT JOIN quiz_runs r ON r.id = ls.run_id AND r.ended_at IS NULL
                LEFT JOIN quizzes q ON q.id = r.quiz_id
                WHERE (ls.closed_at IS NULL AND ls.closes_at > ?) OR r.id IS NOT NULL
                ORDER BY ls.opens_at DESC LIMIT 200""", (rs, n) -> new Live(rs.getLong("id"), rs.getString("code"),
                rs.getString("title"), rs.getString("venue_name"), rs.getString("lecturer_name"),
                rs.getTimestamp("opens_at").toInstant(), rs.getTimestamp("closes_at").toInstant(),
                rs.getBoolean("checkin_open"), rs.getInt("checked_in"), rs.getInt("register_size"),
                rs.getInt("flagged"), rs.getObject("run_id", Long.class), rs.getString("quiz_title"),
                rs.getObject("unlocked_lap", Integer.class), rs.getObject("laps", Integer.class),
                rs.getObject("run_id", Long.class) == null ? null : rs.getInt("playing")),
                Timestamp.from(now), Timestamp.from(now));
    }
}
