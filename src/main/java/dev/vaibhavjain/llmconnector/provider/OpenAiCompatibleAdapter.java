package dev.vaibhavjain.llmconnector.provider;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** OpenAI Chat Completions protocol: OpenAI, Groq, OpenRouter, Ollama and other compatible APIs. */
@Component
public class OpenAiCompatibleAdapter implements ProviderAdapter {

    private static final String CHAT_PATH = "/chat/completions";

    private final RestClient restClient;

    public OpenAiCompatibleAdapter(RestClient providerRestClient) {
        this.restClient = providerRestClient;
    }

    @Override
    public ProviderType type() {
        return ProviderType.OPENAI_COMPATIBLE;
    }

    @Override
    public ChatResult chat(ChatCommand command) {
        ProviderSettings provider = command.provider();
        Request request = toRequest(command);
        Response response = ProviderCalls.call(provider.name(), () -> restClient.post()
                .uri(ProviderCalls.url(provider.baseUrl(), CHAT_PATH))
                .headers(headers -> {
                    if (provider.hasApiKey()) {
                        headers.setBearerAuth(provider.apiKey());
                    }
                })
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(Response.class));
        return toResult(provider.name(), response);
    }

    private static Request toRequest(ChatCommand command) {
        boolean completionField = command.provider().maxTokensParam() == MaxTokensParam.MAX_COMPLETION_TOKENS;
        return new Request(command.providerModel(), command.messages(),
                completionField ? null : command.maxTokens(),
                completionField ? command.maxTokens() : null,
                command.temperature());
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
            Double temperature) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Response(List<Choice> choices, Usage usage) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Choice(ReplyMessage message, @JsonProperty("finish_reason") String finishReason) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ReplyMessage(String content) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Usage(
            @JsonProperty("prompt_tokens") Integer promptTokens,
            @JsonProperty("completion_tokens") Integer completionTokens) {}
}
