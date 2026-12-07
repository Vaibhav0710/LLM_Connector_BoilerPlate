package dev.vaibhavjain.llmconnector.provider;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Anthropic Messages API. System text goes in the top-level {@code system} field. {@code temperature} is never sent:
 * on API version {@value #API_VERSION} it is rejected with a 400.
 */
@Component
public class AnthropicAdapter implements ProviderAdapter {

    static final String API_VERSION = "2026-10-21";
    private static final String MESSAGES_PATH = "/v1/messages";
    private static final String TEXT_BLOCK = "text";
    private static final String TEXT_DELTA = "text_delta";

    private final RestClient restClient;
    private final ProviderStreams streams;

    public AnthropicAdapter(RestClient providerRestClient, ProviderStreams streams) {
        this.restClient = providerRestClient;
        this.streams = streams;
    }

    @Override
    public ProviderType type() {
        return ProviderType.ANTHROPIC;
    }

    @Override
    public ChatResult chat(ChatCommand command) {
        ProviderSettings provider = command.provider();
        Response response = ProviderCalls.call(provider.name(), () -> restClient.post()
                .uri(ProviderCalls.url(provider.baseUrl(), MESSAGES_PATH))
                .headers(headers -> authorize(headers, provider))
                .contentType(MediaType.APPLICATION_JSON)
                .body(toRequest(command, false))
                .retrieve()
                .body(Response.class));
        return toResult(response);
    }

    @Override
    public void stream(ChatCommand command, StreamProgress progress) {
        ProviderSettings provider = command.provider();
        RestClient.RequestHeadersSpec<?> request = streams.client().post()
                .uri(ProviderCalls.url(provider.baseUrl(), MESSAGES_PATH))
                .headers(headers -> authorize(headers, provider))
                .contentType(MediaType.APPLICATION_JSON)
                .body(toRequest(command, true));
        streams.read(provider.name(), request, progress, data -> onEvent(provider.name(), data, progress));
    }

    /** Input tokens arrive in {@code message_start}; the final output count and stop reason in {@code message_delta}. */
    private static void onEvent(String providerName, String data, StreamProgress progress) {
        StreamEvent event = ProviderJson.read(providerName, data, StreamEvent.class);
        if (event.type() == null) {
            return;
        }
        switch (event.type()) {
            case "message_start" -> {
                if (event.message() != null && event.message().usage() != null) {
                    progress.promptTokens(event.message().usage().inputTokens());
                    progress.completionTokens(event.message().usage().outputTokens());
                }
            }
            case "content_block_delta" -> {
                if (event.delta() != null && TEXT_DELTA.equals(event.delta().type())) {
                    progress.text(event.delta().text());
                }
            }
            case "message_delta" -> {
                if (event.delta() != null) {
                    progress.finishReason(event.delta().stopReason());
                }
                if (event.usage() != null) {
                    progress.completionTokens(event.usage().outputTokens());
                }
            }
            case "error" -> throw new ProviderException("Provider '" + providerName
                    + "' reported an error during the stream: "
                    + (event.error() == null ? "unknown" : event.error().type()));
            default -> {
                // ping, content_block_start, content_block_stop, message_stop: nothing to collect
            }
        }
    }

    private static void authorize(HttpHeaders headers, ProviderSettings provider) {
        if (provider.hasApiKey()) {
            headers.set("x-api-key", provider.apiKey());
        }
        headers.set("anthropic-version", API_VERSION);
    }

    private static Request toRequest(ChatCommand command, boolean stream) {
        return new Request(command.providerModel(), command.maxTokens(),
                Conversations.systemText(command.messages()), Conversations.withoutSystem(command.messages()),
                stream ? Boolean.TRUE : null);
    }

    private static ChatResult toResult(Response response) {
        String content = response.content() == null ? "" : response.content().stream()
                .filter(block -> TEXT_BLOCK.equals(block.type()) && block.text() != null)
                .map(ContentBlock::text)
                .collect(Collectors.joining());
        TokenCounts usage = response.usage() == null ? null : new TokenCounts(
                ProviderCalls.orZero(response.usage().inputTokens()),
                ProviderCalls.orZero(response.usage().outputTokens()));
        return new ChatResult(content, FinishReasons.normalize(response.stopReason()), usage);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Request(
            String model,
            @JsonProperty("max_tokens") int maxTokens,
            String system,
            List<ChatMessage> messages,
            Boolean stream) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Response(List<ContentBlock> content, @JsonProperty("stop_reason") String stopReason, Usage usage) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ContentBlock(String type, String text) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record StreamEvent(String type, StartMessage message, EventDelta delta, Usage usage, EventError error) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record StartMessage(Usage usage) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record EventDelta(String type, String text, @JsonProperty("stop_reason") String stopReason) {}

    /** Only the error type is kept; the provider's message text is never passed on. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record EventError(String type) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Usage(
            @JsonProperty("input_tokens") Integer inputTokens,
            @JsonProperty("output_tokens") Integer outputTokens) {}
}
