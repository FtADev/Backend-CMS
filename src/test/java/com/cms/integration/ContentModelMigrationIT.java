package com.cms.integration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves V4 applies to an existing Phase 3 database (V1+V2 applied) without losing users,
 * roles, permissions, grants or settings, and skips the unused V3 slot cleanly.
 */
class ContentModelMigrationIT extends AbstractIntegrationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void upgradesAnExistingPhaseThreeSchemaWithoutDataLoss() {
        String schema = "phase4_legacy_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        try {
            Flyway.configure()
                    .dataSource(Objects.requireNonNull(jdbcTemplate.getDataSource()))
                    .schemas(schema)
                    .defaultSchema(schema)
                    .locations("classpath:db/migration")
                    .target(MigrationVersion.fromVersion("2"))
                    .load()
                    .migrate();

            jdbcTemplate.update("""
                    insert into %s.users (id, email, password_hash, name, role_id, active)
                    select gen_random_uuid(), 'legacy@example.test', 'legacy-hash', 'Legacy', id, true
                      from %s.roles where code = 'author'
                    """.formatted(schema, schema));
            jdbcTemplate.update("update " + schema + ".settings set workspace_name = 'Legacy CMS' where id = 1");

            int users = count(schema, "users");
            int roles = count(schema, "roles");
            int permissions = count(schema, "permissions");
            int grants = count(schema, "role_permissions");
            int settings = count(schema, "settings");
            assertThat(users).isEqualTo(1);
            assertThat(tableExists(schema, "content_types")).isFalse();

            Flyway.configure()
                    .dataSource(Objects.requireNonNull(jdbcTemplate.getDataSource()))
                    .schemas(schema)
                    .defaultSchema(schema)
                    .locations("classpath:db/migration")
                    .load()
                    .migrate();

            assertThat(count(schema, "users")).isEqualTo(users);
            assertThat(count(schema, "roles")).isEqualTo(roles);
            assertThat(count(schema, "permissions")).isEqualTo(permissions);
            assertThat(count(schema, "role_permissions")).isEqualTo(grants);
            assertThat(count(schema, "settings")).isEqualTo(settings);
            assertThat(jdbcTemplate.queryForObject(
                    "select workspace_name from " + schema + ".settings where id = 1", String.class))
                    .isEqualTo("Legacy CMS");
            assertThat(jdbcTemplate.queryForObject(
                    "select email from " + schema + ".users where email = 'legacy@example.test'", String.class))
                    .isEqualTo("legacy@example.test");

            assertThat(tableExists(schema, "content_types")).isTrue();
            assertThat(tableExists(schema, "content_type_fields")).isTrue();
            assertThat(tableExists(schema, "content_type_versions")).isTrue();
            assertThat(tableExists(schema, "entries")).isTrue();
            assertThat(tableExists(schema, "locales")).isTrue();
            assertThat(count(schema, "content_types")).isZero();
            assertThat(jdbcTemplate.queryForObject(
                    "select count(*) from " + schema + ".locales where code in ('en', 'fa-IR')",
                    Integer.class)).isEqualTo(2);

            List<String> applied = jdbcTemplate.queryForList(
                    "select version from " + schema
                            + ".flyway_schema_history where success and version is not null order by installed_rank",
                    String.class);
            assertThat(applied).containsExactly("1", "2", "4", "5", "6", "7", "8");

