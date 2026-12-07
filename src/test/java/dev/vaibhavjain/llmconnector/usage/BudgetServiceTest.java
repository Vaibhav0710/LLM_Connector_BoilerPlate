package dev.vaibhavjain.llmconnector.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.vaibhavjain.llmconnector.model.ModelDefinition;
import dev.vaibhavjain.llmconnector.provider.MaxTokensParam;
import dev.vaibhavjain.llmconnector.provider.ProviderSettings;
import dev.vaibhavjain.llmconnector.provider.ProviderType;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class BudgetServiceTest {

    /** Late on New Year's Eve, so the day and month windows both roll over into the next year. */
    private static final Instant NOW = Instant.parse("2026-12-31T22:30:00Z");
    private static final Instant START_OF_DAY = Instant.parse("2026-12-31T00:00:00Z");
    private static final Instant START_OF_MONTH = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant NEXT_RESET = Instant.parse("2027-01-01T00:00:00Z");

    private final UsageRepository usageRepository = mock(UsageRepository.class);
    private final BudgetService budgetService =
            new BudgetService(usageRepository, Clock.fixed(NOW, ZoneOffset.UTC));

    private static ModelDefinition model(Long dailyBudget, Long monthlyBudget) {
        ProviderSettings groq = new ProviderSettings("groq", ProviderType.OPENAI_COMPATIBLE,
                "https://api.groq.com/openai/v1", "gsk_test", true, MaxTokensParam.MAX_TOKENS);
        return new ModelDefinition("groq-gpt-oss-20b", groq, "openai/gpt-oss-20b", dailyBudget, monthlyBudget);
    }

    @Test
    void modelWithoutCapsHasNoBudgetWindowsAndNeedsNoQuery() {
        ModelBudget budget = budgetService.budgetOf(model(null, null));

        assertThat(budget.daily()).isNull();
        assertThat(budget.monthly()).isNull();
        verify(usageRepository, never()).sumTotalTokensSince(anyString(), any());
    }

    @Test
    void dailyWindowCountsFromMidnightUtcAndResetsAtNextMidnight() {
        when(usageRepository.sumTotalTokensSince("groq-gpt-oss-20b", START_OF_DAY)).thenReturn(12_450L);

        BudgetWindow daily = budgetService.budgetOf(model(100_000L, null)).daily();

        assertThat(daily).isEqualTo(new BudgetWindow(100_000L, 12_450L, 87_550L, NEXT_RESET));
    }

    @Test
    void monthlyWindowCountsFromFirstOfMonthAndResetsOnFirstOfNextMonth() {
        when(usageRepository.sumTotalTokensSince("groq-gpt-oss-20b", START_OF_MONTH)).thenReturn(1_500_000L);

        BudgetWindow monthly = budgetService.budgetOf(model(null, 2_000_000L)).monthly();

        assertThat(monthly).isEqualTo(new BudgetWindow(2_000_000L, 1_500_000L, 500_000L, NEXT_RESET));
    }

    @Test
    void remainingNeverGoesBelowZeroWhenUsageOvershootsTheCap() {
        when(usageRepository.sumTotalTokensSince("groq-gpt-oss-20b", START_OF_DAY)).thenReturn(100_900L);

        BudgetWindow daily = budgetService.budgetOf(model(100_000L, null)).daily();

        assertThat(daily.used()).isEqualTo(100_900L);
        assertThat(daily.remaining()).isZero();
    }

    @Test
    void reportsBothWindowsWhenBothCapsAreSet() {
        when(usageRepository.sumTotalTokensSince("groq-gpt-oss-20b", START_OF_DAY)).thenReturn(10L);
        when(usageRepository.sumTotalTokensSince("groq-gpt-oss-20b", START_OF_MONTH)).thenReturn(300L);

        ModelBudget budget = budgetService.budgetOf(model(100L, 1_000L));

        assertThat(budget.daily().remaining()).isEqualTo(90L);
        assertThat(budget.monthly().remaining()).isEqualTo(700L);
    }

    @Test
    void checkAvailablePassesWhileTokensAreLeft() {
        when(usageRepository.sumTotalTokensSince("groq-gpt-oss-20b", START_OF_DAY)).thenReturn(99L);
        when(usageRepository.sumTotalTokensSince("groq-gpt-oss-20b", START_OF_MONTH)).thenReturn(99L);

        assertThatCode(() -> budgetService.checkAvailable(model(100L, 1_000L))).doesNotThrowAnyException();
    }

    @Test
    void checkAvailablePassesForAModelWithoutCaps() {
        assertThatCode(() -> budgetService.checkAvailable(model(null, null))).doesNotThrowAnyException();
    }

    @Test
    void checkAvailableRefusesWhenTheDailyBudgetIsSpentAndSaysWhenToRetry() {
        when(usageRepository.sumTotalTokensSince("groq-gpt-oss-20b", START_OF_DAY)).thenReturn(100L);

        BudgetExceededException ex = catchThrowableOfType(BudgetExceededException.class,
                () -> budgetService.checkAvailable(model(100L, null)));

        assertThat(ex.window()).isEqualTo("daily");
        assertThat(ex.resetsAt()).isEqualTo(NEXT_RESET);
        assertThat(ex.retryAfterSeconds()).isEqualTo(5_400L);
        assertThat(ex).hasMessageContaining("groq-gpt-oss-20b");
    }

    @Test
    void checkAvailableRefusesWhenTheMonthlyBudgetIsSpent() {
        when(usageRepository.sumTotalTokensSince("groq-gpt-oss-20b", START_OF_DAY)).thenReturn(0L);
        when(usageRepository.sumTotalTokensSince("groq-gpt-oss-20b", START_OF_MONTH)).thenReturn(1_200L);

        BudgetExceededException ex = catchThrowableOfType(BudgetExceededException.class,
                () -> budgetService.checkAvailable(model(100L, 1_000L)));

        assertThat(ex.window()).isEqualTo("monthly");
    }
}
