package dev.vaibhavjain.llmconnector.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** Full app with caller keys switched on. */
@SpringBootTest(properties = "connector.auth.api-keys=4f9c2e7a1b8d6053e2a9c4f17b0d8e35,team-b-0c1d2e3f4a5b6c7d8e9f0a1b")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ApiKeyAuthTest {

    @Autowired
    private MockMvcTester mvc;

    @Test
    void apiRequestWithoutAKeyIsUnauthorized() {
        assertThat(mvc.get().uri("/api/v1/models"))
                .hasStatus(401)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
    }

    @Test
    void chatRequestWithoutAKeyIsRejectedBeforeAnyWork() {
        assertThat(mvc.post().uri("/api/v1/chat").contentType(MediaType.APPLICATION_JSON)
                .content("{\"messages\":[{\"role\":\"user\",\"content\":\"Hi\"}]}"))
                .hasStatus(401);
    }

    @Test
    void apiRequestWithAConfiguredKeyIsServed() {
        assertThat(mvc.get().uri("/api/v1/models").header("X-API-Key", "team-b-0c1d2e3f4a5b6c7d8e9f0a1b"))
                .hasStatusOk();
    }

    @Test
    void healthCheckStaysOpen() {
        assertThat(mvc.get().uri("/actuator/health")).hasStatusOk();
    }

    @Test
    void apiRequestWithAWrongKeyIsUnauthorized() {
        assertThat(mvc.get().uri("/api/v1/models").header("X-API-Key", "not-a-configured-key"))
                .hasStatus(401)
                .hasHeader("WWW-Authenticate", "ApiKey header=\"X-API-Key\"");
    }

    @Test
    void streamRequestWithoutAKeyIsRejectedBeforeAnyWork() {
        assertThat(mvc.post().uri("/api/v1/chat/stream").contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .content("{\"messages\":[{\"role\":\"user\",\"content\":\"Hi\"}]}"))
                .hasStatus(401);
    }
}
