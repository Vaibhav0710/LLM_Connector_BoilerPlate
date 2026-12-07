package dev.vaibhavjain.llmconnector.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ApiKeyFilterTest {

    private static final String KEY = "4f9c2e7a1b8d6053e2a9c4f17b0d8e35";
    private static final String OTHER_KEY = "team-b-0c1d2e3f4a5b6c7d8e9f0a1b";

    private static MockHttpServletResponse call(ApiKeyFilter filter, String header, MockFilterChain chain)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/models");
        if (header != null) {
            request.addHeader("X-API-Key", header);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }

    @Test
    void letsEveryRequestThroughWhenNoKeysAreConfigured() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        call(new ApiKeyFilter(List.of()), null, chain);

        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    void ignoresBlankEntriesSoAnEmptySettingMeansNoCheck() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        call(new ApiKeyFilter(List.of("", "  ")), null, chain);

        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    void rejectsAMissingKeyWithAProblemResponse() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        MockHttpServletResponse response = call(new ApiKeyFilter(List.of(KEY)), null, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentType()).startsWith("application/problem+json");
        assertThat(response.getContentAsString()).contains("\"status\":401").contains("X-API-Key");
        assertThat(response.getHeader("WWW-Authenticate")).isEqualTo("ApiKey header=\"X-API-Key\"");
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void rejectsAWrongKeyWithoutEchoingIt() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        MockHttpServletResponse response = call(new ApiKeyFilter(List.of(KEY)), "guessed-key-value", chain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).doesNotContain("guessed-key-value");
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void rejectsAnEmptyHeaderEvenIfTheConfigHadBlankEntries() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        MockHttpServletResponse response = call(new ApiKeyFilter(List.of(KEY, "")), "", chain);

        assertThat(response.getStatus()).isEqualTo(401);
    }

    @Test
    void acceptsAnyOfTheConfiguredKeysWithSurroundingSpacesTrimmed() throws Exception {
        ApiKeyFilter filter = new ApiKeyFilter(List.of(" " + KEY + " ", OTHER_KEY));

        MockFilterChain first = new MockFilterChain();
        MockFilterChain second = new MockFilterChain();
        call(filter, KEY, first);
        call(filter, OTHER_KEY, second);

        assertThat(first.getRequest()).isNotNull();
        assertThat(second.getRequest()).isNotNull();
    }

    @Test
    void aKeyMustMatchExactlyNotJustItsStart() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        MockHttpServletResponse response = call(new ApiKeyFilter(List.of(KEY)), KEY.substring(0, 10), chain);

        assertThat(response.getStatus()).isEqualTo(401);
    }

    @Test
    void neverStoresTheKeysInItsToString() {
        assertThat(new ApiKeyFilter(List.of(KEY)).toString()).doesNotContain(KEY);
    }

    @Test
    void trimsThePresentedKeyTheSameWayAsTheConfiguredOnes() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        call(new ApiKeyFilter(List.of(KEY)), KEY + " ", chain);

        assertThat(chain.getRequest()).isNotNull();
    }
}
