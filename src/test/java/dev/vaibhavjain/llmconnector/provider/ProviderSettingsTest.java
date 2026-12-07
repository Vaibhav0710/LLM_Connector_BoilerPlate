package dev.vaibhavjain.llmconnector.provider;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class ProviderSettingsTest {

    private static ProviderSettings settings(String apiKey, boolean apiKeyRequired) {
        return new ProviderSettings("groq", ProviderType.OPENAI_COMPATIBLE, "https://api.groq.com/openai/v1",
                apiKey, apiKeyRequired, MaxTokensParam.MAX_TOKENS);
    }

    @Test
    void isAvailableWhenKeyRequiredAndPresent() {
        assertThat(settings("gsk_test", true).isAvailable()).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   "})
    void isNotAvailableWhenKeyRequiredButMissingOrBlank(String apiKey) {
        assertThat(settings(apiKey, true).isAvailable()).isFalse();
    }

    @Test
    void isAvailableWithoutKeyWhenNoneRequired() {
        assertThat(settings(null, false).isAvailable()).isTrue();
    }

    @Test
    void toStringNeverContainsTheApiKey() {
        assertThat(settings("gsk_secret_value", true).toString())
                .doesNotContain("gsk_secret_value")
                .contains("groq");
    }
}
