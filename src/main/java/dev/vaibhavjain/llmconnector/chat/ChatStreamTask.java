package dev.vaibhavjain.llmconnector.chat;

import dev.vaibhavjain.llmconnector.provider.ProviderException;
import dev.vaibhavjain.llmconnector.provider.ProviderTimeoutException;
import dev.vaibhavjain.llmconnector.provider.StreamListener;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Runs one stream on a worker thread and turns it into SSE events. When the caller goes away (a failed send, or the
 * emitter completing, failing or timing out), the next write throws {@link ClientDisconnectedException}, which stops
 * the provider read. While the provider is busy without answer text (hidden thinking), a {@code : keep-alive} comment
 * is written at most once per keep-alive interval, so a gone caller is noticed then too, not only once text arrives.
 */
final class ChatStreamTask implements Runnable, StreamListener {

    private static final Logger log = LoggerFactory.getLogger(ChatStreamTask.class);
    private static final String KEEP_ALIVE = "keep-alive";

    private final ChatService chatService;
    private final PreparedChat chat;
    private final SseEmitter emitter;
    private final long keepAliveNanos;
    private final AtomicBoolean open = new AtomicBoolean(true);
    private final AtomicBoolean timeLimitReached = new AtomicBoolean(false);
    private long lastWriteNanos = System.nanoTime();

    ChatStreamTask(ChatService chatService, PreparedChat chat, SseEmitter emitter, Duration keepAliveInterval) {
        this.chatService = chatService;
        this.chat = chat;
        this.emitter = emitter;
        this.keepAliveNanos = keepAliveInterval.toNanos();
        emitter.onCompletion(() -> open.set(false));
        emitter.onTimeout(this::onTimeLimit);
        emitter.onError(error -> open.set(false));
    }

    @Override
    public void run() {
        try {
            ChatResponse done = chatService.stream(chat, this);
            send(StreamEvents.DONE, StreamEvents.Done.of(done));
            emitter.complete();
        } catch (ClientDisconnectedException ex) {
            if (timeLimitReached.get()) {
                log.warn("Stream {} (model {}) reached its time limit", chat.requestId(), chat.model().id());
            } else {
                log.info("Caller left stream {} (model {})", chat.requestId(), chat.model().id());
            }
        } catch (ProviderTimeoutException ex) {
            fail(HttpStatus.GATEWAY_TIMEOUT, "Provider timeout", ex.getMessage());
        } catch (ProviderException ex) {
            fail(HttpStatus.BAD_GATEWAY, "Provider error", ex.getMessage());
        } catch (RuntimeException ex) {
            log.error("Stream {} failed", chat.requestId(), ex);
            fail(HttpStatus.INTERNAL_SERVER_ERROR, "Internal error", "The stream failed unexpectedly");
        }
    }

    /**
     * Runs on a container thread when the stream reaches its time limit: the caller gets an {@code error} event, and
     * the worker's next write stops the provider read (the call is then recorded as aborted).
     */
    private void onTimeLimit() {
        timeLimitReached.set(true);
        try {
            emitter.send(SseEmitter.event().name(StreamEvents.ERROR).data(new StreamEvents.Error("Stream time limit",
                    HttpStatus.GATEWAY_TIMEOUT.value(), "The stream reached its time limit"), MediaType.APPLICATION_JSON));
            emitter.complete();
        } catch (IOException | IllegalStateException ex) {
            log.info("Stream {} reached its time limit after the caller had left", chat.requestId());
        } finally {
            open.set(false);
        }
    }

    @Override
    public void onText(String text) {
        send(SseEmitter.event().name(StreamEvents.DELTA).data(new StreamEvents.Delta(text), MediaType.APPLICATION_JSON));
    }

    @Override
    public void onActivity() {
        if (System.nanoTime() - lastWriteNanos >= keepAliveNanos) {
            send(SseEmitter.event().comment(KEEP_ALIVE));
        }
    }

    private void fail(HttpStatus status, String title, String detail) {
        try {
            send(StreamEvents.ERROR, new StreamEvents.Error(title, status.value(), detail));
            emitter.complete();
        } catch (ClientDisconnectedException ex) {
            log.info("Caller left stream {} before its error could be sent", chat.requestId());
        }
    }

    private void send(String name, Object data) {
        send(SseEmitter.event().name(name).data(data, MediaType.APPLICATION_JSON));
    }

    private void send(SseEmitter.SseEventBuilder event) {
        if (!open.get()) {
            throw new ClientDisconnectedException(null);
        }
        try {
            emitter.send(event);
            lastWriteNanos = System.nanoTime();
        } catch (IOException | IllegalStateException ex) {
            open.set(false);
            throw new ClientDisconnectedException(ex);
        }
    }
}
