package dev.vaibhavjain.llmconnector.provider;

import dev.vaibhavjain.llmconnector.config.LlmProperties;
import dev.vaibhavjain.llmconnector.config.ProviderHttpConfiguration;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Reads a provider's Server-Sent Events stream. There is no limit on a stream's total length, only on silence: if
 * the provider sends nothing for the idle timeout ({@code llm.http.read-timeout}), the stream ends with
 * {@link ProviderTimeoutException}.
 */
@Component
public class ProviderStreams {

    private static final Logger log = LoggerFactory.getLogger(ProviderStreams.class);

    private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "provider-stream-watchdog");
        thread.setDaemon(true);
        return thread;
    });

    private final RestClient restClient;
    private final Duration idleTimeout;

    @Autowired
    public ProviderStreams(RestClient.Builder builder, LlmProperties properties) {
        this(ProviderHttpConfiguration.streamingRestClient(builder, properties.http()), properties.http().readTimeout());
    }

    ProviderStreams(RestClient restClient, Duration idleTimeout) {
        this.restClient = restClient;
        this.idleTimeout = idleTimeout;
    }

    /** The client to build stream requests with. */
    public RestClient client() {
        return restClient;
    }

    /**
     * Sends the request and passes the data of each event to {@code onData} until the stream ends. An exception
     * thrown by {@code onData} or by the progress listener stops the stream and is rethrown unchanged.
     */
    public void read(String providerName, RestClient.RequestHeadersSpec<?> request, StreamProgress progress,
            Consumer<String> onData) {
        IdleWatch watch = new IdleWatch();
        watch.touch();
        try {
            ProviderCalls.call(providerName, () -> request.exchange((httpRequest, response) -> {
                watch.attach(response);
                int status = response.getStatusCode().value();
                if (response.getStatusCode().isError()) {
                    log.warn("Provider {} answered HTTP {}", providerName, status);
                    throw new ProviderException("Provider '" + providerName + "' answered HTTP " + status);
                }
                readEvents(response, progress, onData, watch);
                return Boolean.TRUE;
            }));
        } catch (RuntimeException ex) {
            if (watch.fired()) {
                throw timeout(providerName, ex);
            }
            throw ex;
        } finally {
            watch.stop();
        }
        if (watch.fired()) {
            throw timeout(providerName, null);
        }
    }

    /** Only provider silence counts: the watch is paused while our own caller is being written to. */
    private static void readEvents(ClientHttpResponse response, StreamProgress progress, Consumer<String> onData,
            IdleWatch watch) throws IOException {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.getBody(), StandardCharsets.UTF_8))) {
            SseParser.forEachData(reader, watch::touch, data -> {
                watch.suspend();
                progress.activity();
                onData.accept(data);
                watch.touch();
            });
        }
    }

    private ProviderTimeoutException timeout(String providerName, Throwable cause) {
        log.warn("Provider {} sent nothing for {}", providerName, idleTimeout);
        return new ProviderTimeoutException(
                "Provider '" + providerName + "' sent nothing for " + idleTimeout.toSeconds() + " s", cause);
    }

    /**
     * Ends the call when the provider has been silent for the idle timeout, from the moment the request is sent
     * (so a provider that never sends headers is caught too). Closing the response alone does not wake a read
     * already blocked in the JDK client (seen in tests), so the reading thread is interrupted as well. Each reset
     * bumps a generation number, so a firing that was already under way when data arrived does nothing.
     */
    private final class IdleWatch {

        private final Thread reader = Thread.currentThread();
        private ClientHttpResponse response;
        private ScheduledFuture<?> pending;
        private long generation;
        private boolean stopped;
        private volatile boolean fired;

        synchronized void attach(ClientHttpResponse response) {
            this.response = response;
        }

        /** Restarts the countdown. */
        synchronized void touch() {
            if (stopped) {
                return;
            }
            cancelPending();
            long current = ++generation;
            pending = WATCHDOG.schedule(() -> fire(current), idleTimeout.toMillis(), TimeUnit.MILLISECONDS);
        }

        /** Pauses the countdown until the next {@link #touch()}. */
        synchronized void suspend() {
            cancelPending();
            generation++;
        }

        /** Stops the watch for good and clears an interrupt it caused, so it cannot leak into later work. */
        synchronized void stop() {
            stopped = true;
            generation++;
            cancelPending();
            if (fired) {
                Thread.interrupted();
            }
        }

        boolean fired() {
            return fired;
        }

        private void cancelPending() {
            if (pending != null) {
                pending.cancel(false);
                pending = null;
            }
        }

        /** Runs on the watchdog thread. */
        private synchronized void fire(long firedGeneration) {
            if (stopped || firedGeneration != generation) {
                return;
            }
            fired = true;
            reader.interrupt();
            if (response != null) {
                response.close();
            }
        }
    }
}
