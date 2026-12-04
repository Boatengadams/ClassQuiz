package com.quiz;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Configuration rules from B1 that need no database. */
class ConfigurationTest {

    @Test
    void databaseSettingsComeOnlyFromTheEnvironment() throws Exception {
        Properties p = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application.properties"));
        assertThat(p.getProperty("spring.datasource.url")).isEqualTo("${DB_URL}");
        assertThat(p.getProperty("spring.datasource.username")).isEqualTo("${DB_USER}");
        assertThat(p.getProperty("spring.datasource.password")).isEqualTo("${DB_PASSWORD}");
    }

    @Test
    void hidesErrorMessagesAndUsesVirtualThreads() throws Exception {
        Properties p = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application.properties"));
        assertThat(p.getProperty("server.error.include-message")).isEqualTo("never");
        assertThat(p.getProperty("spring.threads.virtual.enabled")).isEqualTo("true");
    }

    @Test
    void devProfileIsASeparateDocument() throws Exception {
        // Boot ignores a #--- separator that has a comment line right before or after it,
        // which would make the whole file apply only under the dev profile.
        java.util.List<String> lines = new String(new ClassPathResource("application.properties")
                .getContentAsByteArray()).lines().toList();
        int sep = lines.indexOf("#---");
        assertThat(sep).isPositive();
        assertThat(lines.get(sep - 1)).doesNotStartWith("#");
        assertThat(lines.get(sep + 1)).isEqualTo("spring.config.activate.on-profile=dev");
    }

    @Test
    void startupFailsWhenDatabaseVariablesAreMissing() {
        assumeTrue(System.getenv("DB_URL") == null && System.getenv("DB_USER") == null
                && System.getenv("DB_PASSWORD") == null, "DB_* variables are set in this environment");
        SpringApplication app = new SpringApplication(QuizApplication.class);
        // Fails before any connection attempt. Boot keeps the unresolved "${DB_URL}" as literal text,
        // so the error is "'url' must start with "jdbc"" rather than naming the variable.
        assertThatThrownBy(() -> app.run("--server.port=0").close())
                .hasStackTraceContaining("'url' must start with \"jdbc\"");
    }
}
