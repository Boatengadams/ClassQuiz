package com.quiz.common;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Stops startup with a clear message naming every missing required environment variable. It runs as a
 * bean factory post-processor, so before any bean is created: nothing has connected to the database yet.
 */
@Component
public class RequiredEnvironmentCheck implements BeanFactoryPostProcessor, EnvironmentAware, Ordered {

    /** Property → the environment variable that feeds it (see application.properties). */
    static final Map<String, String> REQUIRED = new LinkedHashMap<>();

    static {
        REQUIRED.put("spring.datasource.url", "DB_URL");
        REQUIRED.put("spring.datasource.username", "DB_USER");
        REQUIRED.put("spring.datasource.password", "DB_PASSWORD");
        REQUIRED.put("app.jwt.secret", "JWT_SECRET");
    }

    /** AI provider → its key's environment variable and property. Only the chosen provider's key is required. */
    static final Map<String, String> AI_KEYS = Map.of("gemini", "GEMINI_API_KEY", "claude", "ANTHROPIC_API_KEY");
    static final Map<String, String> AI_KEY_PROPERTIES = Map.of(
            "gemini", "app.ai.gemini-api-key", "claude", "app.ai.anthropic-api-key");

    static final int MIN_JWT_SECRET_BYTES = 32;

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        List<String> problems = problems(environment);
        if (!problems.isEmpty()) {
            throw new IllegalStateException("ClassQuiz cannot start: " + String.join("; ", problems) + ".");
        }
    }

    /** Every problem with the required variables, or an empty list. */
    public static List<String> problems(Environment env) {
        List<String> missing = new ArrayList<>();
        for (Map.Entry<String, String> e : REQUIRED.entrySet()) {
            if (value(env, e.getKey()) == null) {
                missing.add(e.getValue());
            }
        }
        List<String> problems = new ArrayList<>();
        if (!missing.isEmpty()) {
            problems.add("missing required environment variables: " + String.join(", ", missing));
        }
        String provider = value(env, "app.ai.provider");
        // B66: claude is the default, as in application.properties
        provider = provider == null ? "claude" : provider.strip();
        String aiKey = AI_KEYS.get(provider);
        if (aiKey == null) {
            problems.add("APP_AI_PROVIDER must be gemini or claude");
        } else if (value(env, AI_KEY_PROPERTIES.get(provider)) == null) {
            problems.add("missing " + aiKey + " (needed because APP_AI_PROVIDER is " + provider + ")");
        }
        String secret = value(env, "app.jwt.secret");
        if (secret != null && secret.getBytes(StandardCharsets.UTF_8).length < MIN_JWT_SECRET_BYTES) {
            problems.add("JWT_SECRET must be at least " + MIN_JWT_SECRET_BYTES
                    + " bytes (generate one with: openssl rand -base64 48)");
        }
        return problems;
    }

    /** The resolved value, or null when it is unset, blank or an unresolved ${...} placeholder. */
    private static String value(Environment env, String key) {
        String v;
        try {
            v = env.getProperty(key);
        } catch (IllegalArgumentException unresolvable) {
            return null;
        }
        if (v == null || v.isBlank() || v.contains("${")) {
            return null;
        }
        return v;
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
