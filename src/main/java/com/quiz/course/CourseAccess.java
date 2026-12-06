package com.quiz.course;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Who may manage a course (B14): an admin, or any lecturer in {@code course_lecturers}. Every area that belongs to a
 * course (register, quizzes, lectures, live view, reports, AI) asks here.
 */
@Component
public class CourseAccess {

    private final JdbcTemplate jdbc;

    public CourseAccess(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** True when the lecturer is one of the course's lecturers. */
    public boolean teaches(long lecturerId, long courseId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM course_lecturers WHERE course_id = ? AND lecturer_id = ?)",
                Boolean.class, courseId, lecturerId));
    }

    /** An admin manages every course; a lecturer only the ones they teach. */
    public boolean canManage(boolean admin, long callerId, long courseId) {
        return admin || teaches(callerId, courseId);
    }

    /** True when at least one lecturer teaches both courses. */
    public boolean shareALecturer(long courseA, long courseB) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM course_lecturers a JOIN course_lecturers b ON b.lecturer_id = a.lecturer_id
                               WHERE a.course_id = ? AND b.course_id = ?)""", Boolean.class, courseA, courseB));
    }

    /**
     * A SQL condition "the lecturer bound to the next {@code ?} teaches the course in {@code courseColumn}".
     * {@code courseColumn} is a fixed column name chosen in code, never user input.
     */
    public static String teachesClause(String courseColumn) {
        return "EXISTS (SELECT 1 FROM course_lecturers cl WHERE cl.course_id = " + courseColumn
                + " AND cl.lecturer_id = ?)";
    }
}
