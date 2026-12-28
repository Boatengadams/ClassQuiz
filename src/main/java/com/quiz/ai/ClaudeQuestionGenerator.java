package com.quiz.ai;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.TextBlockParam;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Anthropic Claude Haiku 5.5 (Anthropic Java SDK), the default provider (B66; {@code app.ai.provider=claude}). Key
 * from {@code ANTHROPIC_API_KEY}. The fixed system prompt carries {@code cache_control} so repeat calls read it
 * from the prompt cache.
 */
@Component
@ConditionalOnProperty(name = "app.ai.provider", havingValue = AiProperties.CLAUDE, matchIfMissing = true)
class ClaudeQuestionGenerator implements QuestionGenerator {

    static final long MAX_TOKENS = 16_000;

    private final AnthropicClient client;
    private final boolean configured;

    @Autowired
    ClaudeQuestionGenerator(AiProperties props) {
        this(props, null);
    }

    /** {@code baseUrl} only for tests (a local fake server); null for Anthropic's endpoint. */
    ClaudeQuestionGenerator(AiProperties props, String baseUrl) {
        this.configured = props.anthropicApiKey() != null && !props.anthropicApiKey().isBlank();
        AnthropicOkHttpClient.Builder builder = AnthropicOkHttpClient.builder()
                .apiKey(props.anthropicApiKey())
                .timeout(Duration.ofSeconds(120));
        if (baseUrl != null) {
            builder.baseUrl(baseUrl);
        }
        this.client = builder.build();
    }

    @Override
    public String provider() {
        return AiProperties.CLAUDE;
    }

    @Override
    public String model() {
        return AiProperties.CLAUDE_MODEL;
    }

    @Override
    public boolean configured() {
        return configured;
    }

    @Override
    public String generate(Prompt prompt) {
        MessageCreateParams params = MessageCreateParams.builder()
                .model(AiProperties.CLAUDE_MODEL)
                .maxTokens(MAX_TOKENS)
                .systemOfTextBlockParams(List.of(TextBlockParam.builder()
                        .text(prompt.system())
                        .cacheControl(CacheControlEphemeral.builder().build())
                        .build()))
                .addUserMessage(prompt.user())
                .build();
        Message message;
        try {
            message = client.messages().create(params);
        } catch (AnthropicServiceException e) {
            String why = "Claude answered " + e.statusCode();
            if (e.statusCode() == 401 || e.statusCode() == 403) {
                throw new NotConfigured(why, e);
            }
            if (e.statusCode() == 429) {
                throw new ProviderLimit(why, e);
            }
            throw new Unavailable(why, e);
        } catch (AnthropicIoException e) {
            throw new Unavailable("Claude could not be reached", e);
        }
        StopReason stop = message.stopReason().orElse(null);
        if (StopReason.MAX_TOKENS.equals(stop) || StopReason.REFUSAL.equals(stop)) {
            throw new DraftParser.BadOutput("Claude stopped early: " + stop);
        }
        String text = message.content().stream()
                .flatMap(block -> block.text().stream())
                .map(t -> t.text())
                .collect(Collectors.joining());
        if (text.isBlank()) {
            throw new DraftParser.BadOutput("Claude returned no text");
        }
        return text;
    }
}
