package com.quiz.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code app.ai.*} (application.properties). {@code provider} picks the generator: {@code claude} (default, B66) or
 * {@code gemini}. Only the chosen provider's key is required at startup (common/RequiredEnvironmentCheck).
 */
@ConfigurationProperties("app.ai")
public record AiProperties(String provider, String geminiModel, String geminiApiKey, String anthropicApiKey,
                           Integer monthlyCap, Integer dailyAttempts) {

    public static final String GEMINI = "gemini";
    public static final String CLAUDE = "claude";
    /** The Claude model is fixed by the plan (AGENTS.md). */
    public static final String CLAUDE_MODEL = "claude-haiku-5-5";
    /** Pinned (B28), not the floating gemini-flash-latest, so generation only changes when we choose. */
    public static final String DEFAULT_GEMINI_MODEL = "gemini-3.8-flash";
    public static final int DEFAULT_MONTHLY_CAP = 30;
    public static final int DEFAULT_DAILY_ATTEMPTS = 20;

    public String geminiModelOrDefault() {
        return geminiModel == null || geminiModel.isBlank() ? DEFAULT_GEMINI_MODEL : geminiModel.strip();
    }

    public int cap() {
        return monthlyCap == null || monthlyCap < 0 ? DEFAULT_MONTHLY_CAP : monthlyCap;
    }

    /** Generation attempts a lecturer may make in a UTC day, failures included. */
    public int dailyLimit() {
        return dailyAttempts == null || dailyAttempts < 0 ? DEFAULT_DAILY_ATTEMPTS : dailyAttempts;
    }
}
