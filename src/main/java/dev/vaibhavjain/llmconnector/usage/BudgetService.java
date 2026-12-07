package dev.vaibhavjain.llmconnector.usage;

import dev.vaibhavjain.llmconnector.model.ModelDefinition;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.springframework.stereotype.Service;

/** Works out how many tokens each model has used and has left in its UTC day and month. */
@Service
public class BudgetService {

    private static final String DAILY = "daily";
    private static final String MONTHLY = "monthly";
    private static final long MILLIS_PER_SECOND = 1_000L;

    private final UsageRepository usageRepository;
    private final Clock clock;

    public BudgetService(UsageRepository usageRepository, Clock clock) {
        this.usageRepository = usageRepository;
        this.clock = clock;
    }

    public ModelBudget budgetOf(ModelDefinition model) {
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        BudgetWindow daily = window(model.id(), model.dailyTokenBudget(), today, today.plusDays(1));
        LocalDate firstOfMonth = today.withDayOfMonth(1);
        BudgetWindow monthly = window(model.id(), model.monthlyTokenBudget(), firstOfMonth, firstOfMonth.plusMonths(1));
        return new ModelBudget(daily, monthly);
    }

    /**
     * Refuses a call when the model's daily or monthly budget is used up. The monthly window is checked first: when
     * both are spent, it resets later, so its time is the honest answer to "when can I retry?".
     *
     * @throws BudgetExceededException if a window has no tokens left
     */
    public void checkAvailable(ModelDefinition model) {
        ModelBudget budget = budgetOf(model);
        refuseIfSpent(model.id(), MONTHLY, budget.monthly());
        refuseIfSpent(model.id(), DAILY, budget.daily());
    }

    private void refuseIfSpent(String modelId, String windowName, BudgetWindow window) {
        if (window != null && window.remaining() <= 0) {
            throw new BudgetExceededException(modelId, windowName, window.resetsAt(), secondsUntil(window.resetsAt()));
        }
    }

    /** Whole seconds until {@code instant}, rounded up and at least 1, as {@code Retry-After} needs. */
    private long secondsUntil(Instant instant) {
        long millis = Duration.between(clock.instant(), instant).toMillis();
        return Math.max(1, (millis + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND);
    }

    private BudgetWindow window(String modelId, Long limit, LocalDate start, LocalDate end) {
        if (limit == null) {
            return null;
        }
        long used = usageRepository.sumTotalTokensSince(modelId, startOfDayUtc(start));
        return new BudgetWindow(limit, used, Math.max(0, limit - used), startOfDayUtc(end));
    }

    private static Instant startOfDayUtc(LocalDate date) {
        return date.atStartOfDay(ZoneOffset.UTC).toInstant();
    }
}
