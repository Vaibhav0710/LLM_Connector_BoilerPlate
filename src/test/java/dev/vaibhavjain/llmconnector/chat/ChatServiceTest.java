package dev.vaibhavjain.llmconnector.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import dev.vaibhavjain.llmconnector.config.LlmProperties;
import dev.vaibhavjain.llmconnector.model.ModelCatalog;
import dev.vaibhavjain.llmconnector.model.ModelDefinition;
import dev.vaibhavjain.llmconnector.model.ModelUnavailableException;
import dev.vaibhavjain.llmconnector.provider.ChatCommand;
import dev.vaibhavjain.llmconnector.provider.ChatMessage;
import dev.vaibhavjain.llmconnector.provider.ChatResult;
import dev.vaibhavjain.llmconnector.provider.ChatRole;
import dev.vaibhavjain.llmconnector.provider.MaxTokensParam;
import dev.vaibhavjain.llmconnector.provider.ProviderAdapter;
import dev.vaibhavjain.llmconnector.provider.ProviderException;
import dev.vaibhavjain.llmconnector.provider.ProviderRegistry;
import dev.vaibhavjain.llmconnector.provider.ProviderSettings;
import dev.vaibhavjain.llmconnector.provider.ProviderType;
import dev.vaibhavjain.llmconnector.provider.StreamProgress;
import dev.vaibhavjain.llmconnector.provider.TokenCounts;
import dev.vaibhavjain.llmconnector.usage.BudgetExceededException;
import dev.vaibhavjain.llmconnector.usage.BudgetService;
import dev.vaibhavjain.llmconnector.usage.TokenUsage;
import dev.vaibhavjain.llmconnector.usage.UsageRepository;
import dev.vaibhavjain.llmconnector.usage.UsageStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;

class ChatServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-08T10:00:00Z");
    private static final int DEFAULT_MAX_TOKENS = 4096;
    private static final List<ChatMessage> MESSAGES = List.of(new ChatMessage(ChatRole.USER, "Hi"));

    private final ModelCatalog catalog = mock(ModelCatalog.class);
    private final BudgetService budgetService = mock(BudgetService.class);
    private final ProviderRegistry registry = mock(ProviderRegistry.class);
    private final ProviderAdapter adapter = mock(ProviderAdapter.class);
    private final UsageRepository usageRepository = mock(UsageRepository.class);

    private final ChatService chatService = new ChatService(catalog, budgetService, registry, usageRepository,
            Clock.fixed(NOW, ZoneOffset.UTC), new LlmProperties("local-qwen", DEFAULT_MAX_TOKENS,
                    new LlmProperties.Http(Duration.ofSeconds(10), Duration.ofSeconds(120)), Map.of(), List.of()));

    private final ModelDefinition groqModel = new ModelDefinition("groq-gpt-oss-20b", new ProviderSettings(
            "groq", ProviderType.OPENAI_COMPATIBLE, "https://api.groq.com/openai/v1", "gsk_test", true, MaxTokensParam.MAX_TOKENS),
            "openai/gpt-oss-20b", 100_000L, null);

    @BeforeEach
    void wireMocks() {
        when(catalog.resolve("groq-gpt-oss-20b", null)).thenReturn(groqModel);
        when(registry.adapterFor(ProviderType.OPENAI_COMPATIBLE)).thenReturn(adapter);
    }

    private TokenUsage recordedUsage() {
        ArgumentCaptor<TokenUsage> captor = ArgumentCaptor.forClass(TokenUsage.class);
        verify(usageRepository).save(captor.capture());
        return captor.getValue();
    }

    @Test
    void sendsTheResolvedModelWithTheDefaultMaxTokensAndRecordsUsage() {
        when(adapter.chat(any())).thenReturn(new ChatResult("Hello!", "stop", new TokenCounts(9, 12)));

        ChatResponse response = chatService.chat(new ChatRequest("groq-gpt-oss-20b", MESSAGES, null, null), null);

        ArgumentCaptor<ChatCommand> command = ArgumentCaptor.forClass(ChatCommand.class);
        verify(adapter).chat(command.capture());
        assertThat(command.getValue().providerModel()).isEqualTo("openai/gpt-oss-20b");
        assertThat(command.getValue().maxTokens()).isEqualTo(DEFAULT_MAX_TOKENS);
        assertThat(command.getValue().messages()).isEqualTo(MESSAGES);

        assertThat(response.model()).isEqualTo("groq-gpt-oss-20b");
        assertThat(response.content()).isEqualTo("Hello!");
        assertThat(response.finishReason()).isEqualTo("stop");
        assertThat(response.usage()).isEqualTo(new ChatResponse.Usage(9, 12, 21));

        TokenUsage usage = recordedUsage();
        assertThat(usage.requestId()).isEqualTo(response.requestId());
        assertThat(usage.modelId()).isEqualTo("groq-gpt-oss-20b");
        assertThat(usage.totalTokens()).isEqualTo(21);
        assertThat(usage.status()).isEqualTo(UsageStatus.COMPLETED);
        assertThat(usage.createdAt()).isEqualTo(NOW);
    }

    @Test
    void passesTheCallersMaxTokensAndTemperature() {
        when(adapter.chat(any())).thenReturn(new ChatResult("Hi", "stop", new TokenCounts(1, 1)));

        chatService.chat(new ChatRequest("groq-gpt-oss-20b", MESSAGES, 200, 0.4), null);

        ArgumentCaptor<ChatCommand> command = ArgumentCaptor.forClass(ChatCommand.class);
        verify(adapter).chat(command.capture());
        assertThat(command.getValue().maxTokens()).isEqualTo(200);
        assertThat(command.getValue().temperature()).isEqualTo(0.4);
    }

    @Test
    void refusesAModelWhoseProviderHasNoKeyBeforeAnyOtherWork() {
        ModelDefinition keyless = new ModelDefinition("claude-opus", new ProviderSettings(
                "anthropic", ProviderType.ANTHROPIC, "https://api.anthropic.com", null, true, MaxTokensParam.MAX_TOKENS),
                "claude-opus-5-5", null, null);
        when(catalog.resolve("claude-opus", null)).thenReturn(keyless);

        assertThatThrownBy(() -> chatService.chat(new ChatRequest("claude-opus", MESSAGES, null, null), null))
                .isInstanceOf(ModelUnavailableException.class)
                .hasMessageContaining("anthropic");
        verifyNoInteractions(budgetService, registry, usageRepository);
    }

    @Test
    void doesNotCallTheProviderWhenTheBudgetIsSpent() {
        doThrow(new BudgetExceededException("groq-gpt-oss-20b", "daily", NOW, 1L))
                .when(budgetService).checkAvailable(groqModel);

        assertThatThrownBy(() -> chatService.chat(new ChatRequest("groq-gpt-oss-20b", MESSAGES, null, null), null))
                .isInstanceOf(BudgetExceededException.class);
        verify(adapter, never()).chat(any());
        verifyNoInteractions(usageRepository);
    }

    @Test
    void recordsNothingWhenTheProviderFails() {
        when(adapter.chat(any())).thenThrow(new ProviderException("Provider 'groq' answered HTTP 500"));

        assertThatThrownBy(() -> chatService.chat(new ChatRequest("groq-gpt-oss-20b", MESSAGES, null, null), null))
                .isInstanceOf(ProviderException.class);
        verifyNoInteractions(usageRepository);
    }

    @Test
    void recordsUsageUnknownWhenTheProviderReportsNoUsage() {
        when(adapter.chat(any())).thenReturn(new ChatResult("Hi", "stop", null));

        ChatResponse response = chatService.chat(new ChatRequest("groq-gpt-oss-20b", MESSAGES, null, null), null);

        assertThat(response.usage()).isNull();
        TokenUsage usage = recordedUsage();
        assertThat(usage.status()).isEqualTo(UsageStatus.USAGE_UNKNOWN);
        assertThat(usage.totalTokens()).isZero();
    }

    @Test
    void stillReturnsThePaidForReplyWhenTheUsageRowCannotBeSaved() {
        when(adapter.chat(any())).thenReturn(new ChatResult("Hello!", "stop", new TokenCounts(9, 12)));
        doThrow(new DataAccessResourceFailureException("connection lost")).when(usageRepository).save(any());

        ChatResponse response = chatService.chat(new ChatRequest("groq-gpt-oss-20b", MESSAGES, null, null), null);

        assertThat(response.content()).isEqualTo("Hello!");
        assertThat(response.usage().totalTokens()).isEqualTo(21);
    }

    private PreparedChat prepared() {
        return chatService.prepare(new ChatRequest("groq-gpt-oss-20b", MESSAGES, null, null), null);
    }

    @Test
    void streamPassesEachPieceOnAndRecordsTheCompletedUsage() {
        doAnswer(call -> {
            StreamProgress progress = call.getArgument(1);
            progress.activity();
            progress.promptTokens(5);
            progress.text("Hel");
            progress.text("lo");
            progress.completionTokens(2);
            progress.finishReason("stop");
            return null;
        }).when(adapter).stream(any(), any());
        List<String> pieces = new ArrayList<>();
        PreparedChat chat = prepared();

        ChatResponse done = chatService.stream(chat, pieces::add);

        assertThat(pieces).containsExactly("Hel", "lo");
        assertThat(done.requestId()).isEqualTo(chat.requestId());
        assertThat(done.content()).isEqualTo("Hello");
        assertThat(done.usage()).isEqualTo(new ChatResponse.Usage(5, 2, 7));
        TokenUsage usage = recordedUsage();
        assertThat(usage.requestId()).isEqualTo(chat.requestId());
        assertThat(usage.status()).isEqualTo(UsageStatus.COMPLETED);
        assertThat(usage.totalTokens()).isEqualTo(7);
    }

    @Test
    void callerWhoLeavesMidStreamIsRecordedAsAbortedWithTheUsageSoFar() {
        doAnswer(call -> {
            StreamProgress progress = call.getArgument(1);
            progress.activity();
            progress.promptTokens(5);
            progress.text("Hel");
            return null;
        }).when(adapter).stream(any(), any());
        ClientDisconnectedException gone = new ClientDisconnectedException(null);

        assertThatThrownBy(() -> chatService.stream(prepared(), text -> {
            throw gone;
        })).isSameAs(gone);

        TokenUsage usage = recordedUsage();
        assertThat(usage.status()).isEqualTo(UsageStatus.ABORTED);
        assertThat(usage.promptTokens()).isEqualTo(5);
        assertThat(usage.completionTokens()).isZero();
    }

    @Test
    void providerFailureAfterTheStreamStartedIsRecordedAsAborted() {
        doAnswer(call -> {
            StreamProgress progress = call.getArgument(1);
            progress.activity();
            progress.promptTokens(25);
            throw new ProviderException("Provider 'groq' reported an error during the stream: overloaded_error");
        }).when(adapter).stream(any(), any());

        assertThatThrownBy(() -> chatService.stream(prepared(), text -> { }))
                .isInstanceOf(ProviderException.class);
        assertThat(recordedUsage().status()).isEqualTo(UsageStatus.ABORTED);
    }

    @Test
    void providerFailureBeforeAnyDataRecordsNothing() {
        doThrow(new ProviderException("Provider 'groq' answered HTTP 401")).when(adapter).stream(any(), any());
        PreparedChat chat = prepared();

        assertThatThrownBy(() -> chatService.stream(chat, text -> { })).isInstanceOf(ProviderException.class);
        verify(usageRepository, never()).save(any());
    }

    @Test
    void streamWithoutReportedUsageIsRecordedAsUsageUnknown() {
        doAnswer(call -> {
            StreamProgress progress = call.getArgument(1);
            progress.activity();
            progress.text("Hi");
            return null;
        }).when(adapter).stream(any(), any());

        ChatResponse done = chatService.stream(prepared(), text -> { });

        assertThat(done.usage()).isNull();
        assertThat(recordedUsage().status()).isEqualTo(UsageStatus.USAGE_UNKNOWN);
    }

    @Test
    void prepareRunsTheSameChecksAsChat() {
        doThrow(new BudgetExceededException("groq-gpt-oss-20b", "daily", NOW, 1L))
                .when(budgetService).checkAvailable(groqModel);

        assertThatThrownBy(this::prepared).isInstanceOf(BudgetExceededException.class);
        verify(adapter, never()).stream(any(), any());
    }

    @Test
    void unexpectedFailureAfterTheStreamStartedIsStillRecordedAsAborted() {
        doAnswer(call -> {
            StreamProgress progress = call.getArgument(1);
            progress.activity();
            progress.promptTokens(40);
            throw new IllegalStateException("unexpected event shape");
        }).when(adapter).stream(any(), any());

        assertThatThrownBy(() -> chatService.stream(prepared(), text -> { }))
                .isInstanceOf(IllegalStateException.class);
        TokenUsage usage = recordedUsage();
        assertThat(usage.status()).isEqualTo(UsageStatus.ABORTED);
        assertThat(usage.promptTokens()).isEqualTo(40);
    }
}
