package dev.vaibhavjain.llmconnector.config;

import java.net.http.HttpClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** The one HTTP client all provider adapters share, with the timeouts from {@code llm.http}. */
@Configuration(proxyBeanMethods = false)
public class ProviderHttpConfiguration {

    @Bean
    RestClient providerRestClient(RestClient.Builder builder, LlmProperties properties) {
        return restClient(builder, properties.http());
    }

    public static RestClient restClient(RestClient.Builder builder, LlmProperties.Http http) {
        // HTTP/1.1: on plain http:// the JDK client otherwise tries an h2c upgrade, which some servers reset.
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(http.connectTimeout())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(http.readTimeout());
        return builder.requestFactory(requestFactory).build();
    }
}
