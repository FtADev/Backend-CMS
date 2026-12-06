package com.cms.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Filesystem media configuration. `media-root` is absolutized at startup; production
 * should set it to an absolute host path (for example {@code F:\forma\media} on Windows
 * or {@code /var/lib/forma/media} on Linux).
 */
@ConfigurationProperties(prefix = "cms.storage")
public record MediaStorageProperties(String mediaRoot, String publicBaseUrl) {

    public MediaStorageProperties {
        if (mediaRoot == null || mediaRoot.isBlank()) {
            throw new IllegalArgumentException("cms.storage.media-root must not be blank.");
        }
        if (publicBaseUrl != null && publicBaseUrl.isBlank()) {
            publicBaseUrl = null;
        }
    }
}
