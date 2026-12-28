package com.quiz.quiz;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** SQL for quiz runs, served questions and answers. */
@Repository
public class RunRepository {

    /** A run with what play and control need about its quiz, lecture session and course. */
    public record Run(long id, long quizId, long lectureSessionId, long courseId, String title,
                      String courseCode, boolean randomise, boolean instantFeedback, int laps, int unlockedLap, Instant lapReleasedAt,
                      Instant endedAt, boolean answersReleased) {

        boolean ended() {
            return endedAt != null;
        }
    }

    private static final String RUN_SELECT = """
            SELECT r.id, r.quiz_id, r.lecture_session_id, ls.course_id, q.title, c.code AS course_code,
                   q.randomise, q.instant_feedback, r.laps, r.unlocked_lap, r.lap_released_at, r.ended_at, r.answers_released
            FROM quiz_runs r
            JOIN quizzes q ON q.id = r.quiz_id
            JOIN lecture_sessions ls ON ls.id = r.lecture_session_id
            JOIN courses c ON c.id = ls.course_id""";

    private static final RowMapper<Run> RUN = (rs, n) -> new Run(rs.getLong("id"), rs.getLong("quiz_id"),
            rs.getLong("lecture_session_id"), rs.getLong("course_id"), rs.getString("title"),
            rs.getString("course_code"), rs.getBoolean("randomise"),
            rs.getBoolean("instant_feedback"), rs.getInt("laps"), rs.getInt("unlocked_lap"),
            rs.getTimestamp("lap_released_at").toInstant(),
            rs.getTimestamp("ended_at") == null ? null : rs.getTimestamp("ended_at").toInstant(),
            rs.getBoolean("answers_released"));

    /** A question as a student is served it (no correct option). */
    public record Served(long questionId, int lap, int number, String topic, String text, List<String> options,
                         int seconds) {
    }

    /** A served question with the student's answer, for scoring, results and review. */
    public record Scored(long questionId, int lap, int number, String topic, String text, List<String> options,
                         String correct, String explanation, String chosen, Boolean answeredCorrectly,
                         Instant receivedAt) {
    }

    private final JdbcTemplate jdbc;

    public RunRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Run> find(long runId) {
        return jdbc.query(RUN_SELECT + " WHERE r.id = ?", RUN, runId).stream().findFirst();
    }

