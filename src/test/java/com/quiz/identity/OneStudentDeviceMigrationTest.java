package com.quiz.identity;

import com.quiz.MariaDbTestBase;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B48: V17 run against a database seeded at V16. A student with 3 passkeys keeps only the oldest and is signed out;
 * a student with one passkey keeps it and stays signed in; lecturers are untouched. Uses its own database inside the
 * shared container, so the app's schema isn't affected.
 */
class OneStudentDeviceMigrationTest {

    private static final String DB = "b48_migration";
    private static JdbcTemplate jdbc;
    private static long trimmed;
    private static long single;

    @BeforeAll
    static void migrateASeededV16Database() throws Exception {
        String rootUrl = MariaDbTestBase.MARIADB.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/$1");
        try (Connection root = DriverManager.getConnection(rootUrl, "root", MariaDbTestBase.MARIADB.getPassword());
             Statement st = root.createStatement()) {
            st.execute("CREATE DATABASE " + DB + " CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
            st.execute("GRANT ALL ON " + DB + ".* TO '" + MariaDbTestBase.MARIADB.getUsername() + "'@'%'");
        }
        DriverManagerDataSource source = new DriverManagerDataSource(
                MariaDbTestBase.MARIADB.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + DB + "$1"),
                MariaDbTestBase.MARIADB.getUsername(), MariaDbTestBase.MARIADB.getPassword());
        jdbc = new JdbcTemplate(source);
        flyway(source, "16").migrate();

        trimmed = student("10001", "sub-trimmed");
        single = student("10002", "sub-single");
        // same created_at for the two oldest: the lower id is the one kept
        passkey(trimmed, "cred-new", "2026-12-10 09:00:00");
        passkey(trimmed, "cred-old-a", "2026-01-05 08:00:00");
        passkey(trimmed, "cred-old-b", "2026-01-05 08:00:00");
        passkey(single, "cred-only", "2026-03-01 10:00:00");
        session("STUDENT", trimmed, "fam-trimmed", "a");
        session("STUDENT", single, "fam-single", "b");
        session("LECTURER", trimmed, "fam-lecturer", "c");   // a lecturer with the same id is not a student

        flyway(source, "17").migrate();
    }

    private static Flyway flyway(DriverManagerDataSource source, String target) {
        return Flyway.configure().dataSource(source).locations("classpath:db/migration").target(target).load();
    }

    private static long student(String index, String sub) {
        jdbc.update("INSERT INTO students (index_number, google_sub, display_name, linked_at) VALUES (?, ?, 'S', NOW())",
                index, sub);
        return jdbc.queryForObject("SELECT id FROM students WHERE index_number = ?", Long.class, index);
    }

    private static void passkey(long studentId, String credential, String createdAt) {
        jdbc.update("INSERT INTO passkeys (student_id, credential_id, attested_credential, label, created_at) "
                + "VALUES (?, ?, x'00', 'Phone', ?)", studentId, credential, createdAt);
    }

    private static void session(String ownerType, long ownerId, String family, String hashChar) {
        jdbc.update("INSERT INTO refresh_tokens (owner_type, owner_id, family_id, token_hash, passkey_verified, expires_at) "
                + "VALUES (?, ?, ?, ?, TRUE, DATE_ADD(NOW(), INTERVAL 1 DAY))", ownerType, ownerId, family,
                hashChar.repeat(64));
    }

    private static boolean revoked(String family) {
        return jdbc.queryForObject("SELECT revoked_at IS NOT NULL FROM refresh_tokens WHERE family_id = ?",
                Boolean.class, family);
    }

    @Test
    void keepsOnlyTheOldestPasskeyOfEachStudent() {
        assertThat(jdbc.queryForList("SELECT credential_id FROM passkeys WHERE student_id = ?", String.class, trimmed))
                .containsExactly("cred-old-a");
        assertThat(jdbc.queryForList("SELECT credential_id FROM passkeys WHERE student_id = ?", String.class, single))
                .containsExactly("cred-only");
    }

    @Test
    void signsOutOnlyTheTrimmedStudents() {
        assertThat(revoked("fam-trimmed")).isTrue();
        assertThat(revoked("fam-single")).isFalse();
        assertThat(revoked("fam-lecturer")).isFalse();
    }

    @Test
    void auditsOneSystemRowPerTrimmedStudent() {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT actor_type, actor_id, target, JSON_VALUE(details, '$.removed') AS removed FROM audit_log "
                        + "WHERE action = 'student.passkeys_trimmed'");
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst()).containsEntry("actor_type", "SYSTEM").containsEntry("target", "student:" + trimmed)
                .containsEntry("removed", "2");
        assertThat(rows.getFirst().get("actor_id")).isNull();
    }
}
