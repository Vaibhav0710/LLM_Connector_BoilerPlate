package dev.vaibhavjain.llmconnector.web;

import dev.vaibhavjain.llmconnector.config.CallerAuthProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/** Puts {@link ApiKeyFilter} in front of {@code /api/*} only; health checks stay open. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CallerAuthProperties.class)
public class ApiKeyFilterConfiguration {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyFilterConfiguration.class);

    @Bean
    FilterRegistrationBean<ApiKeyFilter> apiKeyFilter(CallerAuthProperties properties) {
        ApiKeyFilter filter = new ApiKeyFilter(properties.apiKeys());
        if (filter.isEnabled()) {
            log.info("Caller keys are required on /api/** ({} configured)", filter.keyCount());
        } else {
            log.info("No caller keys set (CONNECTOR_API_KEYS): /api/** is open to anyone who can reach this service");
        }
        FilterRegistrationBean<ApiKeyFilter> registration = new FilterRegistrationBean<>(filter);
        registration.addUrlPatterns("/api/*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }
}
