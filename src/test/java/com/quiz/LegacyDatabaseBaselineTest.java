package com.quiz;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A database built by hand from the old db/schema.sql, holding data and no Flyway history table
 * (how every database looked before Flyway). Flyway must record it as baseline V1, must not run V1
 * against it, and must keep the data. Uses its own database inside the shared container.
 */
@SpringBootTest
class LegacyDatabaseBaselineTest {

    private static final String DB = "legacy_quizdb";

    static {
        String rootUrl = MariaDbTestBase.MARIADB.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/$1");
        try (Connection root = DriverManager.getConnection(rootUrl, "root", MariaDbTestBase.MARIADB.getPassword());
             Statement st = root.createStatement()) {
            st.execute("CREATE DATABASE " + DB + " CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
            st.execute("GRANT ALL ON " + DB + ".* TO '" + MariaDbTestBase.MARIADB.getUsername() + "'@'%'");
        } catch (Exception e) {
            throw new IllegalStateException("could not create the legacy database", e);
        }
        try (Connection c = DriverManager.getConnection(legacyUrl(), MariaDbTestBase.MARIADB.getUsername(),
                MariaDbTestBase.MARIADB.getPassword()); Statement st = c.createStatement()) {
            // the old way: run db/schema.sql by hand (minus CREATE DATABASE / USE, which name quizdb)
            String schema = new String(new FileSystemResource("db/schema.sql").getContentAsByteArray())
                    .replaceFirst("(?s)CREATE DATABASE IF NOT EXISTS quizdb.*?;", "")
                    .replaceFirst("USE quizdb;", "");
            ScriptUtils.executeSqlScript(c, new org.springframework.core.io.ByteArrayResource(schema.getBytes()));
            st.execute("INSERT INTO quizzes (id, title, owner) VALUES (7, 'Existing quiz', 'lecturer')");
            st.execute("INSERT INTO sessions (id, quiz_id, pin, unlock_code, laps) VALUES (3, 7, '654321', 'ABC123', 1)");
        } catch (Exception e) {
            throw new IllegalStateException("could not build the legacy database", e);
        }
    }

    private static String legacyUrl() {
        return MariaDbTestBase.MARIADB.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + DB + "$1");
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", LegacyDatabaseBaselineTest::legacyUrl);
        registry.add("spring.datasource.username", MariaDbTestBase.MARIADB::getUsername);
        registry.add("spring.datasource.password", MariaDbTestBase.MARIADB::getPassword);
        MariaDbTestBase.securityProperties(registry);
    }

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void recordsExistingSchemaAsBaselineWithoutRunningV1() {
        List<Map<String, Object>> history = jdbc.queryForList(
                "SELECT version, type FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank");
        assertThat(history).extracting(r -> r.get("version"))
                .containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15", "16", "17", "18", "19", "20", "21", "22", "23", "24", "25", "26", "27", "28", "29", "30");
        assertThat(history.getFirst().get("type")).isEqualTo("BASELINE");
        assertThat(history.get(1).get("type")).isEqualTo("SQL");
    }

    @Test
    void keepsExistingData() {
        assertThat(jdbc.queryForObject("SELECT title FROM quizzes WHERE id = 7", String.class))
                .isEqualTo("Existing quiz");
        assertThat(jdbc.queryForObject("SELECT pin FROM sessions WHERE id = 3", String.class))
                .isEqualTo("654321");
    }

    @Test
    void doesNotLoadTheDevSeedOutsideTheDevProfile() {
        // this context runs under the default profile on its own database; the only account is the first
        // admin created from the (test) ADMIN_EMAIL, never the dev lecturer
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM lecturers WHERE role = 'LECTURER'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM lecturers WHERE role = 'ADMIN'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quizzes WHERE id = 1", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quizzes", Integer.class)).isEqualTo(1);
    }
}
