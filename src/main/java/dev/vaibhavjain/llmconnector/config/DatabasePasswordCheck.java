package dev.vaibhavjain.llmconnector.config;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Stops startup when no database password is configured. Without it, the first sign of the mistake would be a
 * misleading "password authentication failed" from PostgreSQL.
 */
public class DatabasePasswordCheck implements EnvironmentPostProcessor {

    static final String PASSWORD_PROPERTY = "spring.datasource.password";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String password = environment.getProperty(PASSWORD_PROPERTY);
        if (password == null || password.isBlank()) {
            throw new IllegalStateException("No database password configured. Set DB_PASSWORD in .env "
                    + "(copy .env.example to .env) or as an environment variable, then start the app again.");
        }
    }
}
