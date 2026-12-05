package dev.vaibhavjain.llmconnector.model;

/** The {@code llm.*} configuration is inconsistent. Thrown at startup so the service never runs half-configured. */
public class InvalidLlmConfigException extends IllegalStateException {

    public InvalidLlmConfigException(String message) {
        super("Invalid llm configuration: " + message);
    }
}
