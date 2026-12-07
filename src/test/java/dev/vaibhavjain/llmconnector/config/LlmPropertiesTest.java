package dev.vaibhavjain.llmconnector.config;

import static org.assertj.core.api.Assertions.assertThat;

import dev.vaibhavjain.llmconnector.config.LlmProperties.Provider;
import dev.vaibhavjain.llmconnector.provider.MaxTokensParam;
import dev.vaibhavjain.llmconnector.provider.ProviderType;
import org.junit.jupiter.api.Test;

class LlmPropertiesTest {

    @Test
    void providerToStringNeverContainsTheApiKey() {
        Provider provider = new Provider(ProviderType.GEMINI, "https://generativelanguage.googleapis.com",
                "AIza_secret_value", true, MaxTokensParam.MAX_TOKENS);

        assertThat(provider.toString())
                .doesNotContain("AIza_secret_value")
                .contains("GEMINI");
    }
}
