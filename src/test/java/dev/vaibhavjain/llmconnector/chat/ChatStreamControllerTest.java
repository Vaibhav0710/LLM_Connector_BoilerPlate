package dev.vaibhavjain.llmconnector.chat;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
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
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Full app on the test database, with WireMock in place of the providers. Not transactional: the stream records its
 * usage on a worker thread, outside any test transaction, so the ledger is emptied before and after each test.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ChatStreamControllerTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private static final Instant NOW = Instant.parse("2026-12-31T22:30:00Z");

    private static final String HELLO = """
            { "messages": [{ "role": "user", "content": "Hi" }] }
            """;

    private static final String STREAM = """
            data: {"id":"c1","object":"chat.completion.chunk","created":1,"model":"qwen3.5:4b","choices":[{"index":0,"delta":{"role":"assistant","content":"Hello"},"finish_reason":null}]}

            data: {"id":"c1","object":"chat.completion.chunk","created":1,"model":"qwen3.5:4b","choices":[{"index":0,"delta":{"content":" there!"},"finish_reason":"stop"}]}

            data: {"id":"c1","object":"chat.completion.chunk","created":1,"model":"qwen3.5:4b","choices":[],"usage":{"prompt_tokens":9,"completion_tokens":12,"total_tokens":21}}

            data: [DONE]

            """;

    @DynamicPropertySource
    static void providersOnWireMock(DynamicPropertyRegistry registry) {
        registry.add("llm.providers.ollama.base-url", () -> wm.baseUrl() + "/v1");
        registry.add("llm.providers.groq.base-url", () -> wm.baseUrl() + "/openai/v1");
        registry.add("llm.providers.groq.api-key", () -> "gsk_test");
        registry.add("llm.providers.gemini.api-key", () -> "");
        registry.add("llm.providers.anthropic.api-key", () -> "");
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

    @BeforeEach
    @AfterEach
    void emptyLedger() {
        jdbcClient.sql("delete from token_usage").update();
    }

    private MvcTestResult stream(String uri, String body) {
        return mvc.post().uri(uri).contentType(MediaType.APPLICATION_JSON).accept(MediaType.TEXT_EVENT_STREAM)
                .content(body).exchange();
    }

    private String onlyStatus() {
        return jdbcClient.sql("select status from token_usage").query(String.class).single();
    }

    @Test
    void streamsDeltasThenDoneAndRecordsTheUsage() {
        wm.stubFor(post("/v1/chat/completions").willReturn(aResponse()
                .withHeader("Content-Type", "text/event-stream").withBody(STREAM)));

        MvcTestResult result = stream("/api/v1/chat/stream", HELLO);

        assertThat(result).hasStatusOk().hasContentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM);
        assertThat(result).bodyText()
                .containsSubsequence("event:delta", "{\"text\":\"Hello\"}",
                        "event:delta", "{\"text\":\" there!\"}", "event:done")
                .contains("\"model\":\"local-qwen\"")
                .contains("\"finishReason\":\"stop\"")
                .contains("\"totalTokens\":21")
                .doesNotContain("event:error");
        assertThat(onlyStatus()).isEqualTo("COMPLETED");
        assertThat(usageRepository.sumTotalTokensSince("local-qwen", NOW.minusSeconds(3_600))).isEqualTo(21);
    }

    @Test
    void unknownModelIsAPlainProblemResponseBeforeAnyStream() {
        MvcTestResult result = stream("/api/v1/chat/stream?model=no-such-model", HELLO);

        assertThat(result).hasStatus(404).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
        wm.verify(0, postRequestedFor(anyUrl()));
    }

    @Test
    void spentBudgetIsAPlain429WithRetryAfterBeforeAnyStream() {
        usageRepository.save(new TokenUsage(UUID.randomUUID(), "groq-gpt-oss-20b", 60_000, 40_000,
                UsageStatus.COMPLETED, NOW.minusSeconds(60)));

        assertThat(stream("/api/v1/chat/stream?model=groq-gpt-oss-20b", HELLO))
                .hasStatus(429)
                .hasHeader("Retry-After", "5400");
        wm.verify(0, postRequestedFor(anyUrl()));
    }

    @Test
    void invalidBodyIsAPlain400() {
        assertThat(stream("/api/v1/chat/stream", "{\"messages\": []}")).hasStatus(400);
    }

    @Test
    void providerErrorBeforeAnyDataIsAnErrorEventAndRecordsNothing() {
        wm.stubFor(post("/v1/chat/completions").willReturn(aResponse().withStatus(500)
                .withBody("{\"error\": \"secret internal detail\"}")));

        MvcTestResult result = stream("/api/v1/chat/stream", HELLO);

        assertThat(result).hasStatusOk();
        assertThat(result).bodyText()
                .contains("event:error")
                .contains("\"status\":502")
                .contains("answered HTTP 500")
                .doesNotContain("secret internal detail")
                .doesNotContain("event:done");
        assertThat(jdbcClient.sql("select count(*) from token_usage").query(Long.class).single()).isZero();
    }
}
