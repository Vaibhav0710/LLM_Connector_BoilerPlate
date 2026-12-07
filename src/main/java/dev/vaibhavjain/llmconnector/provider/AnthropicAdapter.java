package dev.vaibhavjain.llmconnector.provider;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.stream.Collectors;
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

    private final RestClient restClient;

    public AnthropicAdapter(RestClient providerRestClient) {
        this.restClient = providerRestClient;
    }

    @Override
    public ProviderType type() {
        return ProviderType.ANTHROPIC;
    }

    @Override
    public ChatResult chat(ChatCommand command) {
        ProviderSettings provider = command.provider();
        Request request = new Request(command.providerModel(), command.maxTokens(),
                Conversations.systemText(command.messages()), Conversations.withoutSystem(command.messages()));
        Response response = ProviderCalls.call(provider.name(), () -> restClient.post()
                .uri(ProviderCalls.url(provider.baseUrl(), MESSAGES_PATH))
                .headers(headers -> {
                    if (provider.hasApiKey()) {
                        headers.set("x-api-key", provider.apiKey());
                    }
                    headers.set("anthropic-version", API_VERSION);
                })
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(Response.class));
        return toResult(response);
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
            List<ChatMessage> messages) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Response(List<ContentBlock> content, @JsonProperty("stop_reason") String stopReason, Usage usage) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ContentBlock(String type, String text) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Usage(
            @JsonProperty("input_tokens") Integer inputTokens,
            @JsonProperty("output_tokens") Integer outputTokens) {}
}
