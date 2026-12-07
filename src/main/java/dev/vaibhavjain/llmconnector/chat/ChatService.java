package dev.vaibhavjain.llmconnector.chat;

import dev.vaibhavjain.llmconnector.config.LlmProperties;
import dev.vaibhavjain.llmconnector.model.ModelCatalog;
import dev.vaibhavjain.llmconnector.model.ModelDefinition;
import dev.vaibhavjain.llmconnector.model.ModelUnavailableException;
import dev.vaibhavjain.llmconnector.provider.ChatCommand;
import dev.vaibhavjain.llmconnector.provider.ChatResult;
import dev.vaibhavjain.llmconnector.provider.ProviderRegistry;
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
 * One chat call: pick the model, check its key and budget, call the provider, record the usage. Failed calls are
 * not recorded, because the provider reported no usage for them.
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

    public ChatResponse chat(ChatRequest request, String queryModel) {
        ModelDefinition model = modelCatalog.resolve(request.model(), queryModel);
        if (!model.isAvailable()) {
            throw new ModelUnavailableException(model.id(), model.provider().name());
        }
        budgetService.checkAvailable(model);

        int maxTokens = request.maxTokens() != null ? request.maxTokens() : defaultMaxTokens;
        ChatCommand command = new ChatCommand(
                model.provider(), model.providerModel(), request.messages(), maxTokens, request.temperature());
        ChatResult result = providerRegistry.adapterFor(model.provider().type()).chat(command);

        UUID requestId = UUID.randomUUID();
        record(toUsage(requestId, model.id(), result.usage()));
        return new ChatResponse(requestId, model.id(), result.content(), result.finishReason(),
                ChatResponse.Usage.of(result.usage()));
    }

    /**
     * The provider has already answered and been paid, so a ledger failure must not cost the caller the reply. It is
     * logged loudly instead, because the budget will undercount this call.
     */
    private void record(TokenUsage usage) {
        try {
            usageRepository.save(usage);
        } catch (DataAccessException ex) {
            log.error("Could not record usage of request {} (model {}, {} tokens); budgets will undercount it",
                    usage.requestId(), usage.modelId(), usage.totalTokens(), ex);
        }
    }

    private TokenUsage toUsage(UUID requestId, String modelId, TokenCounts counts) {
        if (counts == null) {
            return new TokenUsage(requestId, modelId, 0, 0, UsageStatus.USAGE_UNKNOWN, clock.instant());
        }
        return new TokenUsage(requestId, modelId, counts.promptTokens(), counts.completionTokens(),
                UsageStatus.COMPLETED, clock.instant());
    }
}
