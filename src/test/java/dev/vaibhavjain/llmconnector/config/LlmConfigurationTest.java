package dev.vaibhavjain.llmconnector.config;

import static org.assertj.core.api.Assertions.assertThat;

import dev.vaibhavjain.llmconnector.model.InvalidLlmConfigException;
import dev.vaibhavjain.llmconnector.model.ModelCatalog;
import dev.vaibhavjain.llmconnector.provider.MaxTokensParam;
import dev.vaibhavjain.llmconnector.provider.ProviderType;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class LlmConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(LlmConfiguration.class, ModelCatalog.class)
            .withPropertyValues(
                    "llm.default-model=local-qwen",
                    "llm.providers.ollama.type=openai-compatible",
                    "llm.providers.ollama.base-url=http://localhost:11434/v1",
                    "llm.providers.ollama.api-key-required=false",
                    "llm.models[0].id=local-qwen",
                    "llm.models[0].provider=ollama",
                    "llm.models[0].provider-model=qwen3.5:4b",
                    "llm.models[0].daily-token-budget=50000");

    @Test
    void bindsProvidersAndModelsFromProperties() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            var model = context.getBean(ModelCatalog.class).resolve(null, null);
            assertThat(model.id()).isEqualTo("local-qwen");
            assertThat(model.provider().type()).isEqualTo(ProviderType.OPENAI_COMPATIBLE);
            assertThat(model.dailyTokenBudget()).isEqualTo(50_000L);
            assertThat(model.monthlyTokenBudget()).isNull();
            assertThat(model.isAvailable()).isTrue();
        });
    }

    @Test
    void appliesDefaultsForMaxTokensAndHttpTimeouts() {
        runner.run(context -> {
            LlmProperties properties = context.getBean(LlmProperties.class);
            assertThat(properties.defaultMaxTokens()).isEqualTo(4096);
            assertThat(properties.http().connectTimeout()).isEqualTo(Duration.ofSeconds(10));
            assertThat(properties.http().readTimeout()).isEqualTo(Duration.ofSeconds(120));
        });
    }

    @Test
    void providersSendMaxTokensUnlessConfiguredOtherwise() {
        runner.run(context -> assertThat(
                context.getBean(ModelCatalog.class).resolve(null, null).provider().maxTokensParam())
                .isEqualTo(MaxTokensParam.MAX_TOKENS));
    }

    @Test
    void bindsMaxCompletionTokensForProvidersThatNeedIt() {
        runner.withPropertyValues("llm.providers.ollama.max-tokens-param=max_completion_tokens")
                .run(context -> assertThat(
                        context.getBean(ModelCatalog.class).resolve(null, null).provider().maxTokensParam())
                        .isEqualTo(MaxTokensParam.MAX_COMPLETION_TOKENS));
    }

    @Test
    void providerKeyIsRequiredByDefault() {
        runner.withPropertyValues(
                        "llm.providers.groq.type=openai-compatible",
                        "llm.providers.groq.base-url=https://api.groq.com/openai/v1",
                        "llm.models[1].id=groq-gpt-oss-20b",
                        "llm.models[1].provider=groq",
                        "llm.models[1].provider-model=openai/gpt-oss-20b")
                .run(context -> assertThat(
                        context.getBean(ModelCatalog.class).resolve("groq-gpt-oss-20b", null).isAvailable())
                        .isFalse());
    }

    @Test
    void failsAtStartupWhenAProviderHasNoBaseUrl() {
        runner.withPropertyValues("llm.providers.ollama.base-url=")
                .run(context -> assertThat(context).getFailure()
                        .hasRootCauseInstanceOf(BindValidationException.class)
                        .rootCause().hasMessageContaining("baseUrl"));
    }

    @Test
    void failsAtStartupWhenABudgetIsNotPositive() {
        runner.withPropertyValues("llm.models[0].daily-token-budget=0")
                .run(context -> assertThat(context).getFailure()
                        .hasRootCauseInstanceOf(BindValidationException.class)
                        .rootCause().hasMessageContaining("dailyTokenBudget"));
    }

    @Test
    void failsAtStartupWhenAProviderTypeIsUnknown() {
        runner.withPropertyValues("llm.providers.ollama.type=openai")
                .run(context -> assertThat(context).getFailure()
                        .hasStackTraceContaining("llm.providers.ollama.type"));
    }

    @Test
    void failsAtStartupWhenAModelPointsToAnUnknownProvider() {
        runner.withPropertyValues("llm.models[0].provider=olama")
                .run(context -> assertThat(context).getFailure()
                        .hasRootCauseInstanceOf(InvalidLlmConfigException.class)
                        .rootCause().hasMessageContaining("olama"));
    }
}
