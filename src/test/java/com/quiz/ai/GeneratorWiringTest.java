package com.quiz.ai;

import com.quiz.ai.QuestionGenerator.Prompt;
import com.quiz.ai.QuestionGenerator.Unavailable;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Both real generators (Gemini and Claude SDKs) against a local fake server: what they send (model, cached system
 * prompt, JSON reply) and how replies and errors map to text, {@link Unavailable} or a bad output. No network.
 */
class GeneratorWiringTest {

    private static final String REPLY = "{\"questions\":[]}";
    private static final Prompt PROMPT = new Prompt("SYSTEM RULES", "USER PART");

    private HttpServer server;
    private final AtomicReference<String> path = new AtomicReference<>();
    private final AtomicReference<String> body = new AtomicReference<>();
    private final AtomicReference<String> keyHeader = new AtomicReference<>();
    private final AtomicInteger status = new AtomicInteger(200);
    private final AtomicReference<String> answer = new AtomicReference<>();
    private final List<Integer> calls = new ArrayList<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            path.set(exchange.getRequestURI().getPath());
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            var headers = exchange.getRequestHeaders();
            String key = headers.getFirst("x-api-key");
            if (key == null) {
                key = headers.getFirst("x-goog-api-key");
            }
            if (key == null && headers.getFirst("Authorization") != null) {
                key = headers.getFirst("Authorization").replaceFirst("^Bearer ", "");
            }
            keyHeader.set(key);
            calls.add(1);
            byte[] out = answer.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status.get(), out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private String base() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static AiProperties props() {
        return new AiProperties("gemini", "gemini-test-model", "fake-gemini-key", "fake-anthropic-key", 30, 20);
    }

    // ── Claude ──

    private static String claudeMessage(String text, String stopReason) {
        return """
                {"id":"msg_1","type":"message","role":"assistant","model":"claude-haiku-5-5",
                 "content":[{"type":"text","text":%s}],"stop_reason":"%s","stop_sequence":null,
                 "usage":{"input_tokens":10,"output_tokens":5}}""".formatted(quote(text), stopReason);
    }

    @Test
    void claudeSendsHaikuWithACachedSystemPromptAndReturnsTheText() {
        answer.set(claudeMessage(REPLY, "end_turn"));
        ClaudeQuestionGenerator claude = new ClaudeQuestionGenerator(props(), base());
        assertThat(claude.generate(PROMPT)).isEqualTo(REPLY);
        assertThat(path.get()).isEqualTo("/v1/messages");
        assertThat(keyHeader.get()).isEqualTo("fake-anthropic-key");
        assertThat(body.get()).contains("\"model\":\"claude-haiku-5-5\"")
                .contains("\"system\":[{\"text\":\"SYSTEM RULES\",\"type\":\"text\",\"cache_control\":{\"type\":\"ephemeral\"}}]")
                .contains("USER PART");
        assertThat(claude.provider()).isEqualTo("claude");
        assertThat(claude.model()).isEqualTo("claude-haiku-5-5");
    }

    @Test
    void claudeCutShortOrRefusedIsABadOutput() {
        answer.set(claudeMessage("{\"questions\":[", "max_tokens"));
        ClaudeQuestionGenerator claude = new ClaudeQuestionGenerator(props(), base());
        assertThatThrownBy(() -> claude.generate(PROMPT)).isInstanceOf(DraftParser.BadOutput.class);
        answer.set(claudeMessage("", "refusal"));
        assertThatThrownBy(() -> claude.generate(PROMPT)).isInstanceOf(DraftParser.BadOutput.class);
    }

    @Test
    void claudeErrorsAreUnavailable() {
        status.set(401);
        answer.set("{\"type\":\"error\",\"error\":{\"type\":\"authentication_error\",\"message\":\"bad key\"}}");
        ClaudeQuestionGenerator claude = new ClaudeQuestionGenerator(props(), base());
        assertThatThrownBy(() -> claude.generate(PROMPT)).isInstanceOf(Unavailable.class)
                .hasMessageContaining("401");
    }

    // ── Gemini ──

    private static String geminiReply(String text) {
        return """
                {"candidates":[{"content":{"role":"model","parts":[{"text":%s}]},"finishReason":"STOP"}]}"""
                .formatted(quote(text));
    }

    @Test
    void geminiSendsTheSystemInstructionAndAsksForJson() {
        answer.set(geminiReply(REPLY));
        GeminiQuestionGenerator gemini = new GeminiQuestionGenerator(props(), base());
        assertThat(gemini.generate(PROMPT)).isEqualTo(REPLY);
        assertThat(path.get()).isEqualTo("/v1beta/models/gemini-test-model:generateContent");
        assertThat(keyHeader.get()).isEqualTo("fake-gemini-key");
        assertThat(body.get()).contains("systemInstruction").contains("SYSTEM RULES").contains("USER PART")
                .contains("\"responseMimeType\":\"application/json\"");
        assertThat(gemini.provider()).isEqualTo("gemini");
        assertThat(gemini.model()).isEqualTo("gemini-test-model");
    }

