package dev.vaibhavjain.llmconnector.provider;

/** The provider did not answer within the configured timeout. Maps to 504. */
public class ProviderTimeoutException extends RuntimeException {

    public ProviderTimeoutException(String message, Throwable cause) {
        super(message, cause);
    }
}
