package com.quiz.quiz;

import com.quiz.course.CourseAccess;

import com.quiz.quiz.QuizDtos.LapSetting;
import com.quiz.quiz.QuizDtos.LapSummary;
import com.quiz.quiz.QuizDtos.QuizQuestion;
import com.quiz.quiz.QuizDtos.QuizSummary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** SQL for quizzes, their lap settings and questions. Deleted questions are hidden (kept for run reports). */
@Repository
public class QuizRepository {

    /** Who owns a quiz, through its course. */
    public record QuizOwner(long quizId, long courseId, String status, int version) {
    }

    /** Question columns as stored. Options are kept as a JSON object {"A": …, "D": …}. */
    public record QuestionRow(long id, int lap, int position, String topic, String text, List<String> options,
                              String correct, String explanation, int seconds, String status, boolean aiGenerated) {
    }

    static final String OPTIONS_COLUMNS = "JSON_VALUE(q.options, '$.A') AS oa, JSON_VALUE(q.options, '$.B') AS ob, "
            + "JSON_VALUE(q.options, '$.C') AS oc, JSON_VALUE(q.options, '$.D') AS od";

    static List<String> options(ResultSet rs) throws SQLException {
        return List.of(rs.getString("oa"), rs.getString("ob"), rs.getString("oc"), rs.getString("od"));
    }

    private static final RowMapper<QuestionRow> QUESTION = (rs, n) -> new QuestionRow(rs.getLong("id"),
            rs.getInt("lap"), rs.getInt("position"), rs.getString("topic"), rs.getString("text"), options(rs),
            rs.getString("correct_option"), rs.getString("explanation"), rs.getInt("seconds"), rs.getString("status"),
            rs.getBoolean("ai_generated"));

    private final JdbcTemplate jdbc;

