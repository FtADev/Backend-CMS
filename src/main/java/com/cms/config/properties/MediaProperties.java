package com.cms.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Media limits and cleanup. The effective upload limit is the workspace setting when it
 * can be read, falling back to {@link #maxUploadMb}; the servlet multipart limit remains
 * an outer guard.
 */
@ConfigurationProperties(prefix = "cms.media")
public record MediaProperties(Long maxUploadMb, Cleanup cleanup) {

    public MediaProperties {
        if (maxUploadMb == null || maxUploadMb <= 0) {
            maxUploadMb = 25L;
        }
        if (cleanup == null) {
            cleanup = new Cleanup(true, Duration.ofHours(24), Duration.ofDays(7), 21_600_000L);
        }
    }

    public record Cleanup(boolean enabled, Duration stagingRetention,
                          Duration orphanRetention, long intervalMs) {

        public Cleanup {
            if (stagingRetention == null) {
                stagingRetention = Duration.ofHours(24);
            }
            if (orphanRetention == null) {
                orphanRetention = Duration.ofDays(7);
            }
            if (intervalMs <= 0) {
                intervalMs = 21_600_000L;
            }
        }
    }
}