    @Test
    void geminiWithNoTextIsABadOutputAndErrorsAreUnavailable() {
        answer.set("{\"candidates\":[{\"finishReason\":\"SAFETY\"}]}");
        GeminiQuestionGenerator gemini = new GeminiQuestionGenerator(props(), base());
        assertThatThrownBy(() -> gemini.generate(PROMPT)).isInstanceOf(DraftParser.BadOutput.class);
        status.set(403);
        answer.set("{\"error\":{\"code\":403,\"message\":\"API key not valid\",\"status\":\"PERMISSION_DENIED\"}}");
        assertThatThrownBy(() -> gemini.generate(PROMPT)).isInstanceOf(Unavailable.class)
                .hasMessageContaining("403");
    }

    @Test
    void geminiSortsRefusalsIntoKeyProblemsLimitsAndOutages() {
        GeminiQuestionGenerator gemini = new GeminiQuestionGenerator(props(), base());
        status.set(400);
        answer.set("{\"error\":{\"code\":400,\"message\":\"API key not valid. Please pass a valid API key.\","
                + "\"status\":\"INVALID_ARGUMENT\"}}");
        assertThatThrownBy(() -> gemini.generate(PROMPT)).isInstanceOf(QuestionGenerator.NotConfigured.class);
        status.set(403);
        answer.set("{\"error\":{\"code\":403,\"message\":\"denied\",\"status\":\"PERMISSION_DENIED\"}}");
        assertThatThrownBy(() -> gemini.generate(PROMPT)).isInstanceOf(QuestionGenerator.NotConfigured.class);
        status.set(429);
        answer.set("{\"error\":{\"code\":429,\"message\":\"quota\",\"status\":\"RESOURCE_EXHAUSTED\"}}");
        assertThatThrownBy(() -> gemini.generate(PROMPT)).isInstanceOf(QuestionGenerator.ProviderLimit.class);
        status.set(400);
        answer.set("{\"error\":{\"code\":400,\"message\":\"bad request\",\"status\":\"INVALID_ARGUMENT\"}}");
        assertThatThrownBy(() -> gemini.generate(PROMPT)).isInstanceOf(Unavailable.class)
                .isNotInstanceOf(QuestionGenerator.NotConfigured.class);
    }

    @Test
    void claudeSortsRefusalsIntoKeyProblemsAndLimits() {
        ClaudeQuestionGenerator claude = new ClaudeQuestionGenerator(props(), base());
        status.set(401);
        answer.set("{\"type\":\"error\",\"error\":{\"type\":\"authentication_error\",\"message\":\"bad key\"}}");
        assertThatThrownBy(() -> claude.generate(PROMPT)).isInstanceOf(QuestionGenerator.NotConfigured.class);
        status.set(429);
        answer.set("{\"type\":\"error\",\"error\":{\"type\":\"rate_limit_error\",\"message\":\"slow down\"}}");
        assertThatThrownBy(() -> claude.generate(PROMPT)).isInstanceOf(QuestionGenerator.ProviderLimit.class);
    }

    @Test
    void aGeneratorWithoutAKeySaysSo() {
        AiProperties none = new AiProperties("gemini", "m", " ", null, 30, 20);
        assertThat(new GeminiQuestionGenerator(none, base()).configured()).isFalse();
        assertThat(new ClaudeQuestionGenerator(none, base()).configured()).isFalse();
        assertThat(new GeminiQuestionGenerator(props(), base()).configured()).isTrue();
        assertThat(new ClaudeQuestionGenerator(props(), base()).configured()).isTrue();
    }

    @Test
    void theGeminiModelIsPinnedInTheProperties() throws Exception {
        java.util.Properties p = org.springframework.core.io.support.PropertiesLoaderUtils.loadProperties(
                new org.springframework.core.io.ClassPathResource("application.properties"));
        assertThat(p.getProperty("app.ai.gemini-model"))
                .isEqualTo("${APP_AI_GEMINI_MODEL:" + AiProperties.DEFAULT_GEMINI_MODEL + "}")
                .doesNotContain("latest");
    }

    @Test
    void theDefaultGeminiModelIsUsedWhenNoneIsSet() {
        assertThat(new AiProperties(null, " ", null, null, null, null).geminiModelOrDefault())
                .isEqualTo(AiProperties.DEFAULT_GEMINI_MODEL)
                .isEqualTo("gemini-3.8-flash");
        assertThat(new AiProperties(null, " gemini-x ", null, null, null, null).geminiModelOrDefault())
                .isEqualTo("gemini-x");
        assertThat(new AiProperties(null, null, null, null, null, null).cap()).isEqualTo(30);
        assertThat(new AiProperties(null, null, null, null, null, null).dailyLimit()).isEqualTo(20);
    }

    private static String quote(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
