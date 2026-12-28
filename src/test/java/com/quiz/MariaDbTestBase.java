package com.quiz;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.mariadb.MariaDBContainer;

import java.util.Map;

/**
 * Base class for every test that needs the database.
 * One MariaDB 11 LTS container is started for the whole test run and shared by all test classes;
 * Flyway builds its schema when the first application context starts. The data directory is a
 * tmpfs (in memory), so the tests write nothing to disk.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
public abstract class MariaDbTestBase {

    public static final MariaDBContainer MARIADB = new MariaDBContainer("mariadb:11.4")
            .withTmpFs(Map.of("/var/lib/mysql", "rw"))
            .withCommand("--innodb-log-file-size=16M", "--innodb-buffer-pool-size=64M");

    static {
        MARIADB.start();   // stopped by Testcontainers when the JVM exits
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MARIADB::getJdbcUrl);
        registry.add("spring.datasource.username", MARIADB::getUsername);
        registry.add("spring.datasource.password", MARIADB::getPassword);
        securityProperties(registry);
    }

    /** Test-only security settings (B3): a JWT key and the first admin. Never used outside tests. */
    public static final String TEST_JWT_SECRET = "test-only-jwt-secret-0123456789-abcdefghijklmnop";
    public static final String TEST_ADMIN_EMAIL = "admin@test.local";
    public static final String TEST_ADMIN_PASSWORD = "admin-test-password";

    public static void securityProperties(DynamicPropertyRegistry registry) {
        registry.add("app.jwt.secret", () -> TEST_JWT_SECRET);
        registry.add("app.admin.email", () -> TEST_ADMIN_EMAIL);
        registry.add("app.admin.initial-password", () -> TEST_ADMIN_PASSWORD);
        // B9/B66: a fake key so the default (Claude) generator can be built; AI tests replace the generator.
        registry.add("app.ai.anthropic-api-key", () -> "test-only-anthropic-key");
        // B60: the AI coach's background pass never runs in tests (tests call CoachService.run themselves), so a
        // stubbed provider in one test is never called by a quiz another test left behind
        registry.add("app.ai.coach-tick-ms", () -> "86400000");
    }
}