            var alreadyCurrent = Flyway.configure()
                    .dataSource(Objects.requireNonNull(jdbcTemplate.getDataSource()))
                    .schemas(schema)
                    .defaultSchema(schema)
                    .locations("classpath:db/migration")
                    .load()
                    .migrate();
            assertThat(alreadyCurrent.migrationsExecuted)
                    .as("an already-V8 database is a no-op")
                    .isZero();
        } finally {
            jdbcTemplate.execute("drop schema if exists " + schema + " cascade");
        }
    }

    @Test
    void upgradesAnExistingV4SchemaWithoutLosingContentTypesOrVersions() {
        String schema = "phase5_legacy_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        try {
            Flyway.configure()
                    .dataSource(Objects.requireNonNull(jdbcTemplate.getDataSource()))
                    .schemas(schema)
                    .defaultSchema(schema)
                    .locations("classpath:db/migration")
                    .target(MigrationVersion.fromVersion("4"))
                    .load()
                    .migrate();

            jdbcTemplate.update("""
                    insert into %s.content_types (uid, api_id, name, kind, version, title_field)
                    values ('legacy-articles', 'legacy-articles', 'Legacy articles', 'COLLECTION', 3, 'title')
                    """.formatted(schema));
            UUID typeId = jdbcTemplate.queryForObject(
                    "select id from " + schema + ".content_types where uid = 'legacy-articles'", UUID.class);
            jdbcTemplate.update("""
                    insert into %s.content_type_fields
                        (content_type_id, key, name, type, required, localized, position)
                    values (?, 'title', 'Title', 'Text', true, false, 0)
                    """.formatted(schema), typeId);
            jdbcTemplate.update("""
                    insert into %s.content_type_versions (content_type_id, version, snapshot)
                    values (?, 3, '{"uid":"legacy-articles","fields":[]}'::jsonb)
                    """.formatted(schema), typeId);
            jdbcTemplate.update("""
                    insert into %s.content_types (uid, api_id, name, kind, version)
                    values ('legacy-hero', 'legacy-hero', 'Legacy hero', 'COMPONENT', 2)
                    """.formatted(schema));

            Flyway.configure()
                    .dataSource(Objects.requireNonNull(jdbcTemplate.getDataSource()))
                    .schemas(schema)
                    .defaultSchema(schema)
                    .locations("classpath:db/migration")
                    .load()
                    .migrate();

            assertThat(jdbcTemplate.queryForObject(
                    "select version from " + schema + ".content_types where uid = 'legacy-articles'",
                    Integer.class)).isEqualTo(3);
            assertThat(jdbcTemplate.queryForObject(
                    "select count(*) from " + schema + ".content_type_fields where key = 'title'",
                    Integer.class)).isEqualTo(1);
            assertThat(jdbcTemplate.queryForObject(
                    "select count(*) from " + schema + ".content_type_versions where version = 3",
                    Integer.class)).isEqualTo(1);
            assertThat(jdbcTemplate.queryForObject(
                    "select version from " + schema + ".content_types where uid = 'legacy-hero'",
                    Integer.class)).isEqualTo(2);
            assertThat(count(schema, "content_types")).isEqualTo(2);
            assertThat(jdbcTemplate.queryForObject(
                    "select count(*) from " + schema + ".entries", Integer.class)).isZero();
            assertThat(count(schema, "locales")).isEqualTo(2);
        } finally {
            jdbcTemplate.execute("drop schema if exists " + schema + " cascade");
        }
    }

    @Test
    void upgradesV5ToV6PreservingEntriesRevisionsAndRelationsAndValidatesTheMediaFk() {
        String schema = "phase6_legacy_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        try {
            Flyway.configure()
                    .dataSource(Objects.requireNonNull(jdbcTemplate.getDataSource()))
                    .schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration")
                    .target(MigrationVersion.fromVersion("5"))
                    .load().migrate();

            jdbcTemplate.update("""
                    insert into %s.content_types (uid, api_id, name, kind, version, title_field)
                    values ('legacy-posts', 'legacy-posts', 'Legacy posts', 'COLLECTION', 2, 'title')
                    """.formatted(schema));
            UUID typeId = jdbcTemplate.queryForObject(
                    "select id from " + schema + ".content_types where uid = 'legacy-posts'", UUID.class);
            UUID source = UUID.randomUUID();
            UUID target = UUID.randomUUID();
            UUID group = UUID.randomUUID();
            jdbcTemplate.update("""
                    insert into %s.entries (id, content_type_id, translation_group_id, locale,
                                            slug, title, status, data)
                    values (?, ?, ?, 'en', 'source', 'Source', 'DRAFT', '{"title":"Source"}'::jsonb)
                    """.formatted(schema), source, typeId, group);
            jdbcTemplate.update("""
                    insert into %s.entries (id, content_type_id, translation_group_id, locale,
                                            slug, title, status, data)
                    values (?, ?, ?, 'fa-IR', 'target', 'Target', 'DRAFT', '{"title":"Target"}'::jsonb)
                    """.formatted(schema), target, typeId, UUID.randomUUID());
            jdbcTemplate.update("""
                    insert into %s.entry_versions (entry_id, version, schema_version, data, status)
                    values (?, 1, 2, '{"title":"Source"}'::jsonb, 'DRAFT')
                    """.formatted(schema), source);
            jdbcTemplate.update("""
                    insert into %s.entry_relations
                        (source_entry_id, field_key, target_entry_id, position, target_type_uid)
                    values (?, 'related', ?, 0, 'legacy-posts')
                    """.formatted(schema), source, target);

            Flyway.configure()
                    .dataSource(Objects.requireNonNull(jdbcTemplate.getDataSource()))
                    .schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration")
                    .load().migrate();

            assertThat(count(schema, "entries")).isEqualTo(2);
            assertThat(count(schema, "entry_versions")).isEqualTo(1);
            assertThat(count(schema, "entry_relations")).isEqualTo(1);
            assertThat(count(schema, "media_assets")).isZero();
            assertThat(jdbcTemplate.queryForObject(
                    "select title from " + schema + ".entries where id = ?", String.class, source))
                    .isEqualTo("Source");

            UUID asset = UUID.randomUUID();
            jdbcTemplate.update("""
                    insert into %s.media_assets
                        (id, original_filename, storage_filename, relative_path, size_bytes,
                         mime_type, media_type, visibility, checksum_sha256)
                    values (?, 'x.png', ?, ?, 3, 'image/png', 'IMAGE', 'PRIVATE', ?)
                    """.formatted(schema), asset, asset + ".png", "private/2026/01/" + asset + ".png",
                    "a".repeat(64));
            jdbcTemplate.update("""
                    insert into %s.entry_media_refs (entry_id, field_key, asset_id, item_index, json_path)
                    values (?, 'cover', ?, 0, '/cover')
                    """.formatted(schema), source, asset);
            Boolean validated = jdbcTemplate.queryForObject("""
                    select convalidated from pg_constraint
                     where conname = 'fk_entry_media_refs_asset'
                       and conrelid = ?::regclass
                    """, Boolean.class, schema + ".entry_media_refs");
            assertThat(validated).isTrue();
            assertThat(count(schema, "entry_media_refs")).isEqualTo(1);
        } finally {
            jdbcTemplate.execute("drop schema if exists " + schema + " cascade");
        }
    }

    @Test
    void upgradesV6ToV7PreservingPublicationSnapshotsAndAddingIndexesAndLocaleGuards() {
        String schema = "phase7_legacy_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        try {
            Flyway.configure()
                    .dataSource(Objects.requireNonNull(jdbcTemplate.getDataSource()))
                    .schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration")
                    .target(MigrationVersion.fromVersion("6"))
                    .load().migrate();

            jdbcTemplate.update("""
                    insert into %s.content_types (uid, api_id, name, kind, version, title_field)
                    values ('legacy-published', 'legacy-published', 'Legacy published',
                            'COLLECTION', 2, 'title')
                    """.formatted(schema));
            UUID typeId = jdbcTemplate.queryForObject(
                    "select id from " + schema + ".content_types where uid = 'legacy-published'",
                    UUID.class);
            UUID entryId = UUID.randomUUID();
            jdbcTemplate.update("""
                    insert into %s.entries
                        (id, content_type_id, translation_group_id, locale, slug, title, status,
                         data, published_data, published_at, published_revision)
                    values (?, ?, ?, 'en', 'legacy-slug', 'Legacy title', 'PUBLISHED',
                            '{"title":"Draft title"}'::jsonb,
                            '{"title":"Published title"}'::jsonb, now(), 2)
                    """.formatted(schema), entryId, typeId, UUID.randomUUID());
            jdbcTemplate.update("""
                    insert into %s.entry_versions
                        (entry_id, version, schema_version, data, status, published)
                    values (?, 2, 2, '{"title":"Published title"}'::jsonb, 'PUBLISHED', true)
                    """.formatted(schema), entryId);

            Flyway.configure()
                    .dataSource(Objects.requireNonNull(jdbcTemplate.getDataSource()))
                    .schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration")
                    .load().migrate();

            assertThat(jdbcTemplate.queryForObject(
                    "select published_data ->> 'title' from " + schema + ".entries where id = ?",
                    String.class, entryId)).isEqualTo("Published title");
            assertThat(jdbcTemplate.queryForObject(
                    "select status from " + schema + ".entries where id = ?", String.class, entryId))
                    .isEqualTo("PUBLISHED");
            assertThat(jdbcTemplate.queryForObject(
                    "select count(*) from " + schema + ".entry_versions where published",
                    Integer.class)).isEqualTo(1);
            assertThat(jdbcTemplate.queryForObject("""
                    select count(*) from information_schema.columns
                     where table_schema = ? and table_name = 'entries' and column_name = 'review_reason'
                    """, Integer.class, schema)).isEqualTo(1);
            assertThat(jdbcTemplate.queryForObject("""
                    select count(*) from pg_indexes
                     where schemaname = ?
                       and indexname in ('idx_entries_public_slug', 'idx_entries_scheduled_due',
                                         'idx_entry_versions_published', 'idx_locales_fallback')
                    """, Integer.class, schema)).isEqualTo(4);
            assertThat(jdbcTemplate.queryForObject("""
                    select count(*) from pg_constraint
                     where conrelid = ?::regclass and conname = 'ck_locales_code'
                    """, Integer.class, schema + ".locales")).isEqualTo(1);
            assertThat(jdbcTemplate.queryForObject(
                    "select count(*) from " + schema + ".locales where code in ('en', 'fa-IR')",
                    Integer.class)).isEqualTo(2);
        } finally {
            jdbcTemplate.execute("drop schema if exists " + schema + " cascade");
        }
    }

    @Test
    void upgradesV7ToV8PreservingSettingsAndAddingThePhaseEightTables() {
        String schema = "phase8_legacy_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        try {
            Flyway.configure()
                    .dataSource(Objects.requireNonNull(jdbcTemplate.getDataSource()))
                    .schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration")
                    .target(MigrationVersion.fromVersion("7"))
                    .load().migrate();

            jdbcTemplate.update("update " + schema
                    + ".settings set workspace_name = 'Phase seven workspace', page_size = 40,"
                    + " max_page_size = 90 where id = 1");
            assertThat(tableExists(schema, "menus")).isFalse();

            Flyway.configure()
                    .dataSource(Objects.requireNonNull(jdbcTemplate.getDataSource()))
                    .schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration")
                    .load().migrate();

            assertThat(jdbcTemplate.queryForObject(
                    "select workspace_name from " + schema + ".settings where id = 1", String.class))
                    .isEqualTo("Phase seven workspace");
            assertThat(jdbcTemplate.queryForObject(
                    "select page_size from " + schema + ".settings where id = 1", Integer.class))
                    .isEqualTo(40);
            assertThat(jdbcTemplate.queryForObject(
                    "select version from " + schema + ".settings where id = 1", Long.class))
                    .isZero();
            assertThat(jdbcTemplate.queryForObject(
                    "select count(*) from " + schema + ".locales", Integer.class)).isEqualTo(2);

            for (String table : new String[]{"menus", "menu_items", "api_clients",
                    "webhook_endpoints", "webhook_deliveries", "activity_logs"}) {
                assertThat(tableExists(schema, table)).as("table %s", table).isTrue();
            }
            assertThat(jdbcTemplate.queryForObject("""
                    select count(*) from information_schema.columns
                     where table_schema = ? and table_name = 'api_clients' and column_name = 'scopes'
                    """, Integer.class, schema)).isEqualTo(1);
            assertThat(jdbcTemplate.queryForObject("""
                    select count(*) from pg_indexes
                     where schemaname = ?
                       and indexname in ('idx_webhook_deliveries_due', 'idx_activity_created',
                                         'idx_menus_locale')
                    """, Integer.class, schema)).isEqualTo(3);
        } finally {
            jdbcTemplate.execute("drop schema if exists " + schema + " cascade");
        }
    }

    private boolean tableExists(String schema, String table) {
        Integer count = jdbcTemplate.queryForObject("""
                select count(*) from information_schema.tables
                 where table_schema = ? and table_name = ?
                """, Integer.class, schema, table);
        return count != null && count == 1;
    }

    private int count(String schema, String table) {
        Integer value = jdbcTemplate.queryForObject(
                "select count(*) from " + schema + "." + table, Integer.class);
        return value == null ? 0 : value;
    }
}
