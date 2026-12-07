package dev.vaibhavjain.llmconnector.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import dev.vaibhavjain.llmconnector.config.LlmProperties;
import dev.vaibhavjain.llmconnector.config.ProviderHttpConfiguration;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/**
 * Uses a real JDK HTTP server, because a stream's timing matters here: WireMock holds a slowly sent body back until
 * it is complete, so it cannot show the difference between a steady stream and a silent one.
 */
class ProviderStreamsTest {

    private static final Duration IDLE_TIMEOUT = Duration.ofMillis(800);

    private HttpServer server;
    private ProviderStreams streams;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/steady", exchange -> sendEvents(exchange, 200, 12, 200));
        server.createContext("/stall", exchange -> sendEvents(exchange, 200, 1, 5_000));
        server.createContext("/slow-headers", exchange -> {
            sleep(5_000);
            sendEvents(exchange, 200, 1, 0);
        });
        server.createContext("/comments-then-data", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                for (int i = 0; i < 8; i++) {
                    out.write(": OPENROUTER PROCESSING\n\n".getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    sleep(300);
                }
                out.write("data: answer\n\n".getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {
                // the client went away; nothing to do
            }
        });
        server.createContext("/unauthorized", exchange -> {
            byte[] body = "{\"error\":\"bad key sk-secret\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(401, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        streams = new ProviderStreams(
                ProviderHttpConfiguration.streamingRestClient(RestClient.builder(),
                        new LlmProperties.Http(Duration.ofSeconds(2), IDLE_TIMEOUT)),
                IDLE_TIMEOUT);
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    /** Sends {@code count} events, waiting {@code gapMillis} before each one after the first. */
    private static void sendEvents(com.sun.net.httpserver.HttpExchange exchange, int status, int count, long gapMillis)
            throws IOException {
        exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
        exchange.sendResponseHeaders(status, 0);
        try (OutputStream out = exchange.getResponseBody()) {
            for (int i = 0; i < count; i++) {
                if (i > 0 || count == 1) {
                    sleep(i > 0 ? gapMillis : 0);
                }
                out.write(("data: " + i + "\n\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
            if (count == 1) {
                sleep(gapMillis);
            }
        } catch (IOException ignored) {
            // the client went away; nothing to do
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    private StreamProgress progress() {
        return new StreamProgress(text -> { });
    }

    @Test
    void aSteadyStreamMayRunLongerThanTheIdleTimeout() {
        List<String> data = new ArrayList<>();

        streams.read("ollama", streams.client().post().uri(url("/steady")), progress(), data::add);

        assertThat(data).hasSize(12);
    }

    @Test
    void aStreamThatGoesSilentEndsWithATimeout() {
        long start = System.nanoTime();
        List<String> data = new ArrayList<>();

        assertThatThrownBy(() -> streams.read("ollama", streams.client().post().uri(url("/stall")), progress(), data::add))
                .isInstanceOf(ProviderTimeoutException.class)
                .hasMessageContaining("ollama");
        assertThat(data).containsExactly("0");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
    }

    @Test
    void anErrorStatusBecomesProviderExceptionWithoutTheBody() {
        assertThatThrownBy(() -> streams.read("groq", streams.client().post().uri(url("/unauthorized")), progress(), d -> { }))
                .isInstanceOf(ProviderException.class)
                .hasMessageContaining("401")
                .hasMessageNotContaining("sk-secret");
    }

    @Test
    void anExceptionFromTheHandlerStopsTheStreamUnchanged() {
        IllegalStateException stop = new IllegalStateException("caller left");

        assertThatThrownBy(() -> streams.read("ollama", streams.client().post().uri(url("/steady")), progress(), d -> {
            throw stop;
        })).isSameAs(stop);
    }

    @Test
    void marksTheProgressAsStartedOnceDataArrives() {
        StreamProgress progress = progress();

        streams.read("ollama", streams.client().post().uri(url("/steady")), progress, d -> { });

        assertThat(progress.started()).isTrue();
    }

    @Test
    void aProviderThatNeverSendsHeadersEndsWithATimeout() {
        long start = System.nanoTime();

        assertThatThrownBy(() -> streams.read("ollama", streams.client().post().uri(url("/slow-headers")), progress(), d -> { }))
                .isInstanceOf(ProviderTimeoutException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
        assertThat(Thread.currentThread().isInterrupted()).isFalse();
    }

    @Test
    void commentKeepAlivesCountAsSignsOfLife() {
        List<String> data = new ArrayList<>();

        streams.read("openrouter", streams.client().post().uri(url("/comments-then-data")), progress(), data::add);

        assertThat(data).containsExactly("answer");
    }

    @Test
    void timeSpentWritingToOurOwnCallerIsNotCountedAsProviderSilence() {
        List<String> data = new ArrayList<>();

        streams.read("ollama", streams.client().post().uri(url("/steady")), progress(), d -> {
            if (data.isEmpty()) {
                sleep(1_500);
            }
            data.add(d);
        });

        assertThat(data).hasSize(12);
        assertThat(Thread.currentThread().isInterrupted()).isFalse();
    }

    @Test
    void aTimeoutLeavesNoInterruptBehind() {
        assertThatThrownBy(() -> streams.read("ollama", streams.client().post().uri(url("/stall")), progress(), d -> { }))
                .isInstanceOf(ProviderTimeoutException.class);

        assertThat(Thread.currentThread().isInterrupted()).isFalse();
    }
}
