package com.cms.locale.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Reads the Phase 1 settings singleton. Settings administration is Phase 8; this
 * adapter only exposes the two locale defaults the locale module needs.
 */
@Component
public class LocaleSettingsAdapter implements LocaleSettingsPort {

    private final JdbcTemplate jdbc;

    public LocaleSettingsAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public LocaleDefaults defaults() {
        return jdbc.query("select default_locale, fallback_locale from settings where id = 1",
                rs -> rs.next()
                        ? new LocaleDefaults(rs.getString("default_locale"), rs.getString("fallback_locale"))
                        : new LocaleDefaults(null, null));
    }
}
