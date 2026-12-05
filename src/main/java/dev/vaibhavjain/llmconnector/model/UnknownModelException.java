package dev.vaibhavjain.llmconnector.model;

/** The caller asked for a model id that is not configured. Mapped to HTTP 404. */
public class UnknownModelException extends RuntimeException {

    public UnknownModelException(String modelId) {
        super("Unknown model: " + modelId);
    }
}
