package dev.vaibhavjain.llmconnector.provider;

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
import java.util.List;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

class AnthropicAdapterTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    /** Shape from the Anthropic Messages API reference. */
    private static final String MESSAGE = """
            {
              "id": "msg_013Zva2CMHLNnXjNJJKqJ2EF",
              "type": "message",
              "role": "assistant",
              "model": "claude-opus-5-5",
              "content": [
                { "type": "text", "text": "Hello" },
                { "type": "text", "text": " there!" }
              ],
              "stop_reason": "end_turn",
              "stop_sequence": null,
              "usage": { "input_tokens": 12, "output_tokens": 6 }
            }
            """;

    private final AnthropicAdapter adapter = new AnthropicAdapter(TestRestClients.standard(), TestRestClients.streams());

    private ChatCommand command(List<ChatMessage> messages, Double temperature) {
        ProviderSettings provider = new ProviderSettings(
                "anthropic", ProviderType.ANTHROPIC, wm.baseUrl(), "sk-ant-test", true, MaxTokensParam.MAX_TOKENS);
        return new ChatCommand(provider, "claude-opus-5-5", messages, 300, temperature);
    }

    @Test
    void joinsTextBlocksAndNormalisesStopReason() {
        wm.stubFor(post("/v1/messages").willReturn(okJson(MESSAGE)));

        ChatResult result = adapter.chat(command(List.of(new ChatMessage(ChatRole.USER, "Hi")), null));

        assertThat(result.content()).isEqualTo("Hello there!");
        assertThat(result.finishReason()).isEqualTo("stop");
        assertThat(result.usage()).isEqualTo(new TokenCounts(12, 6));
    }

    @Test
    void sendsKeyVersionTopLevelSystemAndNeverTemperature() {
        wm.stubFor(post("/v1/messages").willReturn(okJson(MESSAGE)));

        adapter.chat(command(List.of(
                new ChatMessage(ChatRole.SYSTEM, "Be brief."),
                new ChatMessage(ChatRole.SYSTEM, "Answer in English."),
                new ChatMessage(ChatRole.USER, "Hi"),
                new ChatMessage(ChatRole.ASSISTANT, "Hello"),
                new ChatMessage(ChatRole.USER, "How are you?")), 0.7));

        wm.verify(postRequestedFor(urlEqualTo("/v1/messages"))
                .withHeader("x-api-key", equalTo("sk-ant-test"))
                .withHeader("anthropic-version", equalTo("2026-10-21"))
                .withRequestBody(equalToJson("""
                        {
                          "model": "claude-opus-5-5",
                          "max_tokens": 300,
                          "system": "Be brief.\\n\\nAnswer in English.",
                          "messages": [
                            { "role": "user", "content": "Hi" },
                            { "role": "assistant", "content": "Hello" },
                            { "role": "user", "content": "How are you?" }
                          ]
                        }
                        """)));
    }

    @Test
    void omitsSystemWhenThereIsNone() {
        wm.stubFor(post("/v1/messages").willReturn(okJson(MESSAGE)));

        adapter.chat(command(List.of(new ChatMessage(ChatRole.USER, "Hi")), null));

        wm.verify(postRequestedFor(urlEqualTo("/v1/messages")).withRequestBody(equalToJson("""
                { "model": "claude-opus-5-5", "max_tokens": 300, "messages": [{ "role": "user", "content": "Hi" }] }
                """)));
    }

    @Test
    void maxTokensStopReasonBecomesLength() {
        wm.stubFor(post("/v1/messages").willReturn(okJson(MESSAGE.replace("end_turn", "max_tokens"))));

        ChatResult result = adapter.chat(command(List.of(new ChatMessage(ChatRole.USER, "Hi")), null));

        assertThat(result.finishReason()).isEqualTo("length");
    }

    @Test
    void errorReplyBecomesProviderException() {
        wm.stubFor(post("/v1/messages").willReturn(aResponse().withStatus(400)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                        {"type":"error","error":{"type":"invalid_request_error","message":"temperature is not supported"}}
                        """)));

        assertThatThrownBy(() -> adapter.chat(command(List.of(new ChatMessage(ChatRole.USER, "Hi")), null)))
                .isInstanceOf(ProviderException.class)
                .hasMessageContaining("400")
                .hasMessageNotContaining("temperature");
    }

    /** Event sequence from the Anthropic streaming reference. */
    private static final String STREAM = """
            event: message_start
            data: {"type":"message_start","message":{"id":"msg_1","type":"message","role":"assistant","content":[],"model":"claude-opus-5-5","stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":25,"output_tokens":1}}}

            event: content_block_start
            data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}

            event: ping
            data: {"type": "ping"}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Hello"}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"!"}}

            event: content_block_stop
            data: {"type":"content_block_stop","index":0}

            event: message_delta
            data: {"type":"message_delta","delta":{"stop_reason":"end_turn","stop_sequence":null},"usage":{"output_tokens":15}}

            event: message_stop
            data: {"type":"message_stop"}

            """;

    @Test
    void streamsTextDeltasWithInputTokensFromTheStartAndOutputTokensFromTheEnd() {
        wm.stubFor(post("/v1/messages").willReturn(aResponse()
                .withHeader("Content-Type", "text/event-stream").withBody(STREAM)));
        List<String> pieces = new ArrayList<>();
        StreamProgress progress = new StreamProgress(pieces::add);

        adapter.stream(command(List.of(new ChatMessage(ChatRole.USER, "Hi")), 0.5), progress);

        assertThat(pieces).containsExactly("Hello", "!");
        assertThat(progress.toResult()).isEqualTo(new ChatResult("Hello!", "stop", new TokenCounts(25, 15)));
        wm.verify(postRequestedFor(urlEqualTo("/v1/messages"))
                .withHeader("x-api-key", equalTo("sk-ant-test"))
                .withRequestBody(equalToJson("""
                        { "model": "claude-opus-5-5", "max_tokens": 300,
                          "messages": [{ "role": "user", "content": "Hi" }], "stream": true }
                        """)));
    }

    @Test
    void errorEventMidStreamBecomesProviderExceptionAfterKeepingTheUsageSoFar() {
        String broken = STREAM.substring(0, STREAM.indexOf("event: content_block_stop"))
                + "event: error\ndata: {\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"Overloaded\"}}\n\n";
        wm.stubFor(post("/v1/messages").willReturn(aResponse()
                .withHeader("Content-Type", "text/event-stream").withBody(broken)));
        StreamProgress progress = new StreamProgress(text -> { });

        assertThatThrownBy(() -> adapter.stream(command(List.of(new ChatMessage(ChatRole.USER, "Hi")), null), progress))
                .isInstanceOf(ProviderException.class)
                .hasMessageContaining("overloaded_error");
        assertThat(progress.started()).isTrue();
        assertThat(progress.usage()).isEqualTo(new TokenCounts(25, 1));
    }
}
