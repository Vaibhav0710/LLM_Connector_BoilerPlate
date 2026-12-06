package dev.vaibhavjain.llmconnector.api;

import dev.vaibhavjain.llmconnector.model.ModelDefinition;
import dev.vaibhavjain.llmconnector.usage.ModelBudget;

/** One entry of {@code GET /api/v1/models}. Never carries provider keys. */
public record ModelResponse(
        String id,
        String provider,
        String providerModel,
        boolean available,
        ModelBudget budget) {

    static ModelResponse of(ModelDefinition model, ModelBudget budget) {
        return new ModelResponse(model.id(), model.provider().name(), model.providerModel(), model.isAvailable(), budget);
    }
}
