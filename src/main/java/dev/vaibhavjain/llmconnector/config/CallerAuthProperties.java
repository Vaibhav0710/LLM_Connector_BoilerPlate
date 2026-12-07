package dev.vaibhavjain.llmconnector.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** {@code connector.auth.*}: the caller keys from {@code CONNECTOR_API_KEYS}. Empty means no caller check. */
@ConfigurationProperties("connector.auth")
public record CallerAuthProperties(@DefaultValue List<String> apiKeys) {

    public CallerAuthProperties {
        apiKeys = apiKeys == null ? List.of() : List.copyOf(apiKeys);
    }

    @Override
    public String toString() {
        return "CallerAuthProperties[apiKeys=" + apiKeys.size() + " configured]";
    }
}