    public QuizRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean courseExists(long courseId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM courses WHERE id = ?)",
                Boolean.class, courseId));
    }

    public Optional<QuizOwner> owner(long quizId) {
        return jdbc.query("""
                SELECT q.id, q.course_id, q.status, q.version FROM quizzes q WHERE q.id = ?""",
                (rs, n) -> new QuizOwner(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getInt(4)),
                quizId).stream().findFirst();
    }

    public Optional<String> title(long quizId) {
        return jdbc.queryForList("SELECT title FROM quizzes WHERE id = ?", String.class, quizId).stream().findFirst();
    }

    // ── summaries ──

    private static final String SUMMARY_SELECT = """
            SELECT q.id, q.course_id, c.code AS course_code, q.title, q.status, q.randomise, q.instant_feedback,
                   q.lap_mode, q.ai_coach, q.default_seconds,
                   q.version, q.updated_at
            FROM quizzes q JOIN courses c ON c.id = q.course_id""";

    private record Head(long id, long courseId, String courseCode, String title, String status, boolean randomise,
                        boolean instantFeedback, String lapMode, String aiCoach, int defaultSeconds, int version,
                        String updatedAt) {
    }

    private static final RowMapper<Head> HEAD = (rs, n) -> new Head(rs.getLong("id"), rs.getLong("course_id"),
            rs.getString("course_code"), rs.getString("title"), rs.getString("status"), rs.getBoolean("randomise"),
            rs.getBoolean("instant_feedback"), rs.getString("lap_mode"), rs.getString("ai_coach"),
            rs.getInt("default_seconds"), rs.getInt("version"), rs.getTimestamp("updated_at").toInstant().toString());

    /** {@code lecturerId} null for an admin, else the courses that lecturer teaches. Most recently updated first. */
    public List<QuizSummary> list(Long lecturerId, Long courseId) {
        StringBuilder sql = new StringBuilder(SUMMARY_SELECT).append(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (lecturerId != null) {
            sql.append(" AND ").append(CourseAccess.teachesClause("q.course_id"));
            args.add(lecturerId);
        }
        if (courseId != null) {
            sql.append(" AND q.course_id = ?");
            args.add(courseId);
        }
        sql.append(" ORDER BY q.updated_at DESC, q.id DESC");
        return jdbc.query(sql.toString(), HEAD, args.toArray()).stream().map(this::summary).toList();
    }

    public Optional<QuizSummary> summary(long quizId) {
        return head(quizId).map(this::summary);
    }

    private Optional<Head> head(long quizId) {
        return jdbc.query(SUMMARY_SELECT + " WHERE q.id = ?", HEAD, quizId).stream().findFirst();
    }

    private QuizSummary summary(Head h) {
        List<LapSummary> laps = laps(h.id());
        int questions = laps.stream().mapToInt(LapSummary::questionCount).sum();
        int approved = laps.stream().mapToInt(LapSummary::approvedCount).sum();
        return new QuizSummary(String.valueOf(h.id()), String.valueOf(h.courseId()), h.courseCode(), h.title(),
                h.status(), h.randomise(), h.instantFeedback(), h.lapMode(), h.aiCoach(), laps, questions,
                questions - approved,
                h.updatedAt());
    }

    public List<LapSummary> laps(long quizId) {
        return jdbc.query("""
                SELECT l.lap, l.questions_per_student,
                       (SELECT COUNT(*) FROM questions q WHERE q.quiz_id = l.quiz_id AND q.lap = l.lap
                          AND q.deleted_at IS NULL) AS question_count,
                       (SELECT COUNT(*) FROM questions q WHERE q.quiz_id = l.quiz_id AND q.lap = l.lap
                          AND q.deleted_at IS NULL AND q.status = 'approved') AS approved_count
                FROM quiz_laps l WHERE l.quiz_id = ? ORDER BY l.lap""",
                (rs, n) -> new LapSummary(rs.getInt("lap"), rs.getObject("questions_per_student", Integer.class),
                        rs.getInt("question_count"), rs.getInt("approved_count")), quizId);
    }

    public Optional<QuizDtos.Quiz> quiz(long quizId) {
        return head(quizId).map(h -> {
            QuizSummary s = summary(h);
            List<QuizQuestion> questions = questions(quizId).stream().map(q -> new QuizQuestion(String.valueOf(q.id()),
                    q.lap(), q.position(), q.topic(), q.text(), q.options(), q.correct(), q.explanation(), q.seconds(),
                    q.status(), q.aiGenerated())).toList();
            return new QuizDtos.Quiz(s.id(), s.courseId(), s.courseCode(), s.title(), s.status(), s.randomise(),
                    s.instantFeedback(), s.lapMode(), s.aiCoach(), s.laps(), s.questionCount(), s.draftCount(),
                    s.updatedAt(),
                    h.defaultSeconds(), h.version(),
                    questions);
        });
    }

    /** Live questions in lap and position order. */
    public List<QuestionRow> questions(long quizId) {
        return jdbc.query("SELECT q.id, q.lap, q.position, q.topic, q.text, " + OPTIONS_COLUMNS
                + ", q.correct_option, q.explanation, q.seconds, q.status, q.ai_generated FROM questions q "
                + "WHERE q.quiz_id = ? AND q.deleted_at IS NULL ORDER BY q.lap, q.position", QUESTION, quizId);
    }

    // ── writes ──

    public long insertQuiz(long courseId, String title, String status, boolean randomise, boolean instantFeedback,
                           int defaultSeconds) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    INSERT INTO quizzes (title, owner, course_id, status, randomise, instant_feedback,
                                         default_seconds, updated_at)
                    VALUES (?, '', ?, ?, ?, ?, ?, CURRENT_TIMESTAMP(3))""", Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, title);
            ps.setLong(2, courseId);
            ps.setString(3, status);
            ps.setBoolean(4, randomise);
            ps.setBoolean(5, instantFeedback);
            ps.setInt(6, defaultSeconds);
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    /** B56: how laps after the first open (auto or lecturer). */
    public void setLapMode(long quizId, String lapMode) {
        jdbc.update("UPDATE quizzes SET lap_mode = ? WHERE id = ?", lapMode, quizId);
    }

    /** B60: when the AI coach writes notes (off, questions, end, both). */
    public void setAiCoach(long quizId, String aiCoach) {
        jdbc.update("UPDATE quizzes SET ai_coach = ? WHERE id = ?", aiCoach, quizId);
    }

    /** Updates the settings if {@code version} still matches; returns false on a stale version. */
    public boolean updateQuiz(long quizId, int version, long courseId, String title, String status, boolean randomise,
                              boolean instantFeedback, int defaultSeconds) {
        return jdbc.update("""
                UPDATE quizzes SET course_id = ?, title = ?, status = ?, randomise = ?, instant_feedback = ?,
                       default_seconds = ?, version = version + 1, updated_at = CURRENT_TIMESTAMP(3)
                WHERE id = ? AND version = ?""", courseId, title, status, randomise, instantFeedback, defaultSeconds,
                quizId, version) == 1;
    }

    public void touch(long quizId) {
        jdbc.update("UPDATE quizzes SET version = version + 1, updated_at = CURRENT_TIMESTAMP(3) WHERE id = ?", quizId);
    }

    public void replaceLaps(long quizId, List<LapSetting> laps) {
        jdbc.update("DELETE FROM quiz_laps WHERE quiz_id = ?", quizId);
        jdbc.batchUpdate("INSERT INTO quiz_laps (quiz_id, lap, questions_per_student) VALUES (?, ?, ?)",
                laps.stream().map(l -> new Object[]{quizId, l.lap(), l.questionsPerStudent()}).toList());
    }

    /** Ids of the quiz's live questions with whether each was AI-generated. */
    public Map<Long, Boolean> liveQuestionIds(long quizId) {
        return jdbc.query("SELECT id, ai_generated FROM questions WHERE quiz_id = ? AND deleted_at IS NULL",
                (rs, n) -> Map.entry(rs.getLong(1), rs.getBoolean(2)), quizId).stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** Hides questions (kept for reports) and frees their positions. */
    public void hideQuestions(List<Long> ids) {
        jdbc.batchUpdate("UPDATE questions SET deleted_at = CURRENT_TIMESTAMP(3), position = -id WHERE id = ?",
                ids.stream().map(id -> new Object[]{id}).toList());
    }

    /** Moves live positions out of the way so they can be renumbered without unique-key clashes. */
    public void parkPositions(long quizId) {
        jdbc.update("UPDATE questions SET position = position + 100000 WHERE quiz_id = ? AND deleted_at IS NULL",
                quizId);
    }

    public void updateQuestion(long id, int lap, int position, String topic, String text, List<String> options,
                               String correct, String explanation, int seconds, boolean approve) {
        jdbc.update("""
                UPDATE questions SET lap = ?, position = ?, topic = ?, text = ?,
                       options = JSON_OBJECT('A', ?, 'B', ?, 'C', ?, 'D', ?), correct_option = ?, explanation = ?,
                       seconds = ?, status = IF(?, 'approved', status)
                WHERE id = ?""", lap, position, topic, text, options.get(0), options.get(1), options.get(2),
                options.get(3), correct, explanation, seconds, approve, id);
    }

    public void insertQuestion(long quizId, int lap, int position, String topic, String text, List<String> options,
                               String correct, String explanation, int seconds) {
        jdbc.update("""
                INSERT INTO questions (quiz_id, lap, position, topic, text, options, correct_option, seconds,
                                       explanation, status, ai_generated)
                VALUES (?, ?, ?, ?, ?, JSON_OBJECT('A', ?, 'B', ?, 'C', ?, 'D', ?), ?, ?, ?, 'approved', FALSE)""",
                quizId, lap, position, topic, text, options.get(0), options.get(1), options.get(2), options.get(3),
                correct, seconds, explanation);
    }

    public void approve(long quizId, List<Long> ids) {
        jdbc.batchUpdate("UPDATE questions SET status = 'approved' WHERE quiz_id = ? AND id = ? AND deleted_at IS NULL",
                ids.stream().map(id -> new Object[]{quizId, id}).toList());
    }

    public boolean hasRuns(long quizId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM quiz_runs WHERE quiz_id = ?)",
                Boolean.class, quizId));
    }

    public boolean hasLiveRun(long quizId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM quiz_runs WHERE quiz_id = ? "
                + "AND ended_at IS NULL)", Boolean.class, quizId));
    }

    /** Only for a quiz that has never run (see hasRuns). */
    public void delete(long quizId) {
        jdbc.update("DELETE FROM questions WHERE quiz_id = ?", quizId);
        jdbc.update("DELETE FROM quizzes WHERE id = ?", quizId);
    }

    /** B65: whether this staff account is a teaching assistant. */
    public boolean isAssistant(long staffId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM lecturers WHERE id = ? "
                + "AND role = 'TA')", Boolean.class, staffId));
    }

    /** B65: whether any of these questions was written by the AI. */
    public boolean anyAiGenerated(List<Long> questionIds) {
        if (questionIds.isEmpty()) {
            return false;
        }
        String marks = String.join(",", java.util.Collections.nCopies(questionIds.size(), "?"));
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM questions WHERE id IN ("
                + marks + ") AND ai_generated = TRUE)", Boolean.class, questionIds.toArray()));
    }
}
