package com.cms.media.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Objects;
import java.util.UUID;

/**
 * PostgreSQL transaction advisory locks keyed by asset UUID. Entry writes take these
 * locks, sorted by id, before locking the entry row; media deletion and forced cleanup
 * take the same locks first. This is what makes "check references then delete" safe
 * against a concurrent reference being created.
 */
@Component
public class MediaLockService {

    private final JdbcTemplate jdbc;

    public MediaLockService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void lock(UUID assetId) {
        lockAll(java.util.List.of(assetId));
    }

    public void lockAll(Collection<UUID> assetIds) {
        assetIds.stream()
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .forEach(id -> jdbc.query("select pg_advisory_xact_lock(?)",
                        resultSet -> {
                        },
                        key(id)));
    }

    private long key(UUID id) {
        return id.getMostSignificantBits() ^ id.getLeastSignificantBits();
    }
}
