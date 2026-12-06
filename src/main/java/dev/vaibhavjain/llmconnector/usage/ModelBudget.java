package dev.vaibhavjain.llmconnector.usage;

/** A model's daily and monthly budget; a window is {@code null} when the model has no cap for it. */
public record ModelBudget(BudgetWindow daily, BudgetWindow monthly) {
}
