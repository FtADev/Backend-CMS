package com.cms.entry.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/** Read-only locale lookup. Locale management itself is Phase 7. */
@Repository
public class LocaleRepository {

    private final JdbcTemplate jdbc;

    public LocaleRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Shared row lock used while creating an entry, so a concurrent locale delete waits. */
    public Optional<LocaleRecord> findByCodeForShare(String code) {
        return jdbc.query("""
                        select code, label, direction, fallback_code, enabled, position
                        from locales where code = ? for share
                        """,
                (rs, rowNum) -> new LocaleRecord(
                        rs.getString("code"),
                        rs.getString("label"),
                        rs.getString("direction"),
                        rs.getString("fallback_code"),
                        rs.getBoolean("enabled"),
                        rs.getInt("position")),
                code).stream().findFirst();
    }

    public Optional<LocaleRecord> findByCode(String code) {
        return jdbc.query("""
                        select code, label, direction, fallback_code, enabled, position
                        from locales where code = ?
                        """,
                (rs, rowNum) -> new LocaleRecord(
                        rs.getString("code"),
                        rs.getString("label"),
                        rs.getString("direction"),
                        rs.getString("fallback_code"),
                        rs.getBoolean("enabled"),
                        rs.getInt("position")),
                code).stream().findFirst();
    }

    public record LocaleRecord(String code, String label, String direction,
                               String fallbackCode, boolean enabled, int position) {
    }
}
