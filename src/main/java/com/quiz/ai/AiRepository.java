package com.quiz.ai;

import com.quiz.ai.DraftParser.Draft;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** SQL for AI generation: the daily attempt and monthly counters, the generation log and saving drafts into a quiz. */
@Repository
class AiRepository {

    /** The quiz's course offering and the lecturer who owns it. */
    record QuizCourse(long quizId, long courseId, String code, String title, String description) {
    }

    private final JdbcTemplate jdbc;

    AiRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<QuizCourse> quizCourse(long quizId) {
        return jdbc.query("""
                SELECT q.id, c.id, c.code, c.title, c.description
                FROM quizzes q JOIN courses c ON c.id = q.course_id WHERE q.id = ?""",
                (rs, n) -> new QuizCourse(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                        rs.getString(5)), quizId).stream().findFirst();
    }

    // ── daily attempts ──

    int attempts(long lecturerId, LocalDate day) {
        return jdbc.query("SELECT attempts FROM ai_daily_attempts WHERE lecturer_id = ? AND day = ?",
                (rs, n) -> rs.getInt(1), lecturerId, day).stream().findFirst().orElse(0);
    }

    /** Counts one attempt if under the limit, atomically; false when the day's limit is reached. Never given back. */
    boolean takeAttempt(long lecturerId, LocalDate day, int limit) {
        jdbc.update("INSERT IGNORE INTO ai_daily_attempts (lecturer_id, day, attempts) VALUES (?, ?, 0)", lecturerId,
                day);
        return jdbc.update("UPDATE ai_daily_attempts SET attempts = attempts + 1 WHERE lecturer_id = ? AND day = ? "
                + "AND attempts < ?", lecturerId, day, limit) == 1;
    }

    // ── monthly cap ──

    int used(long lecturerId, String month) {
        return jdbc.query("SELECT used FROM ai_usage WHERE lecturer_id = ? AND month = ?",
                (rs, n) -> rs.getInt(1), lecturerId, month).stream().findFirst().orElse(0);
    }

    /** Takes one generation if under the cap, atomically; false when the cap is reached. */
    boolean reserve(long lecturerId, String month, int cap) {
        jdbc.update("INSERT IGNORE INTO ai_usage (lecturer_id, month, used) VALUES (?, ?, 0)", lecturerId, month);
        return jdbc.update("UPDATE ai_usage SET used = used + 1 WHERE lecturer_id = ? AND month = ? AND used < ?",
                lecturerId, month, cap) == 1;
    }

    /** Gives back a generation that failed. */
    void release(long lecturerId, String month) {
        jdbc.update("UPDATE ai_usage SET used = used - 1 WHERE lecturer_id = ? AND month = ? AND used > 0",
                lecturerId, month);
    }

    void log(long lecturerId, long quizId, String provider, String model, String source, int requested, int saved,
             String outcome) {
        jdbc.update("""
                INSERT INTO ai_generations (lecturer_id, quiz_id, provider, model, source, requested, saved, outcome)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)""", lecturerId, quizId, provider, model, source, requested, saved,
                outcome);
    }

    // ── B20: existing questions and rewriting one draft ──

    /** The quiz's questions (not deleted), newest last, optionally without one; for "don't repeat". */
    List<String> existingTexts(long quizId, long exceptId) {
        return jdbc.queryForList("SELECT text FROM questions WHERE quiz_id = ? AND deleted_at IS NULL AND id <> ? "
                + "ORDER BY lap, position", String.class, quizId, exceptId);
    }

    record Question(long id, long quizId, int lap, String text, List<String> options, String correct,
                    String explanation, String topic, String status) {
    }

    Optional<Question> question(long id) {
        return jdbc.query("""
                SELECT id, quiz_id, lap, text, JSON_UNQUOTE(JSON_EXTRACT(options, '$.A')),
                       JSON_UNQUOTE(JSON_EXTRACT(options, '$.B')), JSON_UNQUOTE(JSON_EXTRACT(options, '$.C')),
                       JSON_UNQUOTE(JSON_EXTRACT(options, '$.D')), correct_option, explanation, topic, status
                FROM questions WHERE id = ? AND deleted_at IS NULL""",
                (rs, n) -> new Question(rs.getLong(1), rs.getLong(2), rs.getInt(3), rs.getString(4),
                        List.of(rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8)),
                        rs.getString(9), rs.getString(10), rs.getString(11), rs.getString(12)), id)
                .stream().findFirst();
    }

    /** Replaces a draft's content in place; false when it is no longer a draft (approved meanwhile). */
    boolean replaceDraft(long id, Draft d) {
        return jdbc.update("""
                UPDATE questions SET topic = ?, text = ?, options = JSON_OBJECT('A', ?, 'B', ?, 'C', ?, 'D', ?),
                       correct_option = ?, explanation = ?, ai_generated = TRUE
                WHERE id = ? AND status = 'draft' AND deleted_at IS NULL""",
                d.topic(), d.text(), d.options().get(0), d.options().get(1), d.options().get(2), d.options().get(3),
                d.correct(), d.explanation(), id) == 1;
    }

    // ── drafts ──

    /** Locks the quiz row so concurrent saves can't pick the same positions. */
    void lockQuiz(long quizId) {
        jdbc.queryForObject("SELECT id FROM quizzes WHERE id = ? FOR UPDATE", Long.class, quizId);
    }

    /** Adds laps 1..{@code laps} that don't exist yet (no per-student pool). */
    void ensureLaps(long quizId, int laps) {
        jdbc.batchUpdate("INSERT IGNORE INTO quiz_laps (quiz_id, lap, questions_per_student) VALUES (?, ?, NULL)",
                java.util.stream.IntStream.rangeClosed(1, laps).mapToObj(l -> new Object[]{quizId, l}).toList());
    }

    /** Saves the drafts after each lap's last live question; returns their ids in order. */
    List<Long> insertDrafts(long quizId, List<Draft> drafts, int seconds) {
        Map<Integer, Integer> next = new HashMap<>();
        jdbc.query("SELECT lap, MAX(position) FROM questions WHERE quiz_id = ? AND deleted_at IS NULL GROUP BY lap",
                rs -> {
                    next.put(rs.getInt(1), rs.getInt(2));
                }, quizId);
        List<Long> ids = new java.util.ArrayList<>(drafts.size());
        for (Draft d : drafts) {
            int position = next.merge(d.lap(), 1, Integer::sum);
            jdbc.update("""
                    INSERT INTO questions (quiz_id, lap, position, topic, text, options, correct_option, seconds,
                                           explanation, status, ai_generated)
                    VALUES (?, ?, ?, ?, ?, JSON_OBJECT('A', ?, 'B', ?, 'C', ?, 'D', ?), ?, ?, ?, 'draft', TRUE)""",
                    quizId, d.lap(), position, d.topic(), d.text(), d.options().get(0), d.options().get(1),
                    d.options().get(2), d.options().get(3), d.correct(), seconds, d.explanation());
            ids.add(jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class));
        }
        return ids;
    }
}
