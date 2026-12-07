package dev.vaibhavjain.llmconnector.provider;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** OpenAI Chat Completions protocol: OpenAI, Groq, OpenRouter, Ollama and other compatible APIs. */
@Component
public class OpenAiCompatibleAdapter implements ProviderAdapter {

    private static final String CHAT_PATH = "/chat/completions";
    private static final String STREAM_END = "[DONE]";

    private final RestClient restClient;
    private final ProviderStreams streams;

    public OpenAiCompatibleAdapter(RestClient providerRestClient, ProviderStreams streams) {
        this.restClient = providerRestClient;
        this.streams = streams;
    }

    @Override
    public ProviderType type() {
        return ProviderType.OPENAI_COMPATIBLE;
    }

    @Override
    public ChatResult chat(ChatCommand command) {
        ProviderSettings provider = command.provider();
        Response response = ProviderCalls.call(provider.name(), () -> restClient.post()
                .uri(ProviderCalls.url(provider.baseUrl(), CHAT_PATH))
                .headers(headers -> authorize(headers, provider))
                .contentType(MediaType.APPLICATION_JSON)
                .body(toRequest(command, false))
                .retrieve()
                .body(Response.class));
        return toResult(provider.name(), response);
    }

    @Override
    public void stream(ChatCommand command, StreamProgress progress) {
        ProviderSettings provider = command.provider();
        RestClient.RequestHeadersSpec<?> request = streams.client().post()
                .uri(ProviderCalls.url(provider.baseUrl(), CHAT_PATH))
                .headers(headers -> authorize(headers, provider))
                .contentType(MediaType.APPLICATION_JSON)
                .body(toRequest(command, true));
        streams.read(provider.name(), request, progress, data -> onChunk(provider.name(), data, progress));
    }

    private static void onChunk(String providerName, String data, StreamProgress progress) {
        if (STREAM_END.equals(data)) {
            return;
        }
        Chunk chunk = ProviderJson.read(providerName, data, Chunk.class);
        if (chunk.choices() != null && !chunk.choices().isEmpty()) {
            ChunkChoice choice = chunk.choices().getFirst();
            progress.text(choice.delta() == null ? null : choice.delta().content());
            progress.finishReason(choice.finishReason());
        }
        if (chunk.usage() != null) {
            progress.usage(new TokenCounts(ProviderCalls.orZero(chunk.usage().promptTokens()),
                    ProviderCalls.orZero(chunk.usage().completionTokens())));
        }
    }

    private static void authorize(HttpHeaders headers, ProviderSettings provider) {
        if (provider.hasApiKey()) {
            headers.setBearerAuth(provider.apiKey());
        }
    }

    private static Request toRequest(ChatCommand command, boolean stream) {
        boolean completionField = command.provider().maxTokensParam() == MaxTokensParam.MAX_COMPLETION_TOKENS;
        return new Request(command.providerModel(), command.messages(),
                completionField ? null : command.maxTokens(),
                completionField ? command.maxTokens() : null,
                command.temperature(),
                stream ? Boolean.TRUE : null,
                stream ? new StreamOptions(true) : null);
    }

    private static ChatResult toResult(String providerName, Response response) {
        if (response.choices() == null || response.choices().isEmpty()) {
            throw new ProviderException("Provider '" + providerName + "' sent a reply with no choices");
        }
        Choice choice = response.choices().getFirst();
        String content = choice.message() == null || choice.message().content() == null
                ? "" : choice.message().content();
        TokenCounts usage = response.usage() == null ? null : new TokenCounts(
                ProviderCalls.orZero(response.usage().promptTokens()),
                ProviderCalls.orZero(response.usage().completionTokens()));
        return new ChatResult(content, FinishReasons.normalize(choice.finishReason()), usage);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Request(
            String model,
            List<ChatMessage> messages,
            @JsonProperty("max_tokens") Integer maxTokens,
            @JsonProperty("max_completion_tokens") Integer maxCompletionTokens,
            Double temperature,
            Boolean stream,
            @JsonProperty("stream_options") StreamOptions streamOptions) {}

    /** Without {@code include_usage}, OpenAI-compatible streams report no usage at all. */
    record StreamOptions(@JsonProperty("include_usage") boolean includeUsage) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Response(List<Choice> choices, Usage usage) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Choice(ReplyMessage message, @JsonProperty("finish_reason") String finishReason) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ReplyMessage(String content) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Chunk(List<ChunkChoice> choices, Usage usage) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ChunkChoice(ReplyMessage delta, @JsonProperty("finish_reason") String finishReason) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Usage(
            @JsonProperty("prompt_tokens") Integer promptTokens,
            @JsonProperty("completion_tokens") Integer completionTokens) {}
}
