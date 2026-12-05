package dev.vaibhavjain.llmconnector.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.mock.env.MockEnvironment;

class DatabasePasswordCheckTest {

    private final DatabasePasswordCheck check = new DatabasePasswordCheck();

    @Test
    void passesWhenThePasswordIsSet() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("spring.datasource.password", "s3cret");

        assertThatCode(() -> check.postProcessEnvironment(environment, new SpringApplication()))
                .doesNotThrowAnyException();
    }

    @Test
    void failsWithAClearMessageWhenThePasswordIsMissing() {
        MockEnvironment environment = new MockEnvironment();

        assertThatThrownBy(() -> check.postProcessEnvironment(environment, new SpringApplication()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DB_PASSWORD")
                .hasMessageContaining(".env");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void failsWhenThePasswordIsBlank(String password) {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("spring.datasource.password", password);

        assertThatThrownBy(() -> check.postProcessEnvironment(environment, new SpringApplication()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DB_PASSWORD");
    }
}
