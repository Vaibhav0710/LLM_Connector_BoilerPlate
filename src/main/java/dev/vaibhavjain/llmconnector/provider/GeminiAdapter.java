package dev.vaibhavjain.llmconnector.provider;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Google Gemini generateContent API. The key goes in the {@code x-goog-api-key} header, never in the URL. Completion
 * tokens are {@code totalTokenCount - promptTokenCount}, so thinking tokens count against budgets. A blocked prompt
 * is an empty reply with finish reason {@code blocked}, so its billed tokens are still recorded.
 */
@Component
public class GeminiAdapter implements ProviderAdapter {

    private static final String GENERATE_PATH = "/v1beta/models/{model}:generateContent";
    private static final String USER_ROLE = "user";
    private static final String MODEL_ROLE = "model";
    private static final String BLOCKED = "blocked";

    private final RestClient restClient;

    public GeminiAdapter(RestClient providerRestClient) {
        this.restClient = providerRestClient;
    }

    @Override
    public ProviderType type() {
        return ProviderType.GEMINI;
    }

    @Override
    public ChatResult chat(ChatCommand command) {
        ProviderSettings provider = command.provider();
        Request request = toRequest(command);
        Response response = ProviderCalls.call(provider.name(), () -> restClient.post()
                .uri(ProviderCalls.url(provider.baseUrl(), GENERATE_PATH), command.providerModel())
                .headers(headers -> {
                    if (provider.hasApiKey()) {
                        headers.set("x-goog-api-key", provider.apiKey());
                    }
                })
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(Response.class));
        return toResult(provider.name(), response);
    }

    private static Request toRequest(ChatCommand command) {
        List<Content> contents = Conversations.withoutSystem(command.messages()).stream()
                .map(message -> new Content(
                        message.role() == ChatRole.ASSISTANT ? MODEL_ROLE : USER_ROLE,
                        List.of(new Part(message.content()))))
                .toList();
        String systemText = Conversations.systemText(command.messages());
        Instruction systemInstruction = systemText == null ? null : new Instruction(List.of(new Part(systemText)));
        return new Request(contents, systemInstruction,
                new GenerationConfig(command.maxTokens(), command.temperature()));
    }

    private static ChatResult toResult(String providerName, Response response) {
        if (response.candidates() == null || response.candidates().isEmpty()) {
            if (response.promptFeedback() != null && response.promptFeedback().blockReason() != null) {
                return new ChatResult("", BLOCKED, usage(response));
            }
            throw new ProviderException("Provider '" + providerName + "' returned no answer");
        }
        Candidate candidate = response.candidates().getFirst();
        String content = candidate.content() == null || candidate.content().parts() == null ? ""
                : candidate.content().parts().stream()
                        .filter(part -> part.text() != null && !Boolean.TRUE.equals(part.thought()))
                        .map(ReplyPart::text)
                        .collect(Collectors.joining());
        return new ChatResult(content, FinishReasons.normalize(candidate.finishReason()), usage(response));
    }

    private static TokenCounts usage(Response response) {
        UsageMetadata metadata = response.usageMetadata();
        if (metadata == null) {
            return null;
        }
        int prompt = ProviderCalls.orZero(metadata.promptTokenCount());
        int completion = metadata.totalTokenCount() != null
                ? Math.max(0, metadata.totalTokenCount() - prompt)
                : ProviderCalls.orZero(metadata.candidatesTokenCount()) + ProviderCalls.orZero(metadata.thoughtsTokenCount());
        return new TokenCounts(prompt, completion);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Request(List<Content> contents, Instruction systemInstruction, GenerationConfig generationConfig) {}

    record Content(String role, List<Part> parts) {}

    record Part(String text) {}

    record Instruction(List<Part> parts) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record GenerationConfig(int maxOutputTokens, Double temperature) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Response(List<Candidate> candidates, PromptFeedback promptFeedback, UsageMetadata usageMetadata) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PromptFeedback(String blockReason) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Candidate(ReplyContent content, String finishReason) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ReplyContent(List<ReplyPart> parts) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ReplyPart(String text, Boolean thought) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record UsageMetadata(
            Integer promptTokenCount,
            Integer candidatesTokenCount,
            Integer thoughtsTokenCount,
            Integer totalTokenCount) {}
}
