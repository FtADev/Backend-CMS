package com.cms.locale.service;

/** Narrow settings read used by locale deletion and public fallback resolution. */
public interface LocaleSettingsPort {

    LocaleDefaults defaults();

    record LocaleDefaults(String defaultLocale, String fallbackLocale) {
    }
}
