package com.cms.integration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationState;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/** Proves the V1 baseline applies cleanly on an empty PostgreSQL 16 database. */
class FlywayMigrationIT extends AbstractIntegrationTest {

    private static final List<String> BASELINE_TABLES =
            List.of("roles", "permissions", "role_permissions", "users", "settings",
                    "refresh_tokens", "password_reset_tokens",
                    "content_types", "content_type_fields", "content_type_versions",
                    "locales", "entries", "entry_versions", "entry_relations", "entry_media_refs",
                    "media_assets",
                    "menus", "menu_items", "api_clients", "webhook_endpoints",
                    "webhook_deliveries", "activity_logs");

    @Autowired
    private Flyway flyway;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void allMigrationsAreAppliedInOrder() {
        var current = flyway.info().current();
        assertThat(current).isNotNull();
        assertThat(current.getVersion().getVersion()).isEqualTo("8");
        assertThat(current.getState()).isEqualTo(MigrationState.SUCCESS);
        assertThat(flyway.info().applied())
                .extracting(info -> info.getVersion().getVersion())
                .containsExactly("1", "2", "4", "5", "6", "7", "8");
        assertThat(flyway.info().applied())
                .allSatisfy(info -> assertThat(info.getState()).isEqualTo(MigrationState.SUCCESS));
    }

    @Test
    void appliedMigrationMatchesClasspathChecksums() {
        assertThatCode(() -> flyway.validate()).doesNotThrowAnyException();
    }

    @Test
    void baselineTablesExist() {
        for (String table : BASELINE_TABLES) {
            Integer count = jdbcTemplate.queryForObject(
                    "select count(*) from information_schema.tables "
                            + "where table_schema = 'public' and table_name = ?",
                    Integer.class, table);
            assertThat(count).as("table %s", table).isEqualTo(1);
        }
    }

    @Test
    void pgcryptoExtensionIsInstalled() {
        Integer count = jdbcTemplate.queryForObject(
                "select count(*) from pg_extension where extname = 'pgcrypto'", Integer.class);
        assertThat(count).isEqualTo(1);
    }

    @Test
    void permissionCatalogCoversEveryModuleAndAction() {
        assertThat(count("permissions")).isEqualTo(91);
        assertThat(countDistinct("permissions", "module")).isEqualTo(13);
        assertThat(countDistinct("permissions", "action")).isEqualTo(7);
    }

    @Test
    void presetRolesAndGrantsAreSeeded() {
        assertThat(count("roles")).isEqualTo(4);
        assertThat(grantCount("super-admin")).isEqualTo(91);
        assertThat(grantCount("administrator")).isEqualTo(89);
        assertThat(grantCount("editor")).isEqualTo(24);
        assertThat(grantCount("author")).isEqualTo(10);
    }

    @Test
    void settingsSingletonIsSeededOnce() {
        // Seed data is asserted on its own fresh schema: other integration suites update the
        // shared settings row, so the shared database is not a reliable seed snapshot.
        String schema = "seed_check_" + java.util.UUID.randomUUID().toString()
                .replace("-", "").substring(0, 10);
        try {
            Flyway.configure()
                    .dataSource(java.util.Objects.requireNonNull(jdbcTemplate.getDataSource()))
                    .schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration")
                    .load().migrate();

            assertThat(jdbcTemplate.queryForObject(
                    "select count(*) from " + schema + ".settings", Integer.class)).isEqualTo(1);
            String workspace = jdbcTemplate.queryForObject(
                    "select workspace_name from " + schema + ".settings where id = 1", String.class);
            assertThat(workspace).isEqualTo("Forma");
        } finally {
            jdbcTemplate.execute("drop schema if exists " + schema + " cascade");
        }
    }

    @Test
    void usersTableEnforcesLowercaseEmailAndForeignKeyRole() {
        Integer lowercaseConstraint = jdbcTemplate.queryForObject("""
                select count(*) from information_schema.table_constraints
                 where table_name = 'users' and constraint_name = 'ck_users_email_lowercase'
                """, Integer.class);
        assertThat(lowercaseConstraint).isEqualTo(1);

        Integer roleForeignKey = jdbcTemplate.queryForObject("""
                select count(*) from information_schema.table_constraints
                 where table_name = 'users' and constraint_type = 'FOREIGN KEY'
                """, Integer.class);
        assertThat(roleForeignKey).isEqualTo(1);
    }

    private int count(String table) {
        Integer value = jdbcTemplate.queryForObject("select count(*) from " + table, Integer.class);
        return value == null ? 0 : value;
    }

    private int countDistinct(String table, String column) {
        Integer value = jdbcTemplate.queryForObject(
                "select count(distinct " + column + ") from " + table, Integer.class);
        return value == null ? 0 : value;
    }

    private int grantCount(String roleCode) {
        Integer value = jdbcTemplate.queryForObject("""
                select count(*) from role_permissions rp
                  join roles r on r.id = rp.role_id
                 where r.code = ?
                """, Integer.class, roleCode);
        return value == null ? 0 : value;
    }
}
