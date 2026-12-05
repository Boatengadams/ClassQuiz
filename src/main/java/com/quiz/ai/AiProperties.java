package com.quiz.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code app.ai.*} (application.properties). {@code provider} picks the generator: {@code gemini} (default) or
 * {@code claude}. Only the chosen provider's key is required at startup (common/RequiredEnvironmentCheck).
 */
@ConfigurationProperties("app.ai")
public record AiProperties(String provider, String geminiModel, String geminiApiKey, String anthropicApiKey,
                           Integer monthlyCap) {

    public static final String GEMINI = "gemini";
    public static final String CLAUDE = "claude";
    /** The Claude model is fixed by the plan (AGENTS.md). */
    public static final String CLAUDE_MODEL = "claude-haiku-5-5";
    public static final String DEFAULT_GEMINI_MODEL = "gemini-flash-latest";
    public static final int DEFAULT_MONTHLY_CAP = 30;

    public String geminiModelOrDefault() {
        return geminiModel == null || geminiModel.isBlank() ? DEFAULT_GEMINI_MODEL : geminiModel.strip();
    }

    public int cap() {
        return monthlyCap == null || monthlyCap < 0 ? DEFAULT_MONTHLY_CAP : monthlyCap;
    }
}
