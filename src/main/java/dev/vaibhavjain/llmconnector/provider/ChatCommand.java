package dev.vaibhavjain.llmconnector.provider;

import java.util.List;

/** Everything an adapter needs for one call. {@code temperature} may be null (provider default). */
public record ChatCommand(
        ProviderSettings provider,
        String providerModel,
        List<ChatMessage> messages,
        int maxTokens,
        Double temperature) {

    public ChatCommand {
        messages = List.copyOf(messages);
    }
}
