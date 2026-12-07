package dev.vaibhavjain.llmconnector.model;

import dev.vaibhavjain.llmconnector.config.LlmProperties;
import dev.vaibhavjain.llmconnector.provider.ProviderSettings;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * The models callers can choose from, built once from {@code llm.*} configuration and checked at startup.
 */
@Component
public class ModelCatalog {

    private final Map<String, ModelDefinition> modelsById;
    private final String defaultModelId;

    public ModelCatalog(LlmProperties properties) {
        Map<String, ProviderSettings> providers = toProviderSettings(properties.providers());
        this.modelsById = toModelDefinitions(properties.models(), providers);
        this.defaultModelId = properties.defaultModel();
        if (!modelsById.containsKey(defaultModelId)) {
            throw new InvalidLlmConfigException("default-model '" + defaultModelId + "' is not a configured model");
        }
    }

    /** All configured models, in the order they appear in the configuration. */
    public List<ModelDefinition> all() {
        return List.copyOf(modelsById.values());
    }

    /**
     * Picks the model for a request: the body's model, else the query parameter, else the configured default.
     *
     * @throws UnknownModelException if the chosen id is not configured
     */
    public ModelDefinition resolve(String bodyModel, String queryModel) {
        String modelId = firstNonBlank(bodyModel, queryModel, defaultModelId);
        ModelDefinition model = modelsById.get(modelId);
        if (model == null) {
            throw new UnknownModelException(modelId);
        }
        return model;
    }

    private static Map<String, ProviderSettings> toProviderSettings(Map<String, LlmProperties.Provider> providers) {
        Map<String, ProviderSettings> settings = new LinkedHashMap<>();
        providers.forEach((name, provider) -> settings.put(name, new ProviderSettings(
                name, provider.type(), provider.baseUrl(), provider.apiKey(), provider.apiKeyRequired(),
                provider.maxTokensParam())));
        return settings;
    }

    private static Map<String, ModelDefinition> toModelDefinitions(
            List<LlmProperties.Model> models, Map<String, ProviderSettings> providers) {
        Map<String, ModelDefinition> definitions = new LinkedHashMap<>();
        for (LlmProperties.Model model : models) {
            ProviderSettings provider = providers.get(model.provider());
            if (provider == null) {
                throw new InvalidLlmConfigException(
                        "model '" + model.id() + "' uses unknown provider '" + model.provider() + "'");
            }
            if (definitions.containsKey(model.id())) {
                throw new InvalidLlmConfigException("duplicate model id '" + model.id() + "'");
            }
            definitions.put(model.id(), new ModelDefinition(model.id(), provider, model.providerModel(),
                    model.dailyTokenBudget(), model.monthlyTokenBudget()));
        }
        return definitions;
    }

    private static String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (candidate != null && !candidate.isBlank()) {
                return candidate.strip();
            }
        }
        return null;
    }
}
