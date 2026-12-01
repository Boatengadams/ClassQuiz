package com.quiz;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** All database reads and writes. */
@Repository
public class QuizRepository {

    public record Session(long id, long quizId, String pin, String unlockCode, String fallbackCode,
                          int laps, String status, Timestamp endedAt, int graceSeconds) {}
    public record Participant(long id, long sessionId, String name, String indexNumber, String token) {}
    public record QuestionInfo(long id, long quizId, int lap, String correct, int seconds) {}
    public record ScoreRow(long participantId, String name, int correct, long totalTimeMs) {}

    private static final RowMapper<Session> SESSION = (rs, i) -> new Session(
            rs.getLong("id"), rs.getLong("quiz_id"), rs.getString("pin"), rs.getString("unlock_code"),
            rs.getString("fallback_code"), rs.getInt("laps"), rs.getString("status"),
            rs.getTimestamp("ended_at"), rs.getInt("grace_seconds"));

    private static final RowMapper<Participant> PARTICIPANT = (rs, i) -> new Participant(
            rs.getLong("id"), rs.getLong("session_id"), rs.getString("name"),
            rs.getString("index_number"), rs.getString("token"));

    private static final RowMapper<QuestionInfo> QUESTION = (rs, i) -> new QuestionInfo(
            rs.getLong("id"), rs.getLong("quiz_id"), rs.getInt("lap"),
            rs.getString("correct_option"), rs.getInt("seconds"));

    private static final String CODE_CHARS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private final SecureRandom rnd = new SecureRandom();
    private final JdbcTemplate jdbc;

    public QuizRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---------- sessions ----------

    public Optional<Session> findSession(String pin) {
        return jdbc.query("SELECT * FROM sessions WHERE pin = ?", SESSION, pin).stream().findFirst();
    }

    public Session createSession(long quizId, int laps) {
        String pin;
        do {
            pin = String.format("%06d", rnd.nextInt(1_000_000));
        } while (findSession(pin).isPresent());
        jdbc.update("INSERT INTO sessions (quiz_id, pin, unlock_code, fallback_code, laps) VALUES (?,?,?,?,?)",
                quizId, pin, randomCode(6), randomCode(16), laps);
        return findSession(pin).orElseThrow();
    }

    public void setStatus(long sessionId, String status) {
        String extra = status.equals("running") ? ", started_at = NOW()"
                : status.equals("ended") ? ", ended_at = NOW()" : "";
        jdbc.update("UPDATE sessions SET status = ?" + extra + " WHERE id = ?", status, sessionId);
    }

    public String quizTitle(long quizId) {
        return jdbc.queryForObject("SELECT title FROM quizzes WHERE id = ?", String.class, quizId);
    }

    // ---------- questions ----------

    public List<Map<String, Object>> lapCounts(long quizId) {
        return jdbc.queryForList("SELECT lap, COUNT(*) AS cnt FROM questions "
                + "WHERE quiz_id = ? AND status = 'approved' GROUP BY lap ORDER BY lap", quizId);
    }

    /** Never selects correct_option, so it can't leak to phones. */
    public List<Map<String, Object>> lapQuestions(long quizId, int lap) {
        return jdbc.queryForList("SELECT id, position, topic, text, options, seconds FROM questions "
                + "WHERE quiz_id = ? AND lap = ? AND status = 'approved' ORDER BY position", quizId, lap);
    }

    public Optional<QuestionInfo> findQuestion(long id) {
        return jdbc.query("SELECT id, quiz_id, lap, correct_option, seconds FROM questions WHERE id = ?",
                QUESTION, id).stream().findFirst();
    }

    // ---------- participants ----------

    /** A second device with the same index number takes over: it gets a new token. */
    public Participant join(long sessionId, String indexNumber, String name, String deviceId) {
        String token = UUID.randomUUID().toString();
        List<Participant> existing = jdbc.query(
                "SELECT * FROM participants WHERE session_id = ? AND index_number = ?",
                PARTICIPANT, sessionId, indexNumber);
        if (existing.isEmpty()) {
            jdbc.update("INSERT INTO participants (session_id, index_number, name, device_id, token) VALUES (?,?,?,?,?)",
                    sessionId, indexNumber, name, deviceId, token);
        } else {
            jdbc.update("UPDATE participants SET device_id = ?, token = ?, name = ? WHERE id = ?",
                    deviceId, token, name, existing.get(0).id());
        }
        return findByToken(token).orElseThrow();
    }

    public Optional<Participant> findByToken(String token) {
        return jdbc.query("SELECT * FROM participants WHERE token = ?", PARTICIPANT, token).stream().findFirst();
    }

    public int countParticipants(long sessionId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM participants WHERE session_id = ?",
                Integer.class, sessionId);
        return n == null ? 0 : n;
    }

    // ---------- answers and scores ----------

    /** Returns 1 if newly inserted, 0 if this answer already existed (a retry). */
    public int insertAnswer(long sessionId, long participantId, long questionId,
                            String chosen, int timeMs, boolean correct) {
        return jdbc.update("INSERT IGNORE INTO answers (session_id, participant_id, question_id, chosen, time_ms, correct) "
                + "VALUES (?,?,?,?,?,?)", sessionId, participantId, questionId, chosen, timeMs, correct);
    }

    public void addScore(long sessionId, long participantId, boolean correct, int timeMs) {
        jdbc.update("INSERT INTO scores (session_id, participant_id, correct, total_time_ms) VALUES (?,?,?,?) "
                + "ON DUPLICATE KEY UPDATE correct = correct + VALUES(correct), "
                + "total_time_ms = total_time_ms + VALUES(total_time_ms)",
                sessionId, participantId, correct ? 1 : 0, timeMs);
    }

    /** Used to rebuild the in-memory ranking after a restart. */
    public List<ScoreRow> loadScores(long sessionId) {
        return jdbc.query("SELECT s.participant_id, p.name, s.correct, s.total_time_ms FROM scores s "
                        + "JOIN participants p ON p.id = s.participant_id WHERE s.session_id = ?",
                (rs, i) -> new ScoreRow(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getLong(4)), sessionId);
    }

    /** Per-question statistics for the lecturer dashboard. */
    public List<Map<String, Object>> questionStats(long sessionId) {
        return jdbc.queryForList("SELECT question_id, COUNT(*) AS answered, SUM(correct) AS correct_count, "
                + "AVG(time_ms) AS avg_time, SUM(chosen IS NULL) AS timed_out, "
                + "SUM(chosen = 'A') AS opt_a, SUM(chosen = 'B') AS opt_b, "
                + "SUM(chosen = 'C') AS opt_c, SUM(chosen = 'D') AS opt_d "
                + "FROM answers WHERE session_id = ? GROUP BY question_id ORDER BY question_id", sessionId);
    }

    private String randomCode(int length) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < length; i++) sb.append(CODE_CHARS.charAt(rnd.nextInt(CODE_CHARS.length())));
        return sb.toString();
    }
}
