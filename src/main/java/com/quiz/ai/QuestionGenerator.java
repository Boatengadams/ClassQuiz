package com.quiz.ai;

/**
 * One AI provider. {@link #generate} sends the prompt and returns the model's raw reply; parsing and validation
 * happen in {@link DraftParser}, the same for every provider.
 */
public interface QuestionGenerator {

    /** {@code gemini} or {@code claude}, as logged in ai_generations. */
    String provider();

    String model();

    /** False when no key is set for this provider: calls would only fail, so none is made (B16). */
    boolean configured();

    /**
     * The model's text reply. Throws {@link Unavailable} when the provider can't be reached or refuses the call,
     * and {@link DraftParser.BadOutput} when the reply is empty, cut short or refused.
     */
    String generate(Prompt prompt);

    /** The system prompt is the same for every call, so providers can cache it; the user part varies. */
    record Prompt(String system, String user) {
    }

    /** The provider is down, rate-limited, misconfigured or refused the request. */
    class Unavailable extends RuntimeException {
        public Unavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** The provider refused this server's key (missing, wrong or not allowed): only the admin can fix it. */
    class NotConfigured extends Unavailable {
        public NotConfigured(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** The provider's own quota or rate limit for this server's key is used up. */
    class ProviderLimit extends Unavailable {
        public ProviderLimit(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
