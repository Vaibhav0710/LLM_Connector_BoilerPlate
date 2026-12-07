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

    /**
     * Streams the reply into {@code progress}, which passes each piece of text on as it arrives. Returns when the
     * stream ends; the result is then {@code progress.toResult()}. An exception thrown by the progress listener
     * stops the stream and is rethrown unchanged.
     *
     * @throws ProviderException on an error reply, a connection failure or an unusable event
     * @throws ProviderTimeoutException when the provider goes silent for longer than the idle timeout
     */
    void stream(ChatCommand command, StreamProgress progress);
}
