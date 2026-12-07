package dev.vaibhavjain.llmconnector.provider;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.http.HttpHeaders;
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
    private static final String STREAM_PATH = "/v1beta/models/{model}:streamGenerateContent?alt=sse";
    private static final String USER_ROLE = "user";
    private static final String MODEL_ROLE = "model";

    private final RestClient restClient;
    private final ProviderStreams streams;

    public GeminiAdapter(RestClient providerRestClient, ProviderStreams streams) {
        this.restClient = providerRestClient;
        this.streams = streams;
    }

    @Override
    public ProviderType type() {
        return ProviderType.GEMINI;
    }

    @Override
    public ChatResult chat(ChatCommand command) {
        ProviderSettings provider = command.provider();
        Response response = ProviderCalls.call(provider.name(), () -> restClient.post()
                .uri(ProviderCalls.url(provider.baseUrl(), GENERATE_PATH), command.providerModel())
                .headers(headers -> authorize(headers, provider))
                .contentType(MediaType.APPLICATION_JSON)
                .body(toRequest(command))
                .retrieve()
                .body(Response.class));
        return toResult(provider.name(), response);
    }

    @Override
    public void stream(ChatCommand command, StreamProgress progress) {
        ProviderSettings provider = command.provider();
        RestClient.RequestHeadersSpec<?> request = streams.client().post()
                .uri(ProviderCalls.url(provider.baseUrl(), STREAM_PATH), command.providerModel())
                .headers(headers -> authorize(headers, provider))
                .contentType(MediaType.APPLICATION_JSON)
                .body(toRequest(command));
        streams.read(provider.name(), request, progress, data -> onEvent(provider.name(), data, progress));
    }

    /** Each event is a full response for the new text; usage counts are running totals, so the last one wins. */
    private static void onEvent(String providerName, String data, StreamProgress progress) {
        Response response = ProviderJson.read(providerName, data, Response.class);
        if (response.candidates() != null && !response.candidates().isEmpty()) {
            Candidate candidate = response.candidates().getFirst();
            progress.text(textOf(candidate));
            progress.finishReason(candidate.finishReason());
        } else if (response.promptFeedback() != null && response.promptFeedback().blockReason() != null) {
            progress.blocked();
        }
        progress.usage(usage(response));
    }

    private static void authorize(HttpHeaders headers, ProviderSettings provider) {
        if (provider.hasApiKey()) {
            headers.set("x-goog-api-key", provider.apiKey());
        }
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
                return new ChatResult("", FinishReasons.BLOCKED, usage(response));
            }
            throw new ProviderException("Provider '" + providerName + "' returned no answer");
        }
        Candidate candidate = response.candidates().getFirst();
        return new ChatResult(textOf(candidate), FinishReasons.normalize(candidate.finishReason()), usage(response));
    }

    /** The answer text of a candidate; thought parts are left out. */
    private static String textOf(Candidate candidate) {
        if (candidate.content() == null || candidate.content().parts() == null) {
            return "";
        }
        return candidate.content().parts().stream()
                .filter(part -> part.text() != null && !Boolean.TRUE.equals(part.thought()))
                .map(ReplyPart::text)
                .collect(Collectors.joining());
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
