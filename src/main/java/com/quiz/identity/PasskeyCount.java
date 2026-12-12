package com.quiz.identity;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** How many passkeys a student has (at most {@link #MAX}: one device per student, B48). */
@Component
public class PasskeyCount {

    public static final int MAX = 1;

    private final JdbcTemplate jdbc;

    public PasskeyCount(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public int of(long studentId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM passkeys WHERE student_id = ?", Integer.class, studentId);
        return n == null ? 0 : n;
    }
}
