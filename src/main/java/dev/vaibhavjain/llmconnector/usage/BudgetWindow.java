package dev.vaibhavjain.llmconnector.usage;

import java.time.Instant;

/** One budget window (a UTC day or month) of one model. {@code remaining} never goes below zero. */
public record BudgetWindow(long limit, long used, long remaining, Instant resetsAt) {
}
