package dev.vaibhavjain.llmconnector.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.vaibhavjain.llmconnector.config.LlmProperties;
import dev.vaibhavjain.llmconnector.config.LlmProperties.Http;
import dev.vaibhavjain.llmconnector.config.LlmProperties.Model;
import dev.vaibhavjain.llmconnector.config.LlmProperties.Provider;
import dev.vaibhavjain.llmconnector.provider.MaxTokensParam;
import dev.vaibhavjain.llmconnector.provider.ProviderType;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ModelCatalogTest {

    private static final Http HTTP = new Http(Duration.ofSeconds(10), Duration.ofSeconds(120));
    private static final Map<String, Provider> PROVIDERS = Map.of(
            "ollama", new Provider(ProviderType.OPENAI_COMPATIBLE, "http://localhost:11434/v1", null, false, MaxTokensParam.MAX_TOKENS),
            "groq", new Provider(ProviderType.OPENAI_COMPATIBLE, "https://api.groq.com/openai/v1", "", true, MaxTokensParam.MAX_TOKENS));
    private static final List<Model> MODELS = List.of(
            new Model("local-qwen", "ollama", "qwen3.5:4b", null, null),
            new Model("groq-gpt-oss-20b", "groq", "openai/gpt-oss-20b", 100_000L, 2_000_000L));

    private static ModelCatalog catalog(String defaultModel, Map<String, Provider> providers, List<Model> models) {
        return new ModelCatalog(new LlmProperties(defaultModel, 4096, HTTP, providers, models));
    }

    private static ModelCatalog validCatalog() {
        return catalog("local-qwen", PROVIDERS, MODELS);
    }

    @Test
    void resolveUsesBodyModelFirst() {
        assertThat(validCatalog().resolve("groq-gpt-oss-20b", "local-qwen").id()).isEqualTo("groq-gpt-oss-20b");
    }

    @Test
    void resolveFallsBackToQueryModelWhenBodyModelIsBlank() {
        assertThat(validCatalog().resolve("  ", "groq-gpt-oss-20b").id()).isEqualTo("groq-gpt-oss-20b");
    }

    @Test
    void resolveFallsBackToDefaultModelWhenNoneIsGiven() {
        assertThat(validCatalog().resolve(null, null).id()).isEqualTo("local-qwen");
    }

    @Test
    void resolveThrowsUnknownModelForAnIdThatIsNotConfigured() {
        assertThatThrownBy(() -> validCatalog().resolve("gpt-9", null))
                .isInstanceOf(UnknownModelException.class)
                .hasMessageContaining("gpt-9");
    }

    @Test
    void resolvedModelCarriesItsProviderAndBudgets() {
        ModelDefinition model = validCatalog().resolve("groq-gpt-oss-20b", null);

        assertThat(model.provider().name()).isEqualTo("groq");
        assertThat(model.provider().type()).isEqualTo(ProviderType.OPENAI_COMPATIBLE);
        assertThat(model.providerModel()).isEqualTo("openai/gpt-oss-20b");
        assertThat(model.dailyTokenBudget()).isEqualTo(100_000L);
        assertThat(model.monthlyTokenBudget()).isEqualTo(2_000_000L);
    }

    @Test
    void modelOfAProviderWithoutItsRequiredKeyIsListedButUnavailable() {
        ModelDefinition model = validCatalog().resolve("groq-gpt-oss-20b", null);

        assertThat(model.isAvailable()).isFalse();
    }

    @Test
    void allListsModelsInConfiguredOrder() {
        assertThat(validCatalog().all()).extracting(ModelDefinition::id)
                .containsExactly("local-qwen", "groq-gpt-oss-20b");
    }

    @Test
    void rejectsAModelThatPointsToAnUnknownProvider() {
        List<Model> models = List.of(new Model("local-qwen", "olama", "qwen3.5:4b", null, null));

        assertThatThrownBy(() -> catalog("local-qwen", PROVIDERS, models))
                .isInstanceOf(InvalidLlmConfigException.class)
                .hasMessageContaining("local-qwen")
                .hasMessageContaining("olama");
    }

    @Test
    void rejectsDuplicateModelIds() {
        List<Model> models = List.of(
                new Model("local-qwen", "ollama", "qwen3.5:4b", null, null),
                new Model("local-qwen", "groq", "openai/gpt-oss-20b", null, null));

        assertThatThrownBy(() -> catalog("local-qwen", PROVIDERS, models))
                .isInstanceOf(InvalidLlmConfigException.class)
                .hasMessageContaining("duplicate")
                .hasMessageContaining("local-qwen");
    }

    @Test
    void rejectsADefaultModelThatIsNotConfigured() {
        assertThatThrownBy(() -> catalog("gpt-9", PROVIDERS, MODELS))
                .isInstanceOf(InvalidLlmConfigException.class)
                .hasMessageContaining("default-model")
                .hasMessageContaining("gpt-9");
    }
}
