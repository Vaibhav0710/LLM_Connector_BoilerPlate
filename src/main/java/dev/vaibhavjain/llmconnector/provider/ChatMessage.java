package dev.vaibhavjain.llmconnector.provider;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/** One message of a conversation, in the connector's own format. */
public record ChatMessage(@NotNull ChatRole role, @NotBlank String content) {}
