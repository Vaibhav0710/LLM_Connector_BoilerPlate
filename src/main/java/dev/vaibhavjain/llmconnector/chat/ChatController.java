package dev.vaibhavjain.llmconnector.chat;

import jakarta.validation.Valid;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Sends a conversation to a model and returns the whole reply, or streams it as Server-Sent Events. */
@RestController
@RequestMapping("/api/v1/chat")
public class ChatController {

    /** Upper bound for one stream; silence from the provider is limited separately by {@code llm.http.read-timeout}. */
    private static final Duration STREAM_TIMEOUT = Duration.ofMinutes(30);

    /** How often a stream proves the caller is still there while the model thinks without sending text. */
    private static final Duration KEEP_ALIVE_INTERVAL = Duration.ofSeconds(5);

    private final ChatService chatService;
    private final AsyncTaskExecutor taskExecutor;

    public ChatController(ChatService chatService,
            @Qualifier("applicationTaskExecutor") AsyncTaskExecutor taskExecutor) {
        this.chatService = chatService;
        this.taskExecutor = taskExecutor;
    }

    /** The model comes from the body's {@code model}, else {@code ?model=}, else the configured default. */
    @PostMapping
    public ChatResponse chat(
            @Valid @RequestBody ChatRequest request,
            @RequestParam(name = "model", required = false) String model) {
        return chatService.chat(request, model);
    }

    /**
     * Same request as {@code /chat}. Every check runs before the stream opens, so an unknown model, a missing key, a
     * spent budget or a bad body is a normal HTTP error. After that the reply arrives as {@code delta} events, then
     * one {@code done} (with usage) or {@code error} event.
     */
    @PostMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(
            @Valid @RequestBody ChatRequest request,
            @RequestParam(name = "model", required = false) String model) {
        PreparedChat chat = chatService.prepare(request, model);
        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT.toMillis());
        taskExecutor.execute(new ChatStreamTask(chatService, chat, emitter, KEEP_ALIVE_INTERVAL));
        return emitter;
    }
}
