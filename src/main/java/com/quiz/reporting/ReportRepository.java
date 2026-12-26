package com.quiz.reporting;

import com.quiz.reporting.AttendanceSheet.Key;
import com.quiz.reporting.AttendanceSheet.Mark;
import com.quiz.reporting.AttendanceSheet.Session;
import com.quiz.reporting.AttendanceSheet.Student;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** SQL for the reports and the retention purge. Read-only except {@link #purgeLocations}. */
@Repository
class ReportRepository {

    record CourseRef(long id, String code) {
    }

    record RunRef(long id, long lectureSessionId, long courseId, String title, String courseCode,
                  Instant startedAt, Instant endedAt) {
    }

    /** One served question for one student, with the answer if there is one ({@code answered} false when none). */
    record Served(long studentId, long questionId, int lap, boolean answered, String chosen, boolean correct,
                  int timeMs) {
    }

    record QuestionInfo(long id, int lap, int position, String topic, String text, String correct) {
    }

    record Participant(long studentId, String name, String indexNumber) {
    }

    private final JdbcTemplate jdbc;

    ReportRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<CourseRef> course(long id) {
        return jdbc.query("SELECT id, code FROM courses WHERE id = ?",
                (rs, n) -> new CourseRef(rs.getLong(1), rs.getString(2)), id).stream().findFirst();
    }

    /** The course's lecture sessions opened in [from, to), oldest first. */
    List<Session> sessions(long courseId, Instant from, Instant to) {
        return jdbc.query("SELECT id, opens_at FROM lecture_sessions WHERE course_id = ? AND opens_at >= ? "
                        + "AND opens_at < ? ORDER BY opens_at, id",
                (rs, n) -> new Session(rs.getLong(1), rs.getTimestamp(2).toInstant()), courseId,
                Timestamp.from(from), Timestamp.from(to));
    }

    /** The register, by name, with the student behind each index number (null if none has signed in yet). */
    List<Student> register(long courseId) {
        return jdbc.query("""
                SELECT r.id, r.index_number, r.name, s.id AS student_id
                FROM register_rows r LEFT JOIN students s ON s.index_number = r.index_number
                WHERE r.course_id = ? ORDER BY r.name, r.index_number""",
                (rs, n) -> new Student(rs.getLong(1), rs.getString(2), rs.getString(3),
                        rs.getObject(4) == null ? null : rs.getLong(4)), courseId);
    }

    Map<Key, Mark> marks(List<Long> sessionIds) {
        Map<Key, Mark> marks = new HashMap<>();
        if (sessionIds.isEmpty()) {
            return marks;
        }
        String in = sessionIds.stream().map(id -> "?").collect(Collectors.joining(","));
        jdbc.query("SELECT lecture_session_id, student_id, status, source, flags FROM attendance "
                        + "WHERE lecture_session_id IN (" + in + ")",
                rs -> {
                    String flags = rs.getString("flags");
                    Set<String> set = flags == null || flags.isEmpty() ? Set.of()
                            : Set.copyOf(Arrays.asList(flags.split(",")));
                    marks.put(new Key(rs.getLong("lecture_session_id"), rs.getLong("student_id")),
                            new Mark(rs.getString("status"), rs.getString("source"), set));
                }, sessionIds.toArray());
        return marks;
    }

    Optional<RunRef> run(long runId) {
        return jdbc.query("""
                SELECT r.id, r.lecture_session_id, c.id AS course_id, q.title, c.code,
                       r.created_at, r.ended_at
                FROM quiz_runs r
                JOIN lecture_sessions ls ON ls.id = r.lecture_session_id
                JOIN courses c ON c.id = ls.course_id
                JOIN quizzes q ON q.id = r.quiz_id
                WHERE r.id = ?""",
                (rs, n) -> new RunRef(rs.getLong("id"), rs.getLong("lecture_session_id"), rs.getLong("course_id"),
                        rs.getString("title"), rs.getString("code"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("ended_at") == null ? null : rs.getTimestamp("ended_at").toInstant()),
                runId).stream().findFirst();
    }

    int checkedIn(long lectureSessionId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM attendance WHERE lecture_session_id = ? AND status = 'present'",
                Integer.class, lectureSessionId);
    }

    List<Served> served(long runId) {
        return jdbc.query("""
                SELECT sq.student_id, sq.question_id, sq.lap, a.question_id IS NOT NULL AS answered, a.chosen,
                       COALESCE(a.correct, FALSE) AS correct, COALESCE(a.time_ms, 0) AS time_ms
                FROM served_questions sq
                LEFT JOIN run_answers a ON a.run_id = sq.run_id AND a.student_id = sq.student_id
                                       AND a.question_id = sq.question_id
                WHERE sq.run_id = ?""",
                (rs, n) -> new Served(rs.getLong("student_id"), rs.getLong("question_id"), rs.getInt("lap"),
                        rs.getBoolean("answered"), rs.getString("chosen"), rs.getBoolean("correct"),
                        rs.getInt("time_ms")), runId);
    }

    /** The questions served in the run (deleted ones included: they were played). */
    List<QuestionInfo> questions(long runId) {
        return jdbc.query("""
                SELECT q.id, q.lap, q.position, q.topic, q.text, q.correct_option
                FROM questions q
                WHERE q.id IN (SELECT DISTINCT question_id FROM served_questions WHERE run_id = ?)
                ORDER BY q.lap, q.position, q.id""",
                (rs, n) -> new QuestionInfo(rs.getLong(1), rs.getInt(2), rs.getInt(3), rs.getString(4),
                        rs.getString(5), rs.getString(6)), runId);
    }

    /** Students with at least one answer, with their register name in the run's course (null if removed). */
    List<Participant> participants(long runId, long courseId) {
        return jdbc.query("""
                SELECT st.id, r.name, st.index_number
                FROM (SELECT DISTINCT student_id FROM run_answers WHERE run_id = ?) a
                JOIN students st ON st.id = a.student_id
                LEFT JOIN register_rows r ON r.course_id = ? AND r.index_number = st.index_number""",
                (rs, n) -> new Participant(rs.getLong(1), rs.getString(2), rs.getString(3)), runId, courseId);
    }

    /**
     * Clears the location of check-ins older than {@code before}: the rounded point, the accuracy and the
     * inside/outside result. The attendance mark, its flags and any manual reason stay.
     */
    int purgeLocations(Instant before) {
        return jdbc.update("""
                UPDATE attendance SET lat = NULL, lng = NULL, accuracy_m = NULL, inside_venue = NULL
                WHERE created_at < ? AND (lat IS NOT NULL OR lng IS NOT NULL OR accuracy_m IS NOT NULL
                                          OR inside_venue IS NOT NULL)""", Timestamp.from(before));
    }

    /** B65: true for a teaching assistant whose lecturer hasn't let them export. */
    public boolean isAssistantWithoutExport(long staffId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM lecturers WHERE id = ? "
                + "AND role = 'TA' AND may_export = FALSE)", Boolean.class, staffId));
    }
}
