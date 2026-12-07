package dev.vaibhavjain.llmconnector.provider;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Runs one provider HTTP call and turns every failure into {@link ProviderException} or
 * {@link ProviderTimeoutException}. Provider response bodies never reach a message, a cause or a log line.
 */
final class ProviderCalls {

    private static final Logger log = LoggerFactory.getLogger(ProviderCalls.class);

    private ProviderCalls() {
    }

    static <T> T call(String providerName, Supplier<T> call) {
        T body;
        try {
            body = call.get();
        } catch (RestClientResponseException ex) {
            int status = ex.getStatusCode().value();
            log.warn("Provider {} answered HTTP {}", providerName, status);
            throw new ProviderException("Provider '" + providerName + "' answered HTTP " + status);
        } catch (ResourceAccessException ex) {
            if (isTimeout(ex)) {
                log.warn("Provider {} timed out", providerName);
                throw new ProviderTimeoutException("Provider '" + providerName + "' did not answer in time", ex);
            }
            log.warn("Provider {} could not be reached: {}", providerName, ex.getClass().getSimpleName());
            throw new ProviderException("Provider '" + providerName + "' could not be reached", ex);
        } catch (RestClientException ex) {
            log.warn("Provider {} sent a reply that could not be read", providerName);
            throw new ProviderException("Provider '" + providerName + "' sent a reply that could not be read");
        }
        if (body == null) {
            throw new ProviderException("Provider '" + providerName + "' sent an empty reply");
        }
        return body;
    }

    private static boolean isTimeout(Throwable ex) {
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException) {
                return true;
            }
        }
        return false;
    }

    static String url(String baseUrl, String path) {
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        return base + path;
    }

    static int orZero(Integer value) {
        return value == null ? 0 : value;
    }
}
