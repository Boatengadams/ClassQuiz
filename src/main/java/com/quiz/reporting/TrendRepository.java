package com.quiz.reporting;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

/** B64: SQL for the admin's trend report. The grouping column is chosen in code from a fixed list. */
@Repository
public class TrendRepository {

    public record Trend(String key, String label, int lectures, int registerSize, Double attendanceRate, int quizzes,
                        Double participationRate) {
    }

    private final JdbcTemplate jdbc;

    public TrendRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Per lecture (in the date range): its register size, present count, and, when it had a started quiz, how many
     * present students played. Then grouped by course, lecturer (who opened it) or term.
     */
    public List<Trend> trends(String groupBy, Instant from, Instant toExclusive, int minRegister) {
        String key = switch (groupBy) {
            case "lecturer" -> "per.lecturer_id";
            case "term" -> "per.term";
            default -> "per.course_id";
        };
        String label = switch (groupBy) {
            case "lecturer" -> "MAX(per.lecturer_name)";
            case "term" -> "per.term";
            default -> "MAX(CONCAT(per.course_code, ' · ', per.course_title))";
        };
        String sql = """
                SELECT CAST(%s AS CHAR) AS group_key, %s AS label, COUNT(*) AS lectures,
                       MAX(per.register_size) AS register_size,
                       AVG(CASE WHEN per.register_size > 0 THEN per.present / per.register_size END) AS attendance_rate,
                       SUM(per.run_id IS NOT NULL) AS quizzes,
                       AVG(CASE WHEN per.run_id IS NOT NULL AND per.present > 0 THEN per.played / per.present END)
                           AS participation_rate
                FROM (
                  SELECT ls.id, ls.course_id, c.code AS course_code, c.title AS course_title, c.term,
                         ls.opened_by AS lecturer_id, l.display_name AS lecturer_name,
                         (SELECT COUNT(*) FROM register_rows r WHERE r.course_id = ls.course_id) AS register_size,
                         (SELECT COUNT(*) FROM attendance a WHERE a.lecture_session_id = ls.id AND a.status = 'present')
                             AS present,
                         qr.id AS run_id,
                         (SELECT COUNT(DISTINCT sl.student_id) FROM served_laps sl WHERE sl.run_id = qr.id) AS played
                  FROM lecture_sessions ls
                  JOIN courses c ON c.id = ls.course_id
                  JOIN lecturers l ON l.id = ls.opened_by
                  LEFT JOIN quiz_runs qr ON qr.id = ls.run_id AND qr.unlocked_lap > 0
                  WHERE ls.opens_at >= ? AND ls.opens_at < ?
                ) per
                GROUP BY %s
                HAVING MAX(per.register_size) >= ?
                ORDER BY label""".formatted(key, label, key);
        return jdbc.query(sql, (rs, n) -> new Trend(rs.getString("group_key"), rs.getString("label"),
                rs.getInt("lectures"), rs.getInt("register_size"), (Double) rate(rs.getObject("attendance_rate")),
                rs.getInt("quizzes"), (Double) rate(rs.getObject("participation_rate"))),
                Timestamp.from(from), Timestamp.from(toExclusive), minRegister);
    }

    private static Double rate(Object value) {
        if (value == null) {
            return null;
        }
        double v = ((Number) value).doubleValue();
        return Math.round(Math.min(1, Math.max(0, v)) * 1000) / 1000.0;
    }
}
