package com.quiz.ai;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

/** B60: SQL for the AI coach: runs that want notes, what a note is about, and the notes themselves. */
@Repository
public class CoachRepository {

    /** A run whose quiz has the coach on, with its lecturer (who opened the lecture) and course. */
    public record CoachRun(long runId, long quizId, String mode, int unlockedLap, boolean ended, long lecturerId,
                           long courseId, String courseTitle) {
    }

    /** One question of a run, with the class's counts so far. */
    public record CoachQuestion(long questionId, int lap, int position, String text, List<String> options,
                                String correct, int served, int answered, int timedOut, int right, int a, int b,
                                int c, int d, Integer avgTimeMs) {

        boolean closed(int unlockedLap, boolean runEnded) {
            return runEnded || lap < unlockedLap || (served > 0 && answered >= served);
        }
    }

    private final JdbcTemplate jdbc;

    public CoachRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Started runs with the coach on: live ones, and ones that ended in the last hour (for the summary). */
    public List<CoachRun> runs(Instant now) {
        return jdbc.query("""
                SELECT r.id, r.quiz_id, q.ai_coach, r.unlocked_lap, r.ended_at IS NOT NULL AS ended, ls.opened_by,
                       c.id AS course_id, c.title AS course_title
                FROM quiz_runs r
                JOIN quizzes q ON q.id = r.quiz_id
                JOIN lecture_sessions ls ON ls.id = r.lecture_session_id
                JOIN courses c ON c.id = ls.course_id
                WHERE q.ai_coach <> 'off' AND r.unlocked_lap > 0
                  AND (r.ended_at IS NULL OR r.ended_at > ?)""",
                (rs, n) -> new CoachRun(rs.getLong("id"), rs.getLong("quiz_id"), rs.getString("ai_coach"),
                        rs.getInt("unlocked_lap"), rs.getBoolean("ended"), rs.getLong("opened_by"),
                        rs.getLong("course_id"), rs.getString("course_title")),
                Timestamp.from(now.minusSeconds(3600)));
    }

    /** The run's questions up to its open lap, in quiz order, with counts. */
    public List<CoachQuestion> questions(long runId, long quizId, int upToLap) {
        return jdbc.query("""
                SELECT q.id, q.lap, q.position, q.text, JSON_VALUE(q.options, '$.A') AS oa,
                       JSON_VALUE(q.options, '$.B') AS ob, JSON_VALUE(q.options, '$.C') AS oc,
                       JSON_VALUE(q.options, '$.D') AS od, q.correct_option,
                       (SELECT COUNT(*) FROM served_questions sq WHERE sq.run_id = ? AND sq.question_id = q.id) AS served,
                       COUNT(a.question_id) AS answered,
                       COALESCE(SUM(a.question_id IS NOT NULL AND a.chosen IS NULL), 0) AS timed_out,
                       COALESCE(SUM(a.correct), 0) AS right_count,
                       COALESCE(SUM(a.chosen = 'A'), 0) AS a, COALESCE(SUM(a.chosen = 'B'), 0) AS b,
                       COALESCE(SUM(a.chosen = 'C'), 0) AS c, COALESCE(SUM(a.chosen = 'D'), 0) AS d,
                       AVG(a.time_ms) AS avg_time
                FROM questions q
                LEFT JOIN run_answers a ON a.run_id = ? AND a.question_id = q.id
                WHERE q.quiz_id = ? AND q.lap <= ? AND q.status = 'approved' AND q.deleted_at IS NULL
                GROUP BY q.id, q.lap, q.position, q.text, q.options, q.correct_option
                ORDER BY q.lap, q.position""", (rs, n) -> {
            Object avg = rs.getObject("avg_time");
            return new CoachQuestion(rs.getLong("id"), rs.getInt("lap"), rs.getInt("position"), rs.getString("text"),
                    java.util.Arrays.asList(rs.getString("oa"), rs.getString("ob"), rs.getString("oc"),
                            rs.getString("od")),
                    rs.getString("correct_option"), rs.getInt("served"), rs.getInt("answered"),
                    rs.getInt("timed_out"), rs.getInt("right_count"), rs.getInt("a"), rs.getInt("b"),
                    rs.getInt("c"), rs.getInt("d"), avg == null ? null : (int) Math.round(((Number) avg).doubleValue()));
        }, runId, runId, quizId, upToLap);
    }

    /** The programme the course's classes belong to (their names), for framing examples. */
    public List<String> classNames(long courseId) {
        return jdbc.queryForList("SELECT cl.name FROM class_courses cc JOIN classes cl ON cl.id = cc.class_id "
                + "WHERE cc.course_id = ? ORDER BY cl.name LIMIT 5", String.class, courseId);
    }

    /** Question keys that already have a note in this run (0 = the summary). */
    public List<Long> noted(long runId) {
        return jdbc.queryForList("SELECT question_key FROM run_coach_notes WHERE run_id = ?", Long.class, runId);
    }

    /** Calls made to the provider for this payer since {@code since} (the coach's own monthly allowance). */
    public int attemptsSince(long payerId, Instant since) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(attempts), 0) FROM coach_attempts WHERE payer_id = ? "
                + "AND last_at >= ?", Integer.class, payerId, Timestamp.from(since));
    }

    /** Tries so far for one question (or the summary) of a run, and when the last one was; null when none. */
    public record Tries(int count, Instant lastAt) {
    }

    public Tries tries(long runId, long questionKey) {
        return jdbc.query("SELECT attempts, last_at FROM coach_attempts WHERE run_id = ? AND question_key = ?",
                (rs, n) -> new Tries(rs.getInt(1), rs.getTimestamp(2).toInstant()), runId, questionKey)
                .stream().findFirst().orElse(null);
    }

    /** Counts one call before it is made, so a failing or slow provider still uses the allowance. */
    public void countAttempt(long runId, long questionKey, long payerId, Instant at) {
        jdbc.update("INSERT INTO coach_attempts (run_id, question_key, payer_id, attempts, last_at) VALUES (?, ?, ?, 1, ?) "
                + "ON DUPLICATE KEY UPDATE attempts = attempts + 1, last_at = VALUES(last_at)",
                runId, questionKey, payerId, Timestamp.from(at));
    }

    /** Stores a note once: a second writer for the same question (another server) is ignored. */
    public boolean insert(long runId, long questionKey, long lecturerId, String text, Instant at) {
        return jdbc.update("INSERT IGNORE INTO run_coach_notes (run_id, question_key, lecturer_id, text, created_at) "
                + "VALUES (?, ?, ?, ?, ?)", runId, questionKey, lecturerId, text, Timestamp.from(at)) == 1;
    }
}
