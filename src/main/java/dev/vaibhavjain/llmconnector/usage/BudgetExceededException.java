package dev.vaibhavjain.llmconnector.usage;

import java.time.Instant;

/** A model's daily or monthly token budget is used up. Maps to 429 with {@code Retry-After}. */
public class BudgetExceededException extends RuntimeException {

    private final String window;
    private final Instant resetsAt;
    private final long retryAfterSeconds;

    public BudgetExceededException(String modelId, String window, Instant resetsAt, long retryAfterSeconds) {
        super("The " + window + " token budget for model '" + modelId + "' is used up; it resets at " + resetsAt);
        this.window = window;
        this.resetsAt = resetsAt;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public String window() {
        return window;
    }

    public Instant resetsAt() {
        return resetsAt;
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
