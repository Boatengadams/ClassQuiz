package com.quiz.ai;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

/** B66: which generator is built for each value of {@code app.ai.provider}; claude when it is unset. */
class ProviderDefaultTest {

    @Configuration
    @EnableConfigurationProperties(AiProperties.class)
    @Import({ClaudeQuestionGenerator.class, GeminiQuestionGenerator.class})
    static class Generators {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Generators.class)
            .withPropertyValues("app.ai.anthropic-api-key=fake-anthropic-key", "app.ai.gemini-api-key=fake-gemini-key");

    @Test
    void anUnsetProviderBuildsOnlyTheClaudeGenerator() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(QuestionGenerator.class);
            QuestionGenerator generator = context.getBean(QuestionGenerator.class);
            assertThat(generator).isInstanceOf(ClaudeQuestionGenerator.class);
            assertThat(generator.provider()).isEqualTo(AiProperties.CLAUDE);
            assertThat(generator.model()).isEqualTo("claude-haiku-5-5");
        });
    }

    @Test
    void claudeBuildsOnlyTheClaudeGenerator() {
        runner.withPropertyValues("app.ai.provider=claude").run(context -> {
            assertThat(context).hasSingleBean(QuestionGenerator.class);
            assertThat(context.getBean(QuestionGenerator.class)).isInstanceOf(ClaudeQuestionGenerator.class);
        });
    }

    @Test
    void geminiStillBuildsOnlyTheGeminiGenerator() {
        runner.withPropertyValues("app.ai.provider=gemini").run(context -> {
            assertThat(context).hasSingleBean(QuestionGenerator.class);
            QuestionGenerator generator = context.getBean(QuestionGenerator.class);
            assertThat(generator).isInstanceOf(GeminiQuestionGenerator.class);
            assertThat(generator.provider()).isEqualTo(AiProperties.GEMINI);
        });
    }
}
