package dev.vaibhavjain.llmconnector.config;

import dev.vaibhavjain.llmconnector.provider.MaxTokensParam;
import dev.vaibhavjain.llmconnector.provider.ProviderType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Everything under {@code llm.*} in application.yml: which providers exist, which models they serve,
 * and the token budget of each model.
 */
@Validated
@ConfigurationProperties("llm")
public record LlmProperties(
        @NotBlank String defaultModel,
        @DefaultValue("4096") @Positive int defaultMaxTokens,
        @DefaultValue @Valid @NotNull Http http,
        @NotEmpty Map<String, @Valid Provider> providers,
        @NotEmpty List<@Valid Model> models) {

    public record Http(
            @DefaultValue("10s") @NotNull Duration connectTimeout,
            @DefaultValue("120s") @NotNull Duration readTimeout) {
    }

    public record Provider(
            @NotNull ProviderType type,
            @NotBlank String baseUrl,
            String apiKey,
            @DefaultValue("true") boolean apiKeyRequired,
            @DefaultValue("max-tokens") @NotNull MaxTokensParam maxTokensParam) {

        @Override
        public String toString() {
            return "Provider[type=" + type + ", baseUrl=" + baseUrl + ", apiKeyRequired=" + apiKeyRequired
                    + ", maxTokensParam=" + maxTokensParam + "]";
        }
    }

    public record Model(
            @NotBlank String id,
            @NotBlank String provider,
            @NotBlank String providerModel,
            @Positive Long dailyTokenBudget,
            @Positive Long monthlyTokenBudget) {
    }
}
