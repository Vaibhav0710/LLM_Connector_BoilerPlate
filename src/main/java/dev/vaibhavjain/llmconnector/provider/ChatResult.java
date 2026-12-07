package dev.vaibhavjain.llmconnector.provider;

/**
 * A provider's answer. {@code finishReason} is normalised where the meaning is shared ({@code stop}, {@code length});
 * other values are passed on in lower case. {@code usage} is null when the provider reported none.
 */
public record ChatResult(String content, String finishReason, TokenCounts usage) {}
