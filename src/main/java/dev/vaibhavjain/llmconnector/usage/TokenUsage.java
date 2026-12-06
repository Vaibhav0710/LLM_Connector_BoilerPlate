package dev.vaibhavjain.llmconnector.usage;

import java.time.Instant;
import java.util.UUID;

/** The tokens one call used, as recorded in {@code token_usage}. */
public record TokenUsage(
        UUID requestId,
        String modelId,
        int promptTokens,
        int completionTokens,
        UsageStatus status,
        Instant createdAt) {

    public int totalTokens() {
        return promptTokens + completionTokens;
    }
}
