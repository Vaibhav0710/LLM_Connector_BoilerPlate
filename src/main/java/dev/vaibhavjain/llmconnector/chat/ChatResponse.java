package dev.vaibhavjain.llmconnector.chat;

import dev.vaibhavjain.llmconnector.provider.TokenCounts;
import java.util.UUID;

/** Reply of {@code POST /api/v1/chat}. {@code usage} is null when the provider reported none. */
public record ChatResponse(UUID requestId, String model, String content, String finishReason, Usage usage) {

    public record Usage(int promptTokens, int completionTokens, int totalTokens) {

        static Usage of(TokenCounts counts) {
            return counts == null ? null
                    : new Usage(counts.promptTokens(), counts.completionTokens(), counts.totalTokens());
        }
    }
}
