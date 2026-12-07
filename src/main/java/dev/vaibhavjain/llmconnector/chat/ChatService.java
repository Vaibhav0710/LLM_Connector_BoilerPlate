package dev.vaibhavjain.llmconnector.chat;

import dev.vaibhavjain.llmconnector.config.LlmProperties;
import dev.vaibhavjain.llmconnector.model.ModelCatalog;
import dev.vaibhavjain.llmconnector.model.ModelDefinition;
import dev.vaibhavjain.llmconnector.model.ModelUnavailableException;
import dev.vaibhavjain.llmconnector.provider.ChatCommand;
import dev.vaibhavjain.llmconnector.provider.ChatResult;
import dev.vaibhavjain.llmconnector.provider.ProviderAdapter;
import dev.vaibhavjain.llmconnector.provider.ProviderRegistry;
import dev.vaibhavjain.llmconnector.provider.StreamListener;
import dev.vaibhavjain.llmconnector.provider.StreamProgress;
import dev.vaibhavjain.llmconnector.provider.TokenCounts;
import dev.vaibhavjain.llmconnector.usage.BudgetService;
import dev.vaibhavjain.llmconnector.usage.TokenUsage;
import dev.vaibhavjain.llmconnector.usage.UsageRepository;
import dev.vaibhavjain.llmconnector.usage.UsageStatus;
import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/**
 * One chat call: pick the model, check its key and budget, call the provider, record the usage. A call that fails
 * before the provider sent anything is not recorded, because the provider reported no usage for it. A stream that
 * stops part-way (caller left, provider failed) is recorded as {@code ABORTED} with the usage known so far.
 */
@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    private final ModelCatalog modelCatalog;
    private final BudgetService budgetService;
    private final ProviderRegistry providerRegistry;
    private final UsageRepository usageRepository;
    private final Clock clock;
    private final int defaultMaxTokens;

    public ChatService(ModelCatalog modelCatalog, BudgetService budgetService, ProviderRegistry providerRegistry,
            UsageRepository usageRepository, Clock clock, LlmProperties properties) {
        this.modelCatalog = modelCatalog;
        this.budgetService = budgetService;
        this.providerRegistry = providerRegistry;
        this.usageRepository = usageRepository;
        this.clock = clock;
        this.defaultMaxTokens = properties.defaultMaxTokens();
    }

    /**
     * Runs every check that can refuse a call before anything is sent: unknown model (404), no key (409), budget
     * used up (429).
     */
    public PreparedChat prepare(ChatRequest request, String queryModel) {
        ModelDefinition model = modelCatalog.resolve(request.model(), queryModel);
        if (!model.isAvailable()) {
            throw new ModelUnavailableException(model.id(), model.provider().name());
        }
        budgetService.checkAvailable(model);
        int maxTokens = request.maxTokens() != null ? request.maxTokens() : defaultMaxTokens;
        ChatCommand command = new ChatCommand(
                model.provider(), model.providerModel(), request.messages(), maxTokens, request.temperature());
        return new PreparedChat(UUID.randomUUID(), model, command);
    }

    public ChatResponse chat(ChatRequest request, String queryModel) {
        PreparedChat chat = prepare(request, queryModel);
        ChatResult result = adapterFor(chat).chat(chat.command());
        record(chat, result.usage(), result.usage() == null ? UsageStatus.USAGE_UNKNOWN : UsageStatus.COMPLETED);
        return toResponse(chat, result);
    }

    /**
     * Streams the reply, passing each piece of text to {@code listener}, and returns the finished reply. If the
     * listener throws {@link ClientDisconnectedException}, the provider read stops and that exception is rethrown
     * after the call is recorded.
     */
    public ChatResponse stream(PreparedChat chat, StreamListener listener) {
        StreamProgress progress = new StreamProgress(listener);
        try {
            adapterFor(chat).stream(chat.command(), progress);
        } catch (RuntimeException ex) {
            // Caller left, provider failed, or something unexpected: once the provider has sent data it may have
            // billed, so the usage known so far is recorded whatever the cause.
            if (ex instanceof ClientDisconnectedException || progress.started()) {
                record(chat, progress.usage(), UsageStatus.ABORTED);
            }
            throw ex;
        }
        ChatResult result = progress.toResult();
        record(chat, result.usage(), result.usage() == null ? UsageStatus.USAGE_UNKNOWN : UsageStatus.COMPLETED);
        return toResponse(chat, result);
    }

    private ProviderAdapter adapterFor(PreparedChat chat) {
        return providerRegistry.adapterFor(chat.model().provider().type());
    }

    private static ChatResponse toResponse(PreparedChat chat, ChatResult result) {
        return new ChatResponse(chat.requestId(), chat.model().id(), result.content(), result.finishReason(),
                ChatResponse.Usage.of(result.usage()));
    }

    /**
     * The provider has already answered and been paid, so a ledger failure must not cost the caller the reply. It is
     * logged loudly instead, because the budget will undercount this call.
     */
    private void record(PreparedChat chat, TokenCounts counts, UsageStatus status) {
        TokenCounts known = counts == null ? new TokenCounts(0, 0) : counts;
        TokenUsage usage = new TokenUsage(chat.requestId(), chat.model().id(), known.promptTokens(),
                known.completionTokens(), status, clock.instant());
        try {
            usageRepository.save(usage);
        } catch (DataAccessException ex) {
            log.error("Could not record usage of request {} (model {}, {} tokens); budgets will undercount it",
                    usage.requestId(), usage.modelId(), usage.totalTokens(), ex);
        }
    }
}
