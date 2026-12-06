package com.quiz;

import com.quiz.common.JwtService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.UUID;

/** Test helpers: accounts and bearer tokens without going through the sign-in routes. */
public final class TestAuth {

    public static final PasswordEncoder ENCODER = PasswordEncoderFactories.createDelegatingPasswordEncoder();

    private TestAuth() {
    }

    public static String bearer(JwtService jwt, long id, String role) {
        return "Bearer " + jwt.issue(String.valueOf(id), "LECTURER", role, false).value();
    }

    public static String studentBearer(JwtService jwt) {
        return "Bearer " + jwt.issue("1", "STUDENT", "STUDENT", true).value();
    }

    public static long adminId(JdbcTemplate jdbc) {
        return jdbc.queryForObject("SELECT id FROM lecturers WHERE email = ?", Long.class, MariaDbTestBase.TEST_ADMIN_EMAIL);
    }

    public static String adminBearer(JwtService jwt, JdbcTemplate jdbc) {
        return bearer(jwt, adminId(jdbc), "ADMIN");
    }

    /** Inserts a lecturer with the given password and returns its id. */
    public static long createLecturer(JdbcTemplate jdbc, String email, String password) {
        jdbc.update("INSERT INTO lecturers (email, password_hash, display_name, role) VALUES (?, ?, ?, 'LECTURER')",
                email, ENCODER.encode(password), "Test Lecturer");
        return jdbc.queryForObject("SELECT id FROM lecturers WHERE email = ?", Long.class, email);
    }

    /** B14: makes the course's creator its lecturer (who teaches a course is in course_lecturers). */
    public static void teach(JdbcTemplate jdbc, String courseCode) {
        jdbc.update("INSERT IGNORE INTO course_lecturers (course_id, lecturer_id) "
                + "SELECT id, created_by FROM courses WHERE code = ?", courseCode);
    }

    public static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@uni.test";
    }
}
