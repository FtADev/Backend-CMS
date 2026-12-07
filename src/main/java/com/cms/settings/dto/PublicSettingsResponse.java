package com.cms.settings.dto;

/** The anonymous, public-safe subset. Never contains email, limits or templates. */
public record PublicSettingsResponse(
        String workspaceName,
        String cmsName,
        String defaultLocale,
        String fallbackLocale,
        String timezone) {
}
