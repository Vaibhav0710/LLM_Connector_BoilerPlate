package dev.vaibhavjain.llmconnector.chat;

import com.fasterxml.jackson.annotation.JsonIgnore;
import dev.vaibhavjain.llmconnector.provider.ChatMessage;
import dev.vaibhavjain.llmconnector.provider.ChatRole;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.List;

/** Body of {@code POST /api/v1/chat}. Only {@code messages} is required. */
public record ChatRequest(
        String model,
        @NotEmpty List<@NotNull @Valid ChatMessage> messages,
        @Positive Integer maxTokens,
        @DecimalMin("0.0") @DecimalMax("2.0") Double temperature) {

    /**
     * Every provider needs at least one user or assistant message; system text alone is not a conversation. A missing
     * or empty list is left to {@code @NotEmpty}, so the caller gets one clear error, not two.
     */
    @JsonIgnore
    @AssertTrue(message = "must contain at least one user or assistant message")
    public boolean isConversationPresent() {
        return messages == null || messages.isEmpty() || messages.stream()
                .anyMatch(message -> message != null && message.role() != null && message.role() != ChatRole.SYSTEM);
    }
}
