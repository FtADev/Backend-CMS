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
            assertThat(count(schema, "content_types")).isZero();

            List<String> applied = jdbcTemplate.queryForList(
                    "select version from " + schema
                            + ".flyway_schema_history where success and version is not null order by installed_rank",
                    String.class);
            assertThat(applied).containsExactly("1", "2", "4");

            var alreadyCurrent = Flyway.configure()
                    .dataSource(Objects.requireNonNull(jdbcTemplate.getDataSource()))
                    .schemas(schema)
                    .defaultSchema(schema)
                    .locations("classpath:db/migration")
                    .load()
                    .migrate();
            assertThat(alreadyCurrent.migrationsExecuted)
                    .as("an already-V4 database is a no-op")
                    .isZero();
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
