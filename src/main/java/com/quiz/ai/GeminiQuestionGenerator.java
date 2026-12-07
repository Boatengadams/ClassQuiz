package com.quiz.ai;

import com.google.genai.Client;
import com.google.genai.errors.ApiException;
import com.google.genai.errors.GenAiIOException;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.Part;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Google Gemini (Google Gen AI Java SDK), the default provider. Model from {@code app.ai.gemini-model}, key from
 * {@code GEMINI_API_KEY}. Asks for a JSON reply. Gemini caches repeated prompt prefixes implicitly, and the
 * system prompt is the fixed prefix.
 */
@Component
@ConditionalOnProperty(name = "app.ai.provider", havingValue = AiProperties.GEMINI, matchIfMissing = true)
class GeminiQuestionGenerator implements QuestionGenerator {

    static final int TIMEOUT_MS = 120_000;
    static final String API_VERSION = "v1beta";
    /** Room for the model's thinking as well as up to 20 questions. */
    static final int MAX_OUTPUT_TOKENS = 32_768;

    private final Client client;
    private final String model;
    private final boolean configured;

    @Autowired
    GeminiQuestionGenerator(AiProperties props) {
        this(props, null);
    }

    /** {@code baseUrl} only for tests (a local fake server); null for Google's endpoint. */
    GeminiQuestionGenerator(AiProperties props, String baseUrl) {
        this.model = props.geminiModelOrDefault();
        this.configured = props.geminiApiKey() != null && !props.geminiApiKey().isBlank();
        // v1beta: the SDK's default (v1) doesn't serve the -latest aliases (found in a real call, 5 Dec 2026)
        HttpOptions.Builder http = HttpOptions.builder().apiVersion(API_VERSION).timeout(TIMEOUT_MS);
        if (baseUrl != null) {
            http.baseUrl(baseUrl);
        }
        this.client = Client.builder()
                .vertexAI(false)
                .apiKey(props.geminiApiKey())
                .httpOptions(http.build())
                .build();
    }

    @Override
    public String provider() {
        return AiProperties.GEMINI;
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public boolean configured() {
        return configured;
    }

    @Override
    public String generate(Prompt prompt) {
        GenerateContentConfig config = GenerateContentConfig.builder()
                .systemInstruction(Content.fromParts(Part.fromText(prompt.system())))
                .responseMimeType("application/json")
                .maxOutputTokens(MAX_OUTPUT_TOKENS)
                .build();
        GenerateContentResponse response;
        try {
            response = client.models.generateContent(model, prompt.user(), config);
        } catch (ApiException e) {
            String why = "Gemini answered " + e.code() + " " + e.status() + ": " + e.message();
            if (e.code() == 401 || e.code() == 403
                    || (e.code() == 400 && e.message() != null && e.message().contains("API key"))) {
                throw new NotConfigured(why, e);
            }
            if (e.code() == 429) {
                throw new ProviderLimit(why, e);
            }
            throw new Unavailable(why, e);
        } catch (GenAiIOException e) {
            throw new Unavailable("Gemini could not be reached", e);
        }
        String text;
        try {
            text = response.text();
        } catch (IllegalArgumentException blocked) {
            // the SDK throws when the reply finished early (safety, length, …)
            throw new DraftParser.BadOutput("Gemini stopped early: " + blocked.getMessage());
        }
        if (text == null || text.isBlank()) {
            throw new DraftParser.BadOutput("Gemini returned no text");
        }
        return text;
    }
}
