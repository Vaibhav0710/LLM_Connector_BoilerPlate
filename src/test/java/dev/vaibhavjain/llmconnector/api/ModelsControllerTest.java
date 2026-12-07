package dev.vaibhavjain.llmconnector.api;

import static org.assertj.core.api.Assertions.assertThat;

import dev.vaibhavjain.llmconnector.usage.TokenUsage;
import dev.vaibhavjain.llmconnector.usage.UsageRepository;
import dev.vaibhavjain.llmconnector.usage.UsageStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;

/** Full app on the local test database; each test is rolled back. Keys are pinned so a real .env can't change results. */
@SpringBootTest(properties = {
        "llm.providers.groq.api-key=",
        "llm.providers.gemini.api-key=AIza_test_secret_value",
        "llm.providers.anthropic.api-key="})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ModelsControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-31T22:30:00Z");

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private UsageRepository usageRepository;

    @Autowired
    private JdbcClient jdbcClient;

    /** Start from an empty ledger; the delete is rolled back with the rest of the test. */
    @BeforeEach
    void emptyLedger() {
        jdbcClient.sql("delete from token_usage").update();
    }

    private void recordUsage(String modelId, int prompt, int completion, Instant at) {
        usageRepository.save(new TokenUsage(UUID.randomUUID(), modelId, prompt, completion, UsageStatus.COMPLETED, at));
    }

    @Test
    void listsEveryConfiguredModelInOrder() {
        assertThat(mvc.get().uri("/api/v1/models"))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$[*].id")
                .asArray()
                .containsExactly("local-qwen", "groq-gpt-oss-20b", "gemini-flash", "claude-opus");
    }

    @Test
    void showsProviderDetailsAndAvailability() {
        var json = assertThat(mvc.get().uri("/api/v1/models")).hasStatusOk().bodyJson();

        json.extractingPath("$[0].provider").isEqualTo("ollama");
        json.extractingPath("$[0].providerModel").isEqualTo("qwen3.5:4b");
        json.extractingPath("$[0].available").isEqualTo(true);
        json.extractingPath("$[1].available").isEqualTo(false);
        json.extractingPath("$[2].available").isEqualTo(true);
    }

    @Test
    void modelWithoutCapsShowsNullBudgetWindows() {
        var json = assertThat(mvc.get().uri("/api/v1/models")).hasStatusOk().bodyJson();

        json.extractingPath("$[0].budget.daily").isNull();
        json.extractingPath("$[0].budget.monthly").isNull();
    }

    @Test
    void dailyBudgetReflectsTodaysUsageOnly() {
        recordUsage("groq-gpt-oss-20b", 100, 50, NOW.minusSeconds(3_600));
        recordUsage("groq-gpt-oss-20b", 999, 1, Instant.parse("2026-12-30T23:59:59Z"));

        var json = assertThat(mvc.get().uri("/api/v1/models")).hasStatusOk().bodyJson();

        json.extractingPath("$[1].budget.daily.limit").isEqualTo(100_000);
        json.extractingPath("$[1].budget.daily.used").isEqualTo(150);
        json.extractingPath("$[1].budget.daily.remaining").isEqualTo(99_850);
        json.extractingPath("$[1].budget.daily.resetsAt").isEqualTo("2027-01-01T00:00:00Z");
        json.extractingPath("$[1].budget.monthly").isNull();
    }

    @Test
    void monthlyBudgetReflectsTheWholeMonth() {
        recordUsage("gemini-flash", 400, 100, Instant.parse("2026-12-02T08:00:00Z"));

        var json = assertThat(mvc.get().uri("/api/v1/models")).hasStatusOk().bodyJson();

        json.extractingPath("$[2].budget.monthly.used").isEqualTo(500);
        json.extractingPath("$[2].budget.monthly.remaining").isEqualTo(1_999_500);
        json.extractingPath("$[2].budget.daily.used").isEqualTo(0);
    }

    @Test
    void neverExposesProviderApiKeys() {
        assertThat(mvc.get().uri("/api/v1/models"))
                .hasStatusOk()
                .bodyText()
                .doesNotContain("AIza_test_secret_value")
                .doesNotContain("apiKey");
    }
}
