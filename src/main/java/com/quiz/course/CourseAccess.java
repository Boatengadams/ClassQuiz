package com.quiz.course;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Who may manage a course (B14): an admin, any lecturer in {@code course_lecturers}, or (B46) a teaching assistant
 * their lecturer ticked on it, while that lecturer still teaches it. Both come from the {@code course_staff} view.
 * Every area that belongs to a course (register, quizzes, lectures, live view, reports, AI) asks here.
 */
@Component
public class CourseAccess {

    private final JdbcTemplate jdbc;

    public CourseAccess(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** True when the staff account is one of the course's lecturers or an active TA on it. */
    public boolean teaches(long lecturerId, long courseId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM course_staff WHERE course_id = ? AND staff_id = ?)",
                Boolean.class, courseId, lecturerId));
    }

    /**
     * B46: whose AI allowance (daily attempts and monthly cap) a staff account spends: a TA spends their lecturer's,
     * everyone else their own.
     */
    public long allowanceOwner(long staffId) {
        return jdbc.query("SELECT lecturer_id FROM lecturers WHERE id = ? AND role = 'TA' AND lecturer_id IS NOT NULL",
                (rs, n) -> rs.getLong(1), staffId).stream().findFirst().orElse(staffId);
    }

    /** An admin manages every course; a lecturer or TA only the ones they teach or help on. */
    public boolean canManage(boolean admin, long callerId, long courseId) {
        return admin || teaches(callerId, courseId);
    }

    /**
     * A SQL condition "the lecturer or TA bound to the next {@code ?} teaches the course in {@code courseColumn}".
     * {@code courseColumn} is a fixed column name chosen in code, never user input.
     */
    public static String teachesClause(String courseColumn) {
        return "EXISTS (SELECT 1 FROM course_staff cs WHERE cs.course_id = " + courseColumn
                + " AND cs.staff_id = ?)";
    }
}
