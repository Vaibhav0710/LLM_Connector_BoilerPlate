package dev.vaibhavjain.llmconnector.provider;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.util.List;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

class GeminiAdapterTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private static final String PATH = "/v1beta/models/gemini-3.5-flash:generateContent";

    /** Shape from the Gemini API generateContent reference; thinking tokens are counted separately. */
    private static final String RESPONSE = """
            {
              "candidates": [{
                "content": { "parts": [{ "text": "Hello" }, { "text": " there!" }], "role": "model" },
                "finishReason": "STOP",
                "index": 0
              }],
              "usageMetadata": {
                "promptTokenCount": 8,
                "candidatesTokenCount": 5,
                "thoughtsTokenCount": 27,
                "totalTokenCount": 40
              },
              "modelVersion": "gemini-3.5-flash",
              "responseId": "abc123"
            }
            """;

    private final GeminiAdapter adapter = new GeminiAdapter(TestRestClients.standard(), TestRestClients.streams());

    private ChatCommand command(List<ChatMessage> messages, Double temperature) {
        ProviderSettings provider = new ProviderSettings(
                "gemini", ProviderType.GEMINI, wm.baseUrl(), "AIza-test", true, MaxTokensParam.MAX_TOKENS);
        return new ChatCommand(provider, "gemini-3.5-flash", messages, 500, temperature);
    }

    @Test
    void joinsPartsAndCountsThinkingTokensAsCompletion() {
        wm.stubFor(post(PATH).willReturn(okJson(RESPONSE)));

        ChatResult result = adapter.chat(command(List.of(new ChatMessage(ChatRole.USER, "Hi")), null));

        assertThat(result.content()).isEqualTo("Hello there!");
        assertThat(result.finishReason()).isEqualTo("stop");
        assertThat(result.usage()).isEqualTo(new TokenCounts(8, 32));
    }

    @Test
    void sendsKeyInHeaderNotUrlAndMapsRolesAndSystemInstruction() {
        wm.stubFor(post(PATH).willReturn(okJson(RESPONSE)));

        adapter.chat(command(List.of(
                new ChatMessage(ChatRole.SYSTEM, "Be brief."),
                new ChatMessage(ChatRole.USER, "Hi"),
                new ChatMessage(ChatRole.ASSISTANT, "Hello"),
                new ChatMessage(ChatRole.USER, "How are you?")), 0.3));

        wm.verify(postRequestedFor(urlEqualTo(PATH))
                .withHeader("x-goog-api-key", equalTo("AIza-test"))
                .withQueryParam("key", absent())
                .withRequestBody(equalToJson("""
                        {
                          "contents": [
                            { "role": "user", "parts": [{ "text": "Hi" }] },
                            { "role": "model", "parts": [{ "text": "Hello" }] },
                            { "role": "user", "parts": [{ "text": "How are you?" }] }
                          ],
                          "systemInstruction": { "parts": [{ "text": "Be brief." }] },
                          "generationConfig": { "maxOutputTokens": 500, "temperature": 0.3 }
                        }
                        """)));
    }

    @Test
    void omitsSystemInstructionAndTemperatureWhenNotGiven() {
        wm.stubFor(post(PATH).willReturn(okJson(RESPONSE)));

        adapter.chat(command(List.of(new ChatMessage(ChatRole.USER, "Hi")), null));

        wm.verify(postRequestedFor(urlPathEqualTo(PATH)).withRequestBody(equalToJson("""
                {
                  "contents": [{ "role": "user", "parts": [{ "text": "Hi" }] }],
                  "generationConfig": { "maxOutputTokens": 500 }
                }
                """)));
    }

    @Test
    void maxTokensFinishReasonBecomesLength() {
        wm.stubFor(post(PATH).willReturn(okJson(RESPONSE.replace("\"STOP\"", "\"MAX_TOKENS\""))));

        ChatResult result = adapter.chat(command(List.of(new ChatMessage(ChatRole.USER, "Hi")), null));

        assertThat(result.finishReason()).isEqualTo("length");
    }

    @Test
    void blockedPromptIsAnEmptyBlockedReplyWhoseTokensStillCount() {
        wm.stubFor(post(PATH).willReturn(okJson("""
                { "promptFeedback": { "blockReason": "SAFETY" },
                  "usageMetadata": { "promptTokenCount": 8, "totalTokenCount": 8 } }
                """)));

        ChatResult result = adapter.chat(command(List.of(new ChatMessage(ChatRole.USER, "Hi")), null));

        assertThat(result.content()).isEmpty();
        assertThat(result.finishReason()).isEqualTo("blocked");
        assertThat(result.usage()).isEqualTo(new TokenCounts(8, 0));
    }

    @Test
    void replyWithNeitherCandidatesNorBlockReasonBecomesProviderException() {
        wm.stubFor(post(PATH).willReturn(okJson("{ \"modelVersion\": \"gemini-3.5-flash\" }")));

        assertThatThrownBy(() -> adapter.chat(command(List.of(new ChatMessage(ChatRole.USER, "Hi")), null)))
                .isInstanceOf(ProviderException.class)
                .hasMessageContaining("gemini");
    }

    @Test
    void errorReplyBecomesProviderException() {
        wm.stubFor(post(PATH).willReturn(aResponse().withStatus(403)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"error\":{\"code\":403,\"message\":\"API key not valid\",\"status\":\"PERMISSION_DENIED\"}}")));

        assertThatThrownBy(() -> adapter.chat(command(List.of(new ChatMessage(ChatRole.USER, "Hi")), null)))
                .isInstanceOf(ProviderException.class)
                .hasMessageContaining("403");
    }

    private static final String STREAM_PATH = "/v1beta/models/gemini-3.5-flash:streamGenerateContent";

    /** With alt=sse each event is a GenerateContentResponse; usage counts grow and the last one is final. */
    private static final String STREAM = """
            data: {"candidates":[{"content":{"parts":[{"text":"Hello"}],"role":"model"},"index":0}],"usageMetadata":{"promptTokenCount":8,"totalTokenCount":8},"modelVersion":"gemini-3.5-flash"}

            data: {"candidates":[{"content":{"parts":[{"text":" there!"}],"role":"model"},"finishReason":"STOP","index":0}],"usageMetadata":{"promptTokenCount":8,"candidatesTokenCount":5,"thoughtsTokenCount":27,"totalTokenCount":40},"modelVersion":"gemini-3.5-flash"}

            """;

    @Test
    void streamsPartsFromTheSseEndpointWithTheKeyInAHeader() {
        wm.stubFor(post(urlPathEqualTo(STREAM_PATH)).willReturn(aResponse()
                .withHeader("Content-Type", "text/event-stream").withBody(STREAM)));
        List<String> pieces = new ArrayList<>();
        StreamProgress progress = new StreamProgress(pieces::add);

        adapter.stream(command(List.of(new ChatMessage(ChatRole.USER, "Hi")), null), progress);

        assertThat(pieces).containsExactly("Hello", " there!");
        assertThat(progress.toResult()).isEqualTo(new ChatResult("Hello there!", "stop", new TokenCounts(8, 32)));
        wm.verify(postRequestedFor(urlPathEqualTo(STREAM_PATH))
                .withQueryParam("alt", equalTo("sse"))
                .withQueryParam("key", absent())
                .withHeader("x-goog-api-key", equalTo("AIza-test")));
    }

    @Test
    void streamedBlockedPromptEndsAsBlocked() {
        wm.stubFor(post(urlPathEqualTo(STREAM_PATH)).willReturn(aResponse()
                .withHeader("Content-Type", "text/event-stream")
                .withBody("data: {\"promptFeedback\":{\"blockReason\":\"SAFETY\"},\"usageMetadata\":{\"promptTokenCount\":8,\"totalTokenCount\":8}}\n\n")));
        StreamProgress progress = new StreamProgress(text -> { });

        adapter.stream(command(List.of(new ChatMessage(ChatRole.USER, "Hi")), null), progress);

        assertThat(progress.toResult()).isEqualTo(new ChatResult("", "blocked", new TokenCounts(8, 0)));
    }
}
