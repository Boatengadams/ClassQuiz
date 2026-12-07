package com.quiz.attendance;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** A student's own courses and quiz runs (B17). SQL only; every query is scoped to the student's id. */
@Repository
class StudentHistoryRepository {

    record StudentCourse(String id, String code, String title, String term, List<String> lecturers, int lectures,
                         int attended) {
    }

    record StudentQuiz(String runId, String quizTitle, String courseCode, String courseTitle, String playedAt,
                       boolean ended, boolean answersReleased, int correct, int total) {
    }

    static final int MAX_QUIZZES = 100;

    private final JdbcTemplate jdbc;

    StudentHistoryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The courses whose register holds the student's linked index, by code. */
    List<StudentCourse> courses(long studentId) {
        record Row(long id, String code, String title, String term, int lectures, int attended) {
        }
        List<Row> rows = jdbc.query("""
                SELECT c.id, c.code, c.title, c.term,
                       (SELECT COUNT(*) FROM lecture_sessions ls WHERE ls.course_id = c.id) AS lectures,
                       (SELECT COUNT(*) FROM attendance a
                          JOIN lecture_sessions ls ON ls.id = a.lecture_session_id
                         WHERE ls.course_id = c.id AND a.student_id = s.id AND a.status = 'present') AS attended
                  FROM students s
                  JOIN register_rows r ON r.index_number = s.index_number
                  JOIN courses c ON c.id = r.course_id
                 WHERE s.id = ?
                 ORDER BY c.code, c.id""",
                (rs, n) -> new Row(rs.getLong("id"), rs.getString("code"), rs.getString("title"),
                        rs.getString("term"), rs.getInt("lectures"), rs.getInt("attended")),
                studentId);
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, List<String>> names = new HashMap<>();
        String marks = String.join(",", rows.stream().map(r -> "?").toList());
        jdbc.query("SELECT cl.course_id, l.display_name FROM course_lecturers cl JOIN lecturers l ON l.id = cl.lecturer_id "
                        + "WHERE cl.course_id IN (" + marks + ") ORDER BY l.display_name, l.id",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> names
                        .computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(rs.getString(2)),
                rows.stream().map(Row::id).toArray());
        return rows.stream().map(r -> new StudentCourse(String.valueOf(r.id()), r.code(), r.title(), r.term(),
                names.getOrDefault(r.id(), List.of()), r.lectures(), r.attended())).toList();
    }

    /** The runs the student was served questions in, newest first, with their own score. */
    List<StudentQuiz> quizzes(long studentId) {
        return jdbc.query("""
                SELECT qr.id, q.title AS quiz_title, c.code, c.title AS course_title, ls.opens_at,
                       qr.ended_at IS NOT NULL AS ended, qr.answers_released,
                       (SELECT COUNT(*) FROM run_answers ra
                         WHERE ra.run_id = qr.id AND ra.student_id = ? AND ra.correct) AS correct,
                       (SELECT COUNT(*) FROM served_questions sq
                         WHERE sq.run_id = qr.id AND sq.student_id = ?) AS total
                  FROM quiz_runs qr
                  JOIN quizzes q ON q.id = qr.quiz_id
                  JOIN lecture_sessions ls ON ls.id = qr.lecture_session_id
                  JOIN courses c ON c.id = ls.course_id
                 WHERE EXISTS (SELECT 1 FROM served_questions sq WHERE sq.run_id = qr.id AND sq.student_id = ?)
                 ORDER BY ls.opens_at DESC, qr.id DESC
                 LIMIT ?""",
                (rs, n) -> new StudentQuiz(String.valueOf(rs.getLong("id")), rs.getString("quiz_title"),
                        rs.getString("code"), rs.getString("course_title"),
                        iso(rs.getTimestamp("opens_at")), rs.getBoolean("ended"), rs.getBoolean("answers_released"),
                        rs.getInt("correct"), rs.getInt("total")),
                studentId, studentId, studentId, MAX_QUIZZES);
    }

    private static String iso(Timestamp t) {
        return t.toInstant().toString();
    }
}
