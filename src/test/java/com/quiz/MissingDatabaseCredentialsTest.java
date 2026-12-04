package com.quiz;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * With DB_URL set but DB_USER / DB_PASSWORD missing, there is no fallback account: the startup check
 * names the missing variables and stops the app before it tries to log in.
 */
class MissingDatabaseCredentialsTest {

    @Test
    void startupFailsWithoutUserAndPassword() {
        assumeTrue(System.getenv("DB_USER") == null && System.getenv("DB_PASSWORD") == null,
                "DB_USER / DB_PASSWORD are set in this environment");
        SpringApplication app = new SpringApplication(QuizApplication.class);
        assertThatThrownBy(() -> app.run("--server.port=0",
                "--spring.datasource.url=" + MariaDbTestBase.MARIADB.getJdbcUrl(),
                "--app.jwt.secret=" + MariaDbTestBase.TEST_JWT_SECRET).close())
                .hasStackTraceContaining("missing required environment variables: DB_USER, DB_PASSWORD");
    }
}