    public long insert(long quizId, long lectureSessionId, int laps, Instant releasedAt) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    INSERT INTO quiz_runs (quiz_id, lecture_session_id, laps, unlocked_lap, lap_released_at)
                    VALUES (?, ?, ?, 0, ?)""", Statement.RETURN_GENERATED_KEYS);   // B56: lap 0 until started
            ps.setLong(1, quizId);
            ps.setLong(2, lectureSessionId);
            ps.setInt(3, laps);
            ps.setTimestamp(4, Timestamp.from(releasedAt));
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    /** Whether the student has a present record in the run's lecture session. */
    public boolean checkedIn(long runId, long studentId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM quiz_runs r JOIN attendance a ON a.lecture_session_id = r.lecture_session_id
                               WHERE r.id = ? AND a.student_id = ? AND a.status = 'present')""",
                Boolean.class, runId, studentId));
    }

    /** The newest run, started since {@code since}, of a lecture session the student is checked in to. */
    public Optional<Long> currentRun(long studentId, Instant since) {
        return jdbc.queryForList("""
                SELECT r.id FROM quiz_runs r JOIN attendance a ON a.lecture_session_id = r.lecture_session_id
                WHERE a.student_id = ? AND a.status = 'present' AND r.created_at >= ?
                ORDER BY r.id DESC LIMIT 1""", Long.class, studentId, Timestamp.from(since)).stream().findFirst();
    }

    // ── control ──

    /** Unlocks {@code lap} if it is the next one and the run is live. Returns false otherwise. */
    public boolean unlock(long runId, int lap, Instant at) {
        return jdbc.update("""
                UPDATE quiz_runs SET unlocked_lap = ?, lap_released_at = ?
                WHERE id = ? AND ended_at IS NULL AND unlocked_lap = ? - 1 AND ? <= laps""",
                lap, Timestamp.from(at), runId, lap, lap) == 1;
    }

    /** Ends the run if it is still live; false when it had already ended. */
    public boolean end(long runId, Instant at) {
        return jdbc.update("UPDATE quiz_runs SET ended_at = ? WHERE id = ? AND ended_at IS NULL", Timestamp.from(at),
                runId) == 1;
    }

    // ── B21: the autopilot ──

    /**
     * What the autopilot needs about a live run: its laps, when the current lap opened, when its lecture's check-in
     * closed (or will close), the lap's question time, who is checked in, who finished the lap, and the last answer.
     */
    public record Due(long id, int laps, int unlockedLap, Instant lapReleasedAt, Instant checkInEnd, int lapSeconds,
                      int present, int finished, Instant lastAnswer, boolean lecturerLaps) {
    }

    public List<Due> liveForAutopilot() {
        return jdbc.query("""
                SELECT r.id, r.quiz_id, r.lecture_session_id, r.laps, r.unlocked_lap, r.lap_released_at,
                       COALESCE(ls.closed_at, ls.closes_at) AS checkin_end, q.lap_mode = 'lecturer' AS lecturer_laps
                FROM quiz_runs r JOIN lecture_sessions ls ON ls.id = r.lecture_session_id
                JOIN quizzes q ON q.id = r.quiz_id
                WHERE r.ended_at IS NULL ORDER BY r.id""", (rs, n) -> new long[] {
                rs.getLong("id"), rs.getLong("quiz_id"), rs.getLong("lecture_session_id"), rs.getInt("laps"),
                rs.getInt("unlocked_lap"), rs.getTimestamp("lap_released_at").getTime(),
                rs.getTimestamp("checkin_end").getTime(), rs.getBoolean("lecturer_laps") ? 1 : 0})
                .stream().map(r -> due(r[0], r[1], r[2], (int) r[3], (int) r[4], Instant.ofEpochMilli(r[5]),
                        Instant.ofEpochMilli(r[6]), r[7] == 1)).toList();
    }

    private Due due(long runId, long quizId, long sessionId, int laps, int lap, Instant releasedAt,
                    Instant checkInEnd, boolean lecturerLaps) {
        // the longest question time a student was served in this lap; before anyone is served, the whole lap's
        Integer served = jdbc.queryForObject("""
                SELECT MAX(t) FROM (SELECT SUM(q.seconds) AS t FROM served_questions sq
                                    JOIN questions q ON q.id = sq.question_id
                                    WHERE sq.run_id = ? AND sq.lap = ? GROUP BY sq.student_id) per_student""",
                Integer.class, runId, lap);
        int seconds = served != null ? served : jdbc.queryForObject("""
                SELECT COALESCE(SUM(seconds), 0) FROM questions
                WHERE quiz_id = ? AND lap = ? AND status = 'approved' AND deleted_at IS NULL""",
                Integer.class, quizId, lap);
        int present = jdbc.queryForObject("SELECT COUNT(*) FROM attendance WHERE lecture_session_id = ? "
                + "AND status = 'present'", Integer.class, sessionId);
        Timestamp last = jdbc.queryForObject("SELECT MAX(received_at) FROM run_answers WHERE run_id = ?",
                Timestamp.class, runId);
        return new Due(runId, laps, lap, releasedAt, checkInEnd, seconds, present, finishedLap(runId, lap),
                last == null ? null : last.toInstant(), lecturerLaps);
    }

    public void releaseAnswers(long runId) {
        jdbc.update("UPDATE quiz_runs SET answers_released = TRUE WHERE id = ?", runId);
    }

    // ── serving ──

    /** The lap's approved, live question ids in position order. */
    public List<Long> approvedIds(long quizId, int lap) {
        return jdbc.queryForList("SELECT id FROM questions WHERE quiz_id = ? AND lap = ? AND status = 'approved' "
                + "AND deleted_at IS NULL ORDER BY position", Long.class, quizId, lap);
    }

    public Integer questionsPerStudent(long quizId, int lap) {
        List<Integer> x = jdbc.query("SELECT questions_per_student FROM quiz_laps WHERE quiz_id = ? AND lap = ?",
                (rs, n) -> rs.getObject(1, Integer.class), quizId, lap);
        return x.isEmpty() ? null : x.getFirst();
    }

    /** Claims the first serving of a lap; false when it was served before (or another request won). */
    public boolean claimLap(long runId, long studentId, int lap, Instant at) {
        return jdbc.update("INSERT IGNORE INTO served_laps (run_id, student_id, lap, served_at) VALUES (?, ?, ?, ?)",
                runId, studentId, lap, Timestamp.from(at)) == 1;
    }

    public void insertServed(long runId, long studentId, int lap, List<Long> questionIds) {
        int[] number = {0};
        jdbc.batchUpdate("INSERT INTO served_questions (run_id, student_id, lap, number, question_id) VALUES (?, ?, ?, ?, ?)",
                questionIds.stream().map(q -> new Object[]{runId, studentId, lap, ++number[0], q}).toList());
    }

    public Optional<Instant> servedAt(long runId, long studentId, int lap) {
        return jdbc.queryForList("SELECT served_at FROM served_laps WHERE run_id = ? AND student_id = ? AND lap = ?",
                Timestamp.class, runId, studentId, lap).stream().findFirst().map(Timestamp::toInstant);
    }

    public List<Served> served(long runId, long studentId, int lap) {
        return jdbc.query("SELECT sq.question_id, sq.lap, sq.number, q.topic, q.text, "
                + QuizRepository.OPTIONS_COLUMNS + ", q.seconds FROM served_questions sq "
                + "JOIN questions q ON q.id = sq.question_id "
                + "WHERE sq.run_id = ? AND sq.student_id = ? AND sq.lap = ? ORDER BY sq.number",
                (rs, n) -> new Served(rs.getLong("question_id"), rs.getInt("lap"), rs.getInt("number"),
                        rs.getString("topic"), rs.getString("text"), QuizRepository.options(rs), rs.getInt("seconds")),
                runId, studentId, lap);
    }

    /**
     * B57: these questions in this order, numbered from 1, as {@link #served} would give them once they are served.
     * Never the correct option or the explanation. An ID that no longer exists is left out.
     */
    public List<Served> questions(List<Long> ids, int lap) {
        if (ids.isEmpty()) {
            return List.of();
        }
        String in = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        java.util.Map<Long, Served> byId = new java.util.HashMap<>();
        jdbc.query("SELECT q.id, q.topic, q.text, " + QuizRepository.OPTIONS_COLUMNS + ", q.seconds FROM questions q "
                + "WHERE q.id IN (" + in + ")", rs -> {
                    byId.put(rs.getLong("id"), new Served(rs.getLong("id"), lap, 0, rs.getString("topic"),
                            rs.getString("text"), QuizRepository.options(rs), rs.getInt("seconds")));
                }, ids.toArray());
        List<Served> out = new java.util.ArrayList<>();
        for (Long id : ids) {
            Served q = byId.get(id);
            if (q != null) {
                out.add(new Served(q.questionId(), lap, out.size() + 1, q.topic(), q.text(), q.options(), q.seconds()));
            }
        }
        return out;
    }

    /** Every question served to the student in this run, with their answer (lap, then number). */
    public List<Scored> scored(long runId, long studentId) {
        return jdbc.query("SELECT sq.question_id, sq.lap, sq.number, q.topic, q.text, "
                + QuizRepository.OPTIONS_COLUMNS + ", q.correct_option, q.explanation, a.chosen, a.correct, "
                + "a.received_at FROM served_questions sq JOIN questions q ON q.id = sq.question_id "
                + "LEFT JOIN run_answers a ON a.run_id = sq.run_id AND a.student_id = sq.student_id "
                + "AND a.question_id = sq.question_id "
                + "WHERE sq.run_id = ? AND sq.student_id = ? ORDER BY sq.lap, sq.number",
                (rs, n) -> new Scored(rs.getLong("question_id"), rs.getInt("lap"), rs.getInt("number"),
                        rs.getString("topic"), rs.getString("text"), QuizRepository.options(rs),
                        rs.getString("correct_option"), rs.getString("explanation"), rs.getString("chosen"),
                        rs.getObject("correct", Boolean.class),
                        rs.getTimestamp("received_at") == null ? null : rs.getTimestamp("received_at").toInstant()),
                runId, studentId);
    }

    // ── answering ──

    /**
     * What an answer needs about a served question. For one already answered, {@code chosen} (null for a timeout)
     * and {@code marked} are what was stored.
     */
    /** One served question with what the answer path needs; {@code number} is its position in the student's lap. */
    public record Target(long questionId, int lap, int number, String correct, int seconds, Instant servedAt,
                         Instant lastAnswerAt, boolean answered, String chosen, boolean marked, Integer timeMs) {
    }

    public List<Target> targets(long runId, long studentId) {
        return jdbc.query("""
                SELECT sq.question_id, sq.lap, sq.number, q.correct_option, q.seconds, sl.served_at,
                       (SELECT MAX(a2.received_at) FROM run_answers a2 WHERE a2.run_id = sq.run_id
                          AND a2.student_id = sq.student_id AND a2.lap = sq.lap) AS last_answer_at,
                       a.question_id IS NOT NULL AS answered, a.chosen, a.correct AS marked, a.time_ms
                FROM served_questions sq
                LEFT JOIN run_answers a ON a.run_id = sq.run_id AND a.student_id = sq.student_id
                      AND a.question_id = sq.question_id
                JOIN served_laps sl ON sl.run_id = sq.run_id AND sl.student_id = sq.student_id AND sl.lap = sq.lap
                JOIN questions q ON q.id = sq.question_id
                WHERE sq.run_id = ? AND sq.student_id = ?""",
                (rs, n) -> new Target(rs.getLong("question_id"), rs.getInt("lap"), rs.getInt("number"),
                        rs.getString("correct_option"),
                        rs.getInt("seconds"), rs.getTimestamp("served_at").toInstant(),
                        rs.getTimestamp("last_answer_at") == null ? null
                                : rs.getTimestamp("last_answer_at").toInstant(),
                        rs.getBoolean("answered"), rs.getString("chosen"), rs.getBoolean("marked"),
                        (Integer) rs.getObject("time_ms", Integer.class)),
                runId, studentId);
    }

    /** A stored answer's letter (null for a timeout) and mark. */
    public record Mark(String chosen, boolean correct) {
    }

    public Optional<Mark> mark(long runId, long studentId, long questionId) {
        return jdbc.query("SELECT chosen, correct FROM run_answers WHERE run_id = ? AND student_id = ? "
                        + "AND question_id = ?", (rs, n) -> new Mark(rs.getString("chosen"), rs.getBoolean("correct")),
                runId, studentId, questionId).stream().findFirst();
    }

    /** Stores an answer once; a retry is ignored. Returns true when it was new. */
    public boolean insertAnswer(long runId, long studentId, long questionId, int lap, String chosen, int timeMs,
                                boolean correct, Instant at) {
        return jdbc.update("""
                INSERT IGNORE INTO run_answers (run_id, student_id, question_id, lap, chosen, time_ms, correct,
                                                received_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
                runId, studentId, questionId, lap, chosen, timeMs, correct, Timestamp.from(at)) == 1;
    }

    /** Laps where the student answered every served question. */
    public List<Integer> answeredLaps(long runId, long studentId) {
        return jdbc.queryForList("""
                SELECT sq.lap FROM served_questions sq
                LEFT JOIN run_answers a ON a.run_id = sq.run_id AND a.student_id = sq.student_id
                     AND a.question_id = sq.question_id
                WHERE sq.run_id = ? AND sq.student_id = ?
                GROUP BY sq.lap HAVING COUNT(*) = COUNT(a.question_id) ORDER BY sq.lap""",
                Integer.class, runId, studentId);
    }

    public List<String> answeredIds(long runId, long studentId, int lap) {
        return jdbc.queryForList("SELECT question_id FROM run_answers WHERE run_id = ? AND student_id = ? AND lap = ? "
                + "ORDER BY received_at, question_id", Long.class, runId, studentId, lap).stream()
                .map(String::valueOf).toList();
    }

    // ── lecturer live ──

    /** B59: per question of a lap, in quiz order: served, answered, timeouts, right, A–D and average time. */
    public List<QuizDtos.LiveQuestion> liveQuestions(long runId, long quizId, int lap, boolean lapOver) {
        return jdbc.query("""
                SELECT q.id, q.position, q.text, q.correct_option,
                       (SELECT COUNT(*) FROM served_questions sq WHERE sq.run_id = ? AND sq.question_id = q.id) AS served,
                       COUNT(a.question_id) AS answered,
                       COALESCE(SUM(a.question_id IS NOT NULL AND a.chosen IS NULL), 0) AS timed_out,
                       COALESCE(SUM(a.correct), 0) AS correct,
                       COALESCE(SUM(a.chosen = 'A'), 0) AS a, COALESCE(SUM(a.chosen = 'B'), 0) AS b,
                       COALESCE(SUM(a.chosen = 'C'), 0) AS c, COALESCE(SUM(a.chosen = 'D'), 0) AS d,
                       AVG(a.time_ms) AS avg_time
                FROM questions q
                LEFT JOIN run_answers a ON a.run_id = ? AND a.question_id = q.id
                WHERE q.quiz_id = ? AND q.lap = ? AND q.status = 'approved' AND q.deleted_at IS NULL
                GROUP BY q.id, q.position, q.text, q.correct_option
                ORDER BY q.position""", (rs, n) -> {
            int served = rs.getInt("served");
            int answered = rs.getInt("answered");
            Object avg = rs.getObject("avg_time");
            return new QuizDtos.LiveQuestion(String.valueOf(rs.getLong("id")), lap, rs.getInt("position"),
                    rs.getString("text"), rs.getString("correct_option"), served, answered, rs.getInt("timed_out"),
                    rs.getInt("correct"), new QuizDtos.OptionCounts(rs.getInt("a"), rs.getInt("b"), rs.getInt("c"),
                    rs.getInt("d")), avg == null ? null : (int) Math.round(((Number) avg).doubleValue()),
                    lapOver || (served > 0 && answered >= served));
        }, runId, runId, quizId, lap);
    }

    /** B60: the run's coach notes, newest first. */
    public List<QuizDtos.CoachNote> coachNotes(long runId) {
        return jdbc.query("SELECT question_key, text, created_at FROM run_coach_notes WHERE run_id = ? "
                        + "ORDER BY created_at DESC, id DESC",
                (rs, n) -> new QuizDtos.CoachNote(rs.getLong("question_key") == 0 ? null
                        : String.valueOf(rs.getLong("question_key")), rs.getString("text"),
                        rs.getTimestamp("created_at").toInstant().toString()), runId);
    }

    public int playing(long runId) {
        return jdbc.queryForObject("SELECT COUNT(DISTINCT student_id) FROM served_laps WHERE run_id = ?",
                Integer.class, runId);
    }

    public int finishedLap(long runId, int lap) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM (
                  SELECT sq.student_id FROM served_questions sq
                  LEFT JOIN run_answers a ON a.run_id = sq.run_id AND a.student_id = sq.student_id
                       AND a.question_id = sq.question_id
                  WHERE sq.run_id = ? AND sq.lap = ?
                  GROUP BY sq.student_id HAVING COUNT(*) = COUNT(a.question_id)) done""",
                Integer.class, runId, lap);
    }
}
