package com.quiz;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** On an empty database, Flyway runs every migration and creates every table the app uses. */
class FlywayMigrationTest extends MariaDbTestBase {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void appliesEveryMigrationToEmptyDatabase() {
        List<Map<String, Object>> history = jdbc.queryForList(
                "SELECT version, type, success FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank");
        assertThat(history).extracting(r -> r.get("version")).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10",
                "11", "12", "13", "14", "15", "16", "17", "18", "19", "20", "21", "22", "23", "24", "25", "26", "27", "28", "29", "30");
        assertThat(history).allSatisfy(r -> {
            assertThat(r.get("type")).isEqualTo("SQL");
            assertThat(r.get("success")).isIn(true, 1);
        });
    }

    @Test
    void v12AddsClassesAndMarksTheRegisterRowsAClassAdded() {
        assertThat(jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE() "
                + "AND table_name IN ('classes', 'class_members', 'class_courses')", String.class))
                .containsExactlyInAnyOrder("classes", "class_members", "class_courses");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() "
                + "AND table_name = 'register_rows' AND column_name = 'class_id' AND is_nullable = 'YES'", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void v11AddsCourseLecturersAndADefaultRoom() {
        List<String> columns = jdbc.queryForList("SELECT column_name FROM information_schema.columns "
                + "WHERE table_schema = DATABASE() AND table_name = 'courses'", String.class);
        assertThat(columns).contains("created_by", "venue_id").doesNotContain("lecturer_id");
        assertThat(jdbc.queryForList("SELECT column_name FROM information_schema.columns "
                + "WHERE table_schema = DATABASE() AND table_name = 'course_lecturers'", String.class))
                .contains("course_id", "lecturer_id");
    }

    @Test
    void v8AddsTheAiUsageCounterAndGenerationLog() {
        List<String> tables = jdbc.queryForList("SELECT table_name FROM information_schema.tables "
                + "WHERE table_schema = DATABASE() AND table_name IN ('ai_usage', 'ai_generations')", String.class);
        assertThat(tables).containsExactlyInAnyOrder("ai_usage", "ai_generations");
    }

    @Test
    void v2MovesLecturersToEmailWithRoles() {
        List<String> columns = jdbc.queryForList("SELECT column_name FROM information_schema.columns "
                + "WHERE table_schema = DATABASE() AND table_name = 'lecturers'", String.class);
        assertThat(columns).contains("email", "role", "password_hash").doesNotContain("username");
    }

    @Test
    void createsEveryTable() {
        List<String> tables = jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()", String.class);
        assertThat(tables).contains("quizzes", "questions", "sessions", "participants", "answers",
                "scores", "ai_report", "lecturers", "invites", "refresh_tokens", "audit_log", "quiz_laps", "quiz_runs",
                "served_laps", "served_questions", "run_answers").doesNotContain("question_stats");
    }

    @Test
    void keepsConstraintsFromTheOldSchema() {
        jdbc.update("INSERT INTO quizzes (id, title, owner) VALUES (900, 'T', 'o')");
        try {
            // chk_correct only allows A-D
            assertThatThrownBy(() -> jdbc.update(
                    "INSERT INTO questions (quiz_id, lap, position, text, options, correct_option) "
                            + "VALUES (900, 1, 1, 'q', JSON_OBJECT('A','a'), 'E')"))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.update("DELETE FROM quizzes WHERE id = 900");
        }
    }

    @Test
    void v1IsTheOldSchemaWithoutCreateDatabaseOrUse() throws Exception {
        String v1 = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/db/migration/V1__baseline.sql"));
        String schema = java.nio.file.Files.readString(java.nio.file.Path.of("db/schema.sql"));
        assertThat(stripComments(v1)).isEqualTo(stripComments(schema
                .replaceFirst("(?s)CREATE DATABASE IF NOT EXISTS quizdb.*?;", "")
                .replaceFirst("USE quizdb;", "")));
        assertThat(stripComments(v1)).doesNotContainIgnoringCase("CREATE DATABASE").doesNotContain("USE ");
    }

    private static String stripComments(String sql) {
        return sql.replaceAll("(?m)^--.*$", "").replaceAll("\\s+", " ").trim();
    }
}
