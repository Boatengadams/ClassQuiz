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
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM questions WHERE quiz_id = 1", Integer.class)).isEqualTo(6);
        assertThat(jdbc.queryForObject("SELECT pin FROM sessions WHERE id = 1", String.class)).isEqualTo("123456");
    }

    @Test
    void lecturerPasswordIsABcryptHash() {
        String hash = jdbc.queryForObject("SELECT password_hash FROM lecturers WHERE username = 'lecturer'", String.class);
        assertThat(hash).matches("\\{bcrypt}\\$2[aby]\\$\\d{2}\\$.{53}");
    }

    @Test
    void seedFileHasNoPlaintextPassword() throws Exception {
        String seed = Files.readString(Path.of("db/seed.sql"));
        assertThat(seed).doesNotContain("{noop}").doesNotContain("changeme").doesNotContain("USE ");
    }

    @Test
    void runningTheSeedAgainAddsNothing() {
        int before = jdbc.queryForObject("SELECT COUNT(*) FROM questions", Integer.class);
        new ResourceDatabasePopulator(new FileSystemResource("db/seed.sql")).execute(dataSource);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM questions", Integer.class)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM lecturers WHERE username = 'lecturer'", Integer.class))
                .isEqualTo(1);
    }
}
