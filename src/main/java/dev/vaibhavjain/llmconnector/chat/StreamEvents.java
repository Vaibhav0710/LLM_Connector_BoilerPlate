package dev.vaibhavjain.llmconnector.chat;

import java.util.UUID;

/** Payloads of the events {@code POST /api/v1/chat/stream} sends: {@code delta}, then {@code done} or {@code error}. */
final class StreamEvents {

    static final String DELTA = "delta";
    static final String DONE = "done";
    static final String ERROR = "error";

    private StreamEvents() {
    }

    record Delta(String text) {}

    record Done(UUID requestId, String model, String finishReason, ChatResponse.Usage usage) {

        static Done of(ChatResponse response) {
            return new Done(response.requestId(), response.model(), response.finishReason(), response.usage());
        }
    }

    /** Same fields as the problem responses of the other endpoints. */
    record Error(String title, int status, String detail) {}
}
