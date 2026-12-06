package dev.vaibhavjain.llmconnector.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

/** Runs against the local llm_connector_test database; each test is rolled back. */
@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import(UsageRepository.class)
class UsageRepositoryTest {

    private static final Instant SINCE = Instant.parse("2026-12-06T00:00:00Z");

    @Autowired
    private UsageRepository usageRepository;

    private static TokenUsage usage(String modelId, int prompt, int completion, Instant at) {
        return new TokenUsage(UUID.randomUUID(), modelId, prompt, completion, UsageStatus.COMPLETED, at);
    }

    @Test
    void sumIsZeroWhenTheModelHasNoUsage() {
        assertThat(usageRepository.sumTotalTokensSince("local-qwen", SINCE)).isZero();
    }

    @Test
    void sumsTotalTokensOfTheModelFromTheGivenInstant() {
        usageRepository.save(usage("local-qwen", 10, 20, SINCE));
        usageRepository.save(usage("local-qwen", 5, 7, SINCE.plusSeconds(3_600)));

        assertThat(usageRepository.sumTotalTokensSince("local-qwen", SINCE)).isEqualTo(42L);
    }

    @Test
    void ignoresUsageBeforeTheWindowAndUsageOfOtherModels() {
        usageRepository.save(usage("local-qwen", 100, 100, SINCE.minusSeconds(1)));
        usageRepository.save(usage("groq-gpt-oss-20b", 100, 100, SINCE.plusSeconds(60)));
        usageRepository.save(usage("local-qwen", 1, 2, SINCE.plusSeconds(60)));

        assertThat(usageRepository.sumTotalTokensSince("local-qwen", SINCE)).isEqualTo(3L);
    }

    @Test
    void refusesToRecordTheSameRequestTwice() {
        TokenUsage first = usage("local-qwen", 1, 1, SINCE);
        usageRepository.save(first);

        assertThatThrownBy(() -> usageRepository.save(first))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
