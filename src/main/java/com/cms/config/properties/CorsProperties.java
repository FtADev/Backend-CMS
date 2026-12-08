package com.cms.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * CORS settings. Origins come from the environment in every deployed profile; an empty
 * list means no cross-origin access (fail closed).
 */
@ConfigurationProperties(prefix = "cms.cors")
public record CorsProperties(
        List<String> allowedOrigins,
        List<String> allowedMethods,
        List<String> allowedHeaders,
        Long maxAgeSeconds) {

    public CorsProperties {
        allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
        // Credentials are always allowed, so a wildcard is never a valid origin list.
        if (allowedOrigins.stream().anyMatch(origin -> origin == null || origin.isBlank()
                || origin.trim().equals("*"))) {
            throw new IllegalArgumentException(
                    "cms.cors.allowed-origins must contain exact origins; '*' is not allowed with credentials.");
        }
        allowedMethods = allowedMethods == null || allowedMethods.isEmpty()
                ? List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                : List.copyOf(allowedMethods);
        allowedHeaders = allowedHeaders == null || allowedHeaders.isEmpty()
                ? List.of("Authorization", "Content-Type", "X-Request-ID", "X-XSRF-TOKEN", "If-Match", "If-None-Match")
                : List.copyOf(allowedHeaders);
        maxAgeSeconds = maxAgeSeconds == null ? 3600L : maxAgeSeconds;
    }
}
