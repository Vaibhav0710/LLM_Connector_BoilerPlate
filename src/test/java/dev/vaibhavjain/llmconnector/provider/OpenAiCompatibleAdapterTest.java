package dev.vaibhavjain.llmconnector.provider;

import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.time.Duration;
import java.util.List;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

class OpenAiCompatibleAdapterTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    /** Shape from the OpenAI Chat Completions API reference (Groq and Ollama return the same fields). */
    private static final String COMPLETION = """
            {
              "id": "chatcmpl-123",
              "object": "chat.completion",
              "created": 1677652288,
              "model": "openai/gpt-oss-20b",
              "choices": [{
                "index": 0,
                "message": { "role": "assistant", "content": "Hello there!" },
                "logprobs": null,
                "finish_reason": "stop"
              }],
              "usage": { "prompt_tokens": 9, "completion_tokens": 12, "total_tokens": 21 }
            }
            """;

    private final OpenAiCompatibleAdapter adapter = new OpenAiCompatibleAdapter(TestRestClients.standard(), TestRestClients.streams());

    private ChatCommand command(String apiKey, Double temperature) {
        ProviderSettings provider = new ProviderSettings(
                "groq", ProviderType.OPENAI_COMPATIBLE, wm.baseUrl() + "/openai/v1", apiKey, true, MaxTokensParam.MAX_TOKENS);
        return new ChatCommand(provider, "openai/gpt-oss-20b", List.of(
                new ChatMessage(ChatRole.SYSTEM, "Be brief."),
                new ChatMessage(ChatRole.USER, "Hi")), 256, temperature);
    }

    @Test
    void returnsContentFinishReasonAndUsage() {
        wm.stubFor(post("/openai/v1/chat/completions").willReturn(okJson(COMPLETION)));

        ChatResult result = adapter.chat(command("gsk_test", null));

        assertThat(result.content()).isEqualTo("Hello there!");
        assertThat(result.finishReason()).isEqualTo("stop");
        assertThat(result.usage()).isEqualTo(new TokenCounts(9, 12));
    }

    @Test
    void sendsModelMessagesMaxTokensAndTemperatureWithBearerKey() {
        wm.stubFor(post("/openai/v1/chat/completions").willReturn(okJson(COMPLETION)));

        adapter.chat(command("gsk_test", 0.2));

        wm.verify(postRequestedFor(urlEqualTo("/openai/v1/chat/completions"))
                .withHeader("Authorization", equalTo("Bearer gsk_test"))
                .withRequestBody(equalToJson("""
                        {
                          "model": "openai/gpt-oss-20b",
                          "messages": [
                            { "role": "system", "content": "Be brief." },
                            { "role": "user", "content": "Hi" }
                          ],
                          "max_tokens": 256,
                          "temperature": 0.2
                        }
                        """)));
    }

    @Test
    void omitsTemperatureAndAuthorizationWhenNotSet() {
        wm.stubFor(post("/openai/v1/chat/completions").willReturn(okJson(COMPLETION)));

        adapter.chat(command(null, null));

        wm.verify(postRequestedFor(urlEqualTo("/openai/v1/chat/completions"))
                .withHeader("Authorization", absent())
                .withRequestBody(equalToJson("""
                        { "model": "openai/gpt-oss-20b", "messages": "${json-unit.ignore}", "max_tokens": 256 }
                        """)));
    }

    @Test
    void sendsMaxCompletionTokensInsteadWhenTheProviderAsksForIt() {
        wm.stubFor(post("/openai/v1/chat/completions").willReturn(okJson(COMPLETION)));
        ProviderSettings openAi = new ProviderSettings("openai", ProviderType.OPENAI_COMPATIBLE,
                wm.baseUrl() + "/openai/v1", "sk-test", true, MaxTokensParam.MAX_COMPLETION_TOKENS);

        adapter.chat(new ChatCommand(openAi, "gpt-5", List.of(new ChatMessage(ChatRole.USER, "Hi")), 256, null));

        wm.verify(postRequestedFor(urlEqualTo("/openai/v1/chat/completions")).withRequestBody(equalToJson("""
                { "model": "gpt-5", "messages": "${json-unit.ignore}", "max_completion_tokens": 256 }
                """)));
    }

    @Test
    void reportsNoUsageWhenTheProviderSendsNone() {
        wm.stubFor(post("/openai/v1/chat/completions").willReturn(okJson("""
                { "choices": [{ "index": 0, "message": { "role": "assistant", "content": "Hi" },
                                "finish_reason": "length" }] }
                """)));

        ChatResult result = adapter.chat(command(null, null));

        assertThat(result.usage()).isNull();
        assertThat(result.finishReason()).isEqualTo("length");
    }

    @Test
    void errorReplyBecomesProviderExceptionWithoutTheBody() {
        wm.stubFor(post("/openai/v1/chat/completions").willReturn(aResponse().withStatus(401)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"error\":{\"message\":\"Invalid API Key gsk_test\"}}")));

        assertThatThrownBy(() -> adapter.chat(command("gsk_test", null)))
                .isInstanceOf(ProviderException.class)
                .hasMessageContaining("groq")
                .hasMessageContaining("401")
                .hasMessageNotContaining("gsk_test");
    }

    @Test
    void replyWithoutChoicesBecomesProviderException() {
        wm.stubFor(post("/openai/v1/chat/completions").willReturn(okJson("{\"choices\": []}")));

        assertThatThrownBy(() -> adapter.chat(command(null, null))).isInstanceOf(ProviderException.class);
    }

    @Test
    void slowProviderBecomesProviderTimeoutException() {
        wm.stubFor(post("/openai/v1/chat/completions").willReturn(okJson(COMPLETION).withFixedDelay(2_000)));
        OpenAiCompatibleAdapter impatient = new OpenAiCompatibleAdapter(
                TestRestClients.withReadTimeout(Duration.ofMillis(300)), TestRestClients.streams());

        assertThatThrownBy(() -> impatient.chat(command(null, null))).isInstanceOf(ProviderTimeoutException.class);
    }

    @Test
    void providerThatStallsWhileSendingTheBodyBecomesProviderTimeoutException() {
        wm.stubFor(post("/openai/v1/chat/completions").willReturn(okJson(COMPLETION).withChunkedDribbleDelay(5, 3_000)));
        OpenAiCompatibleAdapter impatient = new OpenAiCompatibleAdapter(
                TestRestClients.withReadTimeout(Duration.ofMillis(300)), TestRestClients.streams());

        assertThatThrownBy(() -> impatient.chat(command(null, null))).isInstanceOf(ProviderTimeoutException.class);
    }

    @Test
    void unreachableProviderBecomesProviderException() {
        ProviderSettings closed = new ProviderSettings(
                "ollama", ProviderType.OPENAI_COMPATIBLE, "http://127.0.0.1:1/v1", null, false, MaxTokensParam.MAX_TOKENS);

        assertThatThrownBy(() -> adapter.chat(new ChatCommand(closed, "qwen3.5:4b",
                List.of(new ChatMessage(ChatRole.USER, "Hi")), 16, null)))
                .isInstanceOf(ProviderException.class)
                .hasMessageContaining("ollama");
    }

    /** Chunk shape from the OpenAI streaming reference: usage arrives in a last chunk with empty choices. */
    private static final String STREAM = """
            data: {"id":"chatcmpl-1","object":"chat.completion.chunk","created":1,"model":"openai/gpt-oss-20b","choices":[{"index":0,"delta":{"role":"assistant","content":""},"finish_reason":null}]}

            data: {"id":"chatcmpl-1","object":"chat.completion.chunk","created":1,"model":"openai/gpt-oss-20b","choices":[{"index":0,"delta":{"content":"Hello"},"finish_reason":null}]}

            data: {"id":"chatcmpl-1","object":"chat.completion.chunk","created":1,"model":"openai/gpt-oss-20b","choices":[{"index":0,"delta":{"content":" there!"},"finish_reason":null}]}

            data: {"id":"chatcmpl-1","object":"chat.completion.chunk","created":1,"model":"openai/gpt-oss-20b","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

            data: {"id":"chatcmpl-1","object":"chat.completion.chunk","created":1,"model":"openai/gpt-oss-20b","choices":[],"usage":{"prompt_tokens":9,"completion_tokens":12,"total_tokens":21}}

            data: [DONE]

            """;

    @Test
    void streamsTextPiecesAndCollectsFinishReasonAndUsage() {
        wm.stubFor(post("/openai/v1/chat/completions").willReturn(aResponse()
                .withHeader("Content-Type", "text/event-stream").withBody(STREAM)));
        List<String> pieces = new ArrayList<>();
        StreamProgress progress = new StreamProgress(pieces::add);

        adapter.stream(command("gsk_test", null), progress);

        assertThat(pieces).containsExactly("Hello", " there!");
        assertThat(progress.toResult()).isEqualTo(new ChatResult("Hello there!", "stop", new TokenCounts(9, 12)));
    }

    @Test
    void streamRequestAsksForUsageInTheLastChunk() {
        wm.stubFor(post("/openai/v1/chat/completions").willReturn(aResponse()
                .withHeader("Content-Type", "text/event-stream").withBody(STREAM)));

        adapter.stream(command("gsk_test", null), new StreamProgress(text -> { }));

        wm.verify(postRequestedFor(urlEqualTo("/openai/v1/chat/completions"))
                .withHeader("Authorization", equalTo("Bearer gsk_test"))
                .withRequestBody(equalToJson("""
                        { "model": "openai/gpt-oss-20b", "messages": "${json-unit.ignore}", "max_tokens": 256,
                          "stream": true, "stream_options": { "include_usage": true } }
                        """)));
    }

    @Test
    void streamErrorStatusBecomesProviderException() {
        wm.stubFor(post("/openai/v1/chat/completions").willReturn(aResponse().withStatus(429)
                .withBody("{\"error\":{\"message\":\"rate limited\"}}")));

        assertThatThrownBy(() -> adapter.stream(command("gsk_test", null), new StreamProgress(text -> { })))
                .isInstanceOf(ProviderException.class)
                .hasMessageContaining("429");
    }
}
