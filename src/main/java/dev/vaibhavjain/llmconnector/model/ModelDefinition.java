package dev.vaibhavjain.llmconnector.model;

import dev.vaibhavjain.llmconnector.provider.ProviderSettings;

/**
 * A model callers can pick by {@code id}. Budgets are in tokens; {@code null} means no cap for that window.
 */
public record ModelDefinition(
        String id,
        ProviderSettings provider,
        String providerModel,
        Long dailyTokenBudget,
        Long monthlyTokenBudget) {

    public boolean isAvailable() {
        return provider.isAvailable();
    }
}
