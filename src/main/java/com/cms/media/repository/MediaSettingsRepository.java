package com.cms.media.repository;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.OptionalLong;

/** Read-only access to the workspace upload setting; settings ownership is Phase 8. */
@Repository
public class MediaSettingsRepository {

    private final JdbcTemplate jdbc;

    public MediaSettingsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public OptionalLong maxUploadMb() {
        try {
            Long value = jdbc.queryForObject(
                    "select max_upload_mb from settings where id = 1", Long.class);
            return value == null || value <= 0 ? OptionalLong.empty() : OptionalLong.of(value);
        } catch (EmptyResultDataAccessException ex) {
            return OptionalLong.empty();
        }
    }
}
