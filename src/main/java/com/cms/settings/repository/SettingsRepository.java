package com.cms.settings.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Single-row settings access. The row is created by V1 and never inserted here. */
@Repository
public class SettingsRepository {

    private static final String COLUMNS = """
            version, workspace_name, cms_name, timezone, admin_email, default_locale,
            fallback_locale, max_upload_mb, page_size, max_page_size, preview_url_template,
            updated_by, updated_at
            """;

    private final JdbcTemplate jdbc;

    public SettingsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Row> find() {
        return jdbc.query("select " + COLUMNS + " from settings where id = 1", this::map)
                .stream().findFirst();
    }

    /** The row lock serializes concurrent full-document updates. */
    public Optional<Row> findForUpdate() {
        return jdbc.query("select " + COLUMNS + " from settings where id = 1 for update",
                this::map).stream().findFirst();
    }

    public int update(Row row, UUID updatedBy) {
        return jdbc.update("""
                        update settings
                           set workspace_name = ?, cms_name = ?, timezone = ?, admin_email = ?,
                               default_locale = ?, fallback_locale = ?, max_upload_mb = ?,
                               page_size = ?, max_page_size = ?, preview_url_template = ?,
                               updated_by = ?, updated_at = now(), version = version + 1
                         where id = 1 and version = ?
                        """,
                row.workspaceName(), row.cmsName(), row.timezone(), row.adminEmail(),
                row.defaultLocale(), row.fallbackLocale(), row.maxUploadMb(),
                row.pageSize(), row.maxPageSize(), row.previewUrlTemplate(),
                updatedBy, row.version());
    }

    private Row map(ResultSet rs, int index) throws SQLException {
        return new Row(
                rs.getLong("version"),
                rs.getString("workspace_name"),
                rs.getString("cms_name"),
                rs.getString("timezone"),
                rs.getString("admin_email"),
                rs.getString("default_locale"),
                rs.getString("fallback_locale"),
                rs.getInt("max_upload_mb"),
                rs.getInt("page_size"),
                rs.getInt("max_page_size"),
                rs.getString("preview_url_template"),
                rs.getObject("updated_by", UUID.class),
                rs.getTimestamp("updated_at") == null ? null
                        : rs.getTimestamp("updated_at").toInstant());
    }

    public record Row(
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
            String previewUrlTemplate,
            UUID updatedBy,
            Instant updatedAt) {
    }
}
