package dev.vaibhavjain.llmconnector.provider;

/**
 * Connection details of one configured provider. {@code apiKey} may be blank when the provider needs none.
 * {@code maxTokensParam} only matters to OpenAI-compatible providers.
 */
public record ProviderSettings(
        String name,
        ProviderType type,
        String baseUrl,
        String apiKey,
        boolean apiKeyRequired,
        MaxTokensParam maxTokensParam) {

    public boolean hasApiKey() {
        return apiKey != null && !apiKey.isBlank();
    }

    public boolean isAvailable() {
        return hasApiKey() || !apiKeyRequired;
    }

    @Override
    public String toString() {
        return "ProviderSettings[name=" + name + ", type=" + type + ", baseUrl=" + baseUrl + "]";
    }
}
