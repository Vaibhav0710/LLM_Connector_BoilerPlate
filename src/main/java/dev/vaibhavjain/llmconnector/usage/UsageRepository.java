package dev.vaibhavjain.llmconnector.usage;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads and writes the {@code token_usage} ledger. */
@Repository
public class UsageRepository {

    private static final String INSERT = """
            insert into token_usage
                (request_id, model_id, prompt_tokens, completion_tokens, total_tokens, status, created_at)
            values (:requestId, :modelId, :promptTokens, :completionTokens, :totalTokens, :status, :createdAt)
            """;

    private static final String SUM_SINCE = """
            select coalesce(sum(total_tokens), 0)
            from token_usage
            where model_id = :modelId and created_at >= :since
            """;

    private final JdbcClient jdbcClient;

    public UsageRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public void save(TokenUsage usage) {
        jdbcClient.sql(INSERT)
                .param("requestId", usage.requestId())
                .param("modelId", usage.modelId())
                .param("promptTokens", usage.promptTokens())
                .param("completionTokens", usage.completionTokens())
                .param("totalTokens", usage.totalTokens())
                .param("status", usage.status().name())
                .param("createdAt", toOffsetDateTime(usage.createdAt()))
                .update();
    }

    /** Total tokens the model used from {@code since} (inclusive) until now. */
    public long sumTotalTokensSince(String modelId, Instant since) {
        return jdbcClient.sql(SUM_SINCE)
                .param("modelId", modelId)
                .param("since", toOffsetDateTime(since))
                .query(Long.class)
                .single();
    }

    private static OffsetDateTime toOffsetDateTime(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
