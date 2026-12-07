package dev.vaibhavjain.llmconnector.model;

/** The model exists but its provider needs an API key that is not configured. Maps to 409. */
public class ModelUnavailableException extends RuntimeException {

    public ModelUnavailableException(String modelId, String providerName) {
        super("Model '" + modelId + "' is not available: provider '" + providerName + "' has no API key configured");
    }
}
