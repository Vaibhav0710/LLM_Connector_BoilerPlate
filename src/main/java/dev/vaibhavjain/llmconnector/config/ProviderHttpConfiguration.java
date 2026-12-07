package dev.vaibhavjain.llmconnector.config;

import java.net.http.HttpClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** The HTTP clients the provider adapters share, with the timeouts from {@code llm.http}. */
@Configuration(proxyBeanMethods = false)
public class ProviderHttpConfiguration {

    @Bean
    RestClient providerRestClient(RestClient.Builder builder, LlmProperties properties) {
        return restClient(builder, properties.http());
    }

    /** For whole replies: {@code read-timeout} limits the entire response, body included. */
    public static RestClient restClient(RestClient.Builder builder, LlmProperties.Http http) {
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient(http));
        requestFactory.setReadTimeout(http.readTimeout());
        return builder.clone().requestFactory(requestFactory).build();
    }

    /**
     * For streams: no total limit, because a long answer may stream for minutes. Silence is limited instead, by
     * {@code ProviderStreams}.
     */
    public static RestClient streamingRestClient(RestClient.Builder builder, LlmProperties.Http http) {
        return builder.clone().requestFactory(new JdkClientHttpRequestFactory(httpClient(http))).build();
    }

    // HTTP/1.1: on plain http:// the JDK client otherwise tries an h2c upgrade, which some servers reset.
    private static HttpClient httpClient(LlmProperties.Http http) {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(http.connectTimeout())
                .build();
    }
}
