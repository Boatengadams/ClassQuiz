package com.quiz.common;

import com.quiz.identity.AdminBootstrapAccess;
import com.quiz.identity.LecturerRepository;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The startup environment check and the first-admin bootstrap, without a database. */
class StartupChecksTest {

    private static final String SECRET = "a-secret-that-is-at-least-32-bytes-long!";

    @Test
    void namesEveryMissingVariable() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.datasource.url", "${DB_URL}")
                .withProperty("spring.datasource.username", "quiz")
                .withProperty("spring.datasource.password", "")
                .withProperty("app.jwt.secret", "${JWT_SECRET}");
        assertThat(RequiredEnvironmentCheck.problems(env))
                .containsExactly("missing required environment variables: DB_URL, DB_PASSWORD, JWT_SECRET",
                        "missing ANTHROPIC_API_KEY (needed because APP_AI_PROVIDER is claude)");
    }

    @Test
    void requiresOnlyTheChosenAiProvidersKey() {
        // B66: with APP_AI_PROVIDER unset, claude is the default and needs only ANTHROPIC_API_KEY
        assertThat(RequiredEnvironmentCheck.problems(complete())).isEmpty();
        // explicitly claude: the same
        assertThat(RequiredEnvironmentCheck.problems(complete().withProperty("app.ai.provider", " claude ")))
                .isEmpty();
        // gemini needs GEMINI_API_KEY, and the Anthropic key doesn't count for it
        MockEnvironment gemini = complete().withProperty("app.ai.provider", "gemini");
        assertThat(RequiredEnvironmentCheck.problems(gemini))
                .containsExactly("missing GEMINI_API_KEY (needed because APP_AI_PROVIDER is gemini)");
        gemini.withProperty("app.ai.gemini-api-key", "test-gemini-key")
                .withProperty("app.ai.anthropic-api-key", "${ANTHROPIC_API_KEY:}");
        assertThat(RequiredEnvironmentCheck.problems(gemini)).isEmpty();
        // the startup error names the missing key of the default provider
        RequiredEnvironmentCheck check = new RequiredEnvironmentCheck();
        check.setEnvironment(complete().withProperty("app.ai.anthropic-api-key", ""));
        assertThatThrownBy(() -> check.postProcessBeanFactory(null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("ANTHROPIC_API_KEY")
                .hasMessageContaining("APP_AI_PROVIDER is claude");
        // a Gemini key alone, with no provider set, is no longer enough (the B66 upgrade note)
        MockEnvironment onlyGemini = complete().withProperty("app.ai.anthropic-api-key", "")
                .withProperty("app.ai.gemini-api-key", "test-gemini-key");
        assertThat(RequiredEnvironmentCheck.problems(onlyGemini))
                .containsExactly("missing ANTHROPIC_API_KEY (needed because APP_AI_PROVIDER is claude)");
    }

    @Test
    void refusesAnUnknownAiProvider() {
        assertThat(RequiredEnvironmentCheck.problems(complete().withProperty("app.ai.provider", "openai")))
                .containsExactly("APP_AI_PROVIDER must be gemini or claude");
    }

    @Test
    void passesWhenEverythingIsSet() {
        MockEnvironment env = complete();
        assertThat(RequiredEnvironmentCheck.problems(env)).isEmpty();
        new RequiredEnvironmentCheck() {{ setEnvironment(env); }}.postProcessBeanFactory(null);
    }

    @Test
    void refusesAShortJwtSecret() {
        MockEnvironment env = complete().withProperty("app.jwt.secret", "too-short");
        assertThat(RequiredEnvironmentCheck.problems(env)).singleElement().asString()
                .contains("JWT_SECRET must be at least 32 bytes");
        RequiredEnvironmentCheck check = new RequiredEnvironmentCheck();
        check.setEnvironment(env);
        assertThatThrownBy(() -> check.postProcessBeanFactory(null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("JWT_SECRET");
    }

    @Test
    void bootstrapDoesNothingWhenAnAdminExists() {
        LecturerRepository repo = mock(LecturerRepository.class);
        when(repo.anyAdmin()).thenReturn(true);
        assertThat(AdminBootstrapAccess.run(repo, mock(AuditService.class), "", "")).isFalse();
        verify(repo, never()).insert(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void bootstrapNamesBothMissingVariablesWhenNoAdminExists() {
        LecturerRepository repo = mock(LecturerRepository.class);
        assertThatThrownBy(() -> AdminBootstrapAccess.run(repo, mock(AuditService.class), "", " "))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ADMIN_EMAIL and ADMIN_INITIAL_PASSWORD are not set");
        assertThatThrownBy(() -> AdminBootstrapAccess.run(repo, mock(AuditService.class), "boss@uni.test", ""))
                .hasMessageContaining("ADMIN_INITIAL_PASSWORD is not set");
    }

    @Test
    void bootstrapRefusesAWeakPasswordABadEmailOrATakenEmail() {
        LecturerRepository repo = mock(LecturerRepository.class);
        assertThatThrownBy(() -> AdminBootstrapAccess.run(repo, mock(AuditService.class), "boss@uni.test", "short"))
                .hasMessageContaining("at least 10 characters");
        assertThatThrownBy(() -> AdminBootstrapAccess.run(repo, mock(AuditService.class), "not-an-email", "long-enough-pw"))
                .hasMessageContaining("not a valid email");
        when(repo.emailExists("boss@uni.test")).thenReturn(true);
        assertThatThrownBy(() -> AdminBootstrapAccess.run(repo, mock(AuditService.class), "Boss@Uni.test", "long-enough-pw"))
                .hasMessageContaining("already belongs to a lecturer");
    }

    @Test
    void bootstrapCreatesTheAdminWithABcryptHashAndAudits() {
        LecturerRepository repo = mock(LecturerRepository.class);
        AuditService audit = mock(AuditService.class);
        when(repo.insert(anyString(), anyString(), anyString(), anyString())).thenReturn(42L);
        assertThat(AdminBootstrapAccess.run(repo, audit, " Boss@Uni.test ", "long-enough-pw")).isTrue();
        verify(repo).insert(eq("boss@uni.test"), org.mockito.ArgumentMatchers.startsWith("{bcrypt}"),
                eq("Administrator"), eq("ADMIN"));
        verify(audit).record(any(), eq("admin.bootstrap"), eq("lecturer:42"));
    }

    private static MockEnvironment complete() {
        return new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:mariadb://localhost:3307/quizdb")
                .withProperty("spring.datasource.username", "quiz")
                .withProperty("spring.datasource.password", "pw")
                .withProperty("app.jwt.secret", SECRET)
                .withProperty("app.ai.anthropic-api-key", "test-anthropic-key");
    }

    static {
        // keep the encoder warm-up out of the individual test timings
        PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }
}
