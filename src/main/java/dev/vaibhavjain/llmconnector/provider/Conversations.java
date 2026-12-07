package dev.vaibhavjain.llmconnector.provider;

import java.util.List;
import java.util.stream.Collectors;

/** Splits a conversation for protocols that take system text apart from the messages (Anthropic, Gemini). */
final class Conversations {

    private static final String SYSTEM_SEPARATOR = "\n\n";

    private Conversations() {
    }

    /** All system messages joined into one text, or null when there are none. */
    static String systemText(List<ChatMessage> messages) {
        String text = messages.stream()
                .filter(message -> message.role() == ChatRole.SYSTEM)
                .map(ChatMessage::content)
                .collect(Collectors.joining(SYSTEM_SEPARATOR));
        return text.isEmpty() ? null : text;
    }

    /** The user and assistant messages, in order. */
    static List<ChatMessage> withoutSystem(List<ChatMessage> messages) {
        return messages.stream().filter(message -> message.role() != ChatRole.SYSTEM).toList();
    }
}
