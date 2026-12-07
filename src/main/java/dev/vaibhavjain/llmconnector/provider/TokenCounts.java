package dev.vaibhavjain.llmconnector.provider;

/** Tokens a provider reported for one call. {@code completionTokens} includes any thinking tokens. */
public record TokenCounts(int promptTokens, int completionTokens) {

    public int totalTokens() {
        return promptTokens + completionTokens;
    }
}
