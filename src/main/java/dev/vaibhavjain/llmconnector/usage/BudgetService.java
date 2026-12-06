package dev.vaibhavjain.llmconnector.usage;

import dev.vaibhavjain.llmconnector.model.ModelDefinition;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.springframework.stereotype.Service;

/** Works out how many tokens each model has used and has left in its UTC day and month. */
@Service
public class BudgetService {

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
