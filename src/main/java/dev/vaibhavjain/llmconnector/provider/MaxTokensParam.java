package dev.vaibhavjain.llmconnector.provider;

/**
 * Which JSON field an OpenAI-compatible provider reads the reply-length cap from. Most (Ollama, Groq, OpenRouter)
 * read {@code max_tokens}; OpenAI's reasoning models reject it and need {@code max_completion_tokens}, which Ollama
 * ignores (checked 2026-12-08).
 */
public enum MaxTokensParam {
    MAX_TOKENS,
    MAX_COMPLETION_TOKENS
}
