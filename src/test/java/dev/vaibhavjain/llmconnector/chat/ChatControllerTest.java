package dev.vaibhavjain.llmconnector.chat;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import dev.vaibhavjain.llmconnector.usage.TokenUsage;
import dev.vaibhavjain.llmconnector.usage.UsageRepository;
import dev.vaibhavjain.llmconnector.usage.UsageStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;

/** Full app on the test database, with WireMock in place of the providers. Each test is rolled back. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ChatControllerTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    /** 90 minutes before the next UTC midnight. */
    private static final Instant NOW = Instant.parse("2026-12-31T22:30:00Z");

    private static final String COMPLETION = """
            {
              "id": "chatcmpl-1", "object": "chat.completion", "created": 1, "model": "qwen3.5:4b",
              "choices": [{ "index": 0, "message": { "role": "assistant", "content": "Hello!" },
                            "finish_reason": "stop" }],
              "usage": { "prompt_tokens": 9, "completion_tokens": 12, "total_tokens": 21 }
            }
            """;

    private static final String HELLO = """
            { "messages": [{ "role": "user", "content": "Hi" }] }
            """;

    @DynamicPropertySource
    static void providersOnWireMock(DynamicPropertyRegistry registry) {
        registry.add("llm.providers.ollama.base-url", () -> wm.baseUrl() + "/v1");
        registry.add("llm.providers.groq.base-url", () -> wm.baseUrl() + "/openai/v1");
        registry.add("llm.providers.groq.api-key", () -> "gsk_test");
        registry.add("llm.providers.gemini.api-key", () -> "");
        registry.add("llm.providers.anthropic.api-key", () -> "");
        registry.add("llm.http.read-timeout", () -> "1s");
    }

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private UsageRepository usageRepository;

    @Autowired
    private JdbcClient jdbcClient;

    /** Start from an empty ledger; the delete is rolled back with the rest of the test. */
    @BeforeEach
    void emptyLedger() {
        jdbcClient.sql("delete from token_usage").update();
    }

    private MockMvcTester.MockMvcRequestBuilder chat(String uri, String body) {
        return mvc.post().uri(uri).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private long usedToday(String modelId) {
        return usageRepository.sumTotalTokensSince(modelId, Instant.parse("2026-12-31T00:00:00Z"));
    }

    @Test
    void sendsToTheDefaultModelAndRecordsItsUsage() {
        wm.stubFor(post("/v1/chat/completions").willReturn(okJson(COMPLETION)));

        var json = assertThat(chat("/api/v1/chat", HELLO)).hasStatusOk().bodyJson();

        json.extractingPath("$.model").isEqualTo("local-qwen");
        json.extractingPath("$.content").isEqualTo("Hello!");
        json.extractingPath("$.finishReason").isEqualTo("stop");
        json.extractingPath("$.usage.totalTokens").isEqualTo(21);
        json.extractingPath("$.requestId").isNotNull();
        assertThat(usedToday("local-qwen")).isEqualTo(21);
    }

    @Test
    void picksTheModelFromTheQueryParameter() {
        wm.stubFor(post("/openai/v1/chat/completions").willReturn(okJson(COMPLETION)));

        assertThat(chat("/api/v1/chat?model=groq-gpt-oss-20b", HELLO)).hasStatusOk()
                .bodyJson().extractingPath("$.model").isEqualTo("groq-gpt-oss-20b");
        wm.verify(postRequestedFor(urlEqualTo("/openai/v1/chat/completions"))
                .withHeader("Authorization", equalTo("Bearer gsk_test")));
    }

    @Test
    void rejectsAnEmptyConversationWithProblemDetails() {
        assertThat(chat("/api/v1/chat", "{\"messages\": []}"))
                .hasStatus(400)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson().extractingPath("$.errors[0]").asString().contains("messages");
    }

    @Test
    void rejectsSystemTextWithoutAConversation() {
        assertThat(chat("/api/v1/chat", "{\"messages\": [{\"role\": \"system\", \"content\": \"Be brief\"}]}"))
                .hasStatus(400);
    }

    @Test
    void rejectsAnUnknownRole() {
        assertThat(chat("/api/v1/chat", "{\"messages\": [{\"role\": \"robot\", \"content\": \"Hi\"}]}"))
                .hasStatus(400)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
    }

    @Test
    void unknownModelIsNotFound() {
        assertThat(chat("/api/v1/chat?model=no-such-model", HELLO))
                .hasStatus(404)
                .bodyJson().extractingPath("$.detail").asString().contains("no-such-model");
    }

    @Test
    void modelWithoutProviderKeyIsAConflict() {
        assertThat(chat("/api/v1/chat?model=claude-opus", HELLO))
                .hasStatus(409)
                .bodyJson().extractingPath("$.detail").asString().contains("anthropic");
    }

    @Test
    void spentBudgetIsTooManyRequestsWithRetryAfterAndNoProviderCall() {
        usageRepository.save(new TokenUsage(UUID.randomUUID(), "groq-gpt-oss-20b", 60_000, 40_000,
                UsageStatus.COMPLETED, NOW.minusSeconds(60)));

        assertThat(chat("/api/v1/chat?model=groq-gpt-oss-20b", HELLO))
                .hasStatus(429)
                .hasHeader("Retry-After", "5400")
                .bodyJson().extractingPath("$.resetsAt").isEqualTo("2027-01-01T00:00:00Z");
        wm.verify(0, postRequestedFor(anyUrl()));
    }

    @Test
    void providerErrorIsBadGatewayWithoutTheProviderBody() {
        wm.stubFor(post("/v1/chat/completions").willReturn(aResponse().withStatus(500)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"error\": \"secret internal detail\"}")));

        assertThat(chat("/api/v1/chat", HELLO))
                .hasStatus(502)
                .bodyText().doesNotContain("secret internal detail");
        assertThat(usedToday("local-qwen")).isZero();
    }

    @Test
    void slowProviderIsGatewayTimeout() {
        wm.stubFor(post("/v1/chat/completions").willReturn(okJson(COMPLETION).withFixedDelay(2_000)));

        assertThat(chat("/api/v1/chat", HELLO)).hasStatus(504);
    }
}
