package com.cms.settings.dto;

/**
 * Full-document settings update. {@code version} is optional: when present, a stale value
 * is rejected with {@code 409 CONCURRENT_MODIFICATION}; when absent the update is still
 * serialized by the settings row lock.
 */
public record UpdateSettingsRequest(
        Long version,
        String workspaceName,
        String cmsName,
        String timezone,
        String adminEmail,
        String defaultLocale,
        String fallbackLocale,
        Integer maxUploadMb,
        Integer pageSize,
        Integer maxPageSize,
        String previewUrlTemplate) {
}
