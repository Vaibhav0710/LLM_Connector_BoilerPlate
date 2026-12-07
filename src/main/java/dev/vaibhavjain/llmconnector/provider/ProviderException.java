package dev.vaibhavjain.llmconnector.provider;

/** The provider answered with an error, could not be reached, or sent a reply we cannot use. Maps to 502. */
public class ProviderException extends RuntimeException {

    public ProviderException(String message) {
        super(message);
    }

    public ProviderException(String message, Throwable cause) {
        super(message, cause);
    }
}
