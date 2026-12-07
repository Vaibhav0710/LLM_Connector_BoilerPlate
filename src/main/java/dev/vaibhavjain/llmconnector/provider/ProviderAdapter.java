package dev.vaibhavjain.llmconnector.provider;

/** Talks one wire protocol. Every provider of that {@link ProviderType} is served by the same adapter. */
public interface ProviderAdapter {

    ProviderType type();

    /**
     * Sends the conversation and waits for the whole reply.
     *
     * @throws ProviderException on an error reply, a connection failure or an unusable body
     * @throws ProviderTimeoutException when the provider does not answer in time
     */
    ChatResult chat(ChatCommand command);
}
