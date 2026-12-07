package dev.vaibhavjain.llmconnector.provider;

import java.util.Locale;

/** Maps each provider's finish reason to one vocabulary: {@code stop}, {@code length}, or the raw value in lower case. */
final class FinishReasons {

    /** The provider refused the prompt (e.g. Gemini's {@code promptFeedback.blockReason}). */
    static final String BLOCKED = "blocked";

    private FinishReasons() {
    }

    static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.toLowerCase(Locale.ROOT);
        return switch (value) {
            case "stop", "end_turn", "stop_sequence" -> "stop";
            case "length", "max_tokens" -> "length";
            default -> value;
        };
    }
}
