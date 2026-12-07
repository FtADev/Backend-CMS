package com.cms.settings.dto;

/** The frontend {@code WorkspaceSettings} document plus the locking version. */
public record WorkspaceSettingsResponse(
        long version,
        String workspaceName,
        String cmsName,
        String timezone,
        String adminEmail,
        String defaultLocale,
        String fallbackLocale,
        int maxUploadMb,
        int pageSize,
        int maxPageSize,
        String previewUrlTemplate) {
}
