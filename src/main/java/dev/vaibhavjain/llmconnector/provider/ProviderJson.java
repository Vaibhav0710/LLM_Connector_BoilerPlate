package dev.vaibhavjain.llmconnector.provider;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Parses stream events. An unreadable event becomes a {@link ProviderException}; its text is never passed on. */
final class ProviderJson {

    private static final Logger log = LoggerFactory.getLogger(ProviderJson.class);
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private ProviderJson() {
    }

    static <T> T read(String providerName, String json, Class<T> type) {
        try {
            return MAPPER.readValue(json, type);
        } catch (JacksonException ex) {
            log.warn("Provider {} sent a stream event that could not be read", providerName);
            throw new ProviderException("Provider '" + providerName + "' sent a stream event that could not be read");
        }
    }
}
