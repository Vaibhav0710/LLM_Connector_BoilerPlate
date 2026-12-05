package dev.vaibhavjain.llmconnector.provider;

/** The wire protocols this service speaks. Each has exactly one {@link ProviderAdapter}. */
public enum ProviderType {
    /** OpenAI Chat Completions shape: OpenAI, Groq, OpenRouter, Ollama, Together and others. */
    OPENAI_COMPATIBLE,
    ANTHROPIC,
    GEMINI
}
