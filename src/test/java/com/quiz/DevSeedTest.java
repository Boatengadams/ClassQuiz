package com.quiz;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** Under the dev profile the sample data is loaded after Flyway; loading it again is harmless. */
@ActiveProfiles("dev")
class DevSeedTest extends MariaDbTestBase {

    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;

    @Test
    void loadsSampleDataUnderDevProfile() {
        Long quiz = jdbc.queryForObject("SELECT MIN(q.id) FROM quizzes q JOIN courses c ON c.id = q.course_id "
                + "WHERE c.code = 'DEV101' AND q.title = 'Intro to Operating Systems'", Long.class);
        assertThat(quiz).isNotNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM questions WHERE quiz_id = ?", Integer.class, quiz))
                .isEqualTo(6);
        assertThat(jdbc.queryForObject("SELECT status FROM quizzes WHERE id = ?", String.class, quiz)).isEqualTo("ready");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quiz_laps WHERE quiz_id = ?", Integer.class, quiz))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM course_lecturers cl JOIN courses c ON c.id = cl.course_id "
                + "JOIN lecturers l ON l.id = cl.lecturer_id WHERE l.email = 'lecturer@classquiz.local' "
                + "AND c.code = 'DEV101'", Integer.class)).isEqualTo(1);
    }

    @Test
    void lecturerPasswordIsABcryptHashOfTheDocumentedDevPassword() {
        String hash = jdbc.queryForObject("SELECT password_hash FROM lecturers WHERE email = 'lecturer@classquiz.local'",
                String.class);
        assertThat(hash).matches("\\{bcrypt}\\$2[aby]\\$\\d{2}\\$.{53}");
        // the dev-only password documented under B3 in TASKS.md
        assertThat(TestAuth.ENCODER.matches("dev-lecturer-pass-1", hash)).isTrue();
        assertThat(jdbc.queryForObject("SELECT role FROM lecturers WHERE email = 'lecturer@classquiz.local'",
                String.class)).isEqualTo("LECTURER");
    }

    @Test
    void seedFileHasNoPlaintextPassword() throws Exception {
        String seed = Files.readString(Path.of("db/seed.sql"));
        assertThat(seed).doesNotContain("{noop}").doesNotContain("changeme").doesNotContain("USE ")
                .doesNotContain("dev-lecturer-pass-1");
    }

    @Test
    void runningTheSeedAgainAddsNothing() {
        int before = jdbc.queryForObject("SELECT COUNT(*) FROM questions", Integer.class);
        new ResourceDatabasePopulator(new FileSystemResource("db/seed.sql")).execute(dataSource);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM questions", Integer.class)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM lecturers WHERE email = 'lecturer@classquiz.local'", Integer.class))
                .isEqualTo(1);
    }
}
