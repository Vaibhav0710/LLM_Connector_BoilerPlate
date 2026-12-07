package dev.vaibhavjain.llmconnector.chat;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.vaibhavjain.llmconnector.model.ModelDefinition;
import dev.vaibhavjain.llmconnector.provider.ChatCommand;
import dev.vaibhavjain.llmconnector.provider.ChatMessage;
import dev.vaibhavjain.llmconnector.provider.ChatRole;
import dev.vaibhavjain.llmconnector.provider.MaxTokensParam;
import dev.vaibhavjain.llmconnector.provider.ProviderSettings;
import dev.vaibhavjain.llmconnector.provider.ProviderType;
import dev.vaibhavjain.llmconnector.provider.StreamListener;
import java.io.IOException;
import org.mockito.ArgumentCaptor;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

class ChatStreamTaskTest {

    private final ChatService chatService = mock(ChatService.class);
    private final SseEmitter emitter = mock(SseEmitter.class);

    private final PreparedChat chat = new PreparedChat(UUID.randomUUID(), new ModelDefinition("local-qwen",
            new ProviderSettings("ollama", ProviderType.OPENAI_COMPATIBLE, "http://localhost:11434/v1", null, false,
                    MaxTokensParam.MAX_TOKENS), "qwen3.5:4b", null, null),
            new ChatCommand(null, "qwen3.5:4b", List.of(new ChatMessage(ChatRole.USER, "Hi")), 16, null));

    private final ChatResponse done = new ChatResponse(chat.requestId(), "local-qwen", "Hi", "stop",
            new ChatResponse.Usage(1, 1, 2));

    @Test
    void sendsAKeepAliveWhileTheProviderIsBusyWithoutText() throws IOException {
        when(chatService.stream(eq(chat), any())).thenAnswer(call -> {
            StreamListener listener = call.getArgument(1);
            listener.onActivity();
            return done;
        });

        new ChatStreamTask(chatService, chat, emitter, Duration.ZERO).run();

        verify(emitter, times(2)).send(any(SseEmitter.SseEventBuilder.class));
        verify(emitter).complete();
    }

    @Test
    void sendsNoKeepAliveBeforeTheIntervalHasPassed() throws IOException {
        when(chatService.stream(eq(chat), any())).thenAnswer(call -> {
            StreamListener listener = call.getArgument(1);
            listener.onActivity();
            return done;
        });

        new ChatStreamTask(chatService, chat, emitter, Duration.ofHours(1)).run();

        verify(emitter, times(1)).send(any(SseEmitter.SseEventBuilder.class));
    }

    @Test
    void aCallerWhoLeftDuringThinkingIsNoticedByTheKeepAlive() throws IOException {
        doThrow(new IOException("Broken pipe")).when(emitter).send(any(SseEmitter.SseEventBuilder.class));
        when(chatService.stream(eq(chat), any())).thenAnswer(call -> {
            StreamListener listener = call.getArgument(1);
            assertThatThrownBy(listener::onActivity).isInstanceOf(ClientDisconnectedException.class);
            throw new ClientDisconnectedException(null);
        });

        new ChatStreamTask(chatService, chat, emitter, Duration.ZERO).run();

        verify(emitter, never()).complete();
    }

    @Test
    void hittingTheStreamTimeLimitSendsAnErrorEventAndCompletes() throws IOException {
        new ChatStreamTask(chatService, chat, emitter, Duration.ZERO);
        ArgumentCaptor<Runnable> onTimeout = ArgumentCaptor.forClass(Runnable.class);
        verify(emitter).onTimeout(onTimeout.capture());

        onTimeout.getValue().run();

        verify(emitter).send(any(SseEmitter.SseEventBuilder.class));
        verify(emitter).complete();
    }
}
