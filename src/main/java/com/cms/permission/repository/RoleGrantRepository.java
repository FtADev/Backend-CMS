package com.cms.permission.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Grants stored in {@code role_permissions}. Kept as explicit SQL in the permission
 * module so a single statement can replace a role's grants atomically, and so no other
 * module has to know the join table.
 */
@Repository
public class RoleGrantRepository {

    private static final String SELECT_KEYS = """
            select rp.role_id as role_id, p.module || ':' || p.action as key
              from role_permissions rp
              join permissions p on p.id = rp.permission_id
            """;

    private final JdbcTemplate jdbcTemplate;

    public RoleGrantRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Set<String> keysForRole(UUID roleId) {
        return new LinkedHashSet<>(jdbcTemplate.query(
                SELECT_KEYS + " where rp.role_id = ? order by key",
                (rs, rowNum) -> rs.getString("key"),
                roleId));
    }

    public Map<UUID, Set<String>> keysForRoles(Collection<UUID> roleIds) {
        if (roleIds.isEmpty()) {
            return Map.of();
        }
        String placeholders = String.join(",", Collections.nCopies(roleIds.size(), "?"));
        Map<UUID, Set<String>> result = new LinkedHashMap<>();
        jdbcTemplate.query(
                        SELECT_KEYS + " where rp.role_id in (" + placeholders + ") order by key",
                        (rs, rowNum) -> Map.entry(rs.getObject("role_id", UUID.class), rs.getString("key")),
                        roleIds.toArray())
                .forEach(row -> result
                        .computeIfAbsent(row.getKey(), ignored -> new LinkedHashSet<>())
                        .add(row.getValue()));
        return result;
    }

    /** Deletes and re-inserts every grant of the role inside the caller's transaction. */
    public void replace(UUID roleId, Collection<UUID> permissionIds) {
        jdbcTemplate.update("delete from role_permissions where role_id = ?", roleId);
        if (permissionIds.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(
                "insert into role_permissions (role_id, permission_id) values (?, ?)",
                permissionIds,
                500,
                (ps, permissionId) -> {
                    ps.setObject(1, roleId);
                    ps.setObject(2, permissionId);
                });
    }
}
