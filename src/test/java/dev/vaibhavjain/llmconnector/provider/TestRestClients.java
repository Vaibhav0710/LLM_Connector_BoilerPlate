package dev.vaibhavjain.llmconnector.provider;

import dev.vaibhavjain.llmconnector.config.LlmProperties;
import dev.vaibhavjain.llmconnector.config.ProviderHttpConfiguration;
import java.time.Duration;
import org.springframework.web.client.RestClient;

/** The production provider client for adapter tests. */
final class TestRestClients {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration DEFAULT_READ_TIMEOUT = Duration.ofSeconds(5);

    private TestRestClients() {
    }

    /** Roomy timeouts, so a cold first call never fails a test. */
    static RestClient standard() {
        return withReadTimeout(DEFAULT_READ_TIMEOUT);
    }

    /** The production stream reader with a roomy idle timeout. */
    static ProviderStreams streams() {
        return new ProviderStreams(ProviderHttpConfiguration.streamingRestClient(
                RestClient.builder(), new LlmProperties.Http(CONNECT_TIMEOUT, DEFAULT_READ_TIMEOUT)), DEFAULT_READ_TIMEOUT);
    }

    static RestClient withReadTimeout(Duration readTimeout) {
        return ProviderHttpConfiguration.restClient(
                RestClient.builder(), new LlmProperties.Http(CONNECT_TIMEOUT, readTimeout));
    }
}
