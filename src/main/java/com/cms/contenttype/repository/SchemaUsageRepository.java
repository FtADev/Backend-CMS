package com.cms.contenttype.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Read-side queries over the schema tables that JPQL cannot express (JSONB arrays and
 * graph edges). Every method is a single statement so list/usage endpoints stay free of
 * N+1 behaviour.
 */
@Repository
public class SchemaUsageRepository {

    private static final String USAGE_SQL = """
            select ct.uid,
                   ct.name as content_type_name,
                   ct.kind,
                   f.key,
                   f.name as field_name,
                   case when f.component_uid = ? then 'component' else 'dynamic-zone' end as mode
              from content_type_fields f
              join content_types ct on ct.id = f.content_type_id
             where f.component_uid = ?
                or f.component_uids @> jsonb_build_array(?::text)
             order by ct.name, f.position
            """;

    private final JdbcTemplate jdbcTemplate;

    public SchemaUsageRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public record UsageRow(String contentTypeUid,
                           String contentTypeName,
                           String kind,
                           String fieldKey,
                           String fieldName,
                           String mode) {
    }

    public List<UsageRow> findComponentUsages(String uid) {
        return jdbcTemplate.query(USAGE_SQL, (rs, rowNum) -> new UsageRow(
                rs.getString("uid"),
                rs.getString("content_type_name"),
                rs.getString("kind"),
                rs.getString("key"),
                rs.getString("field_name"),
                rs.getString("mode")), uid, uid, uid);
    }

    public boolean isComponentReferenced(String uid) {
        Boolean exists = jdbcTemplate.queryForObject("""
                select exists(
                    select 1 from content_type_fields
                     where component_uid = ?
                        or component_uids @> jsonb_build_array(?::text))
                """, Boolean.class, uid, uid);
        return Boolean.TRUE.equals(exists);
    }

    public boolean isRelationTarget(String uid) {
        Boolean exists = jdbcTemplate.queryForObject(
                "select exists(select 1 from content_type_fields where target_uid = ?)",
                Boolean.class, uid);
        return Boolean.TRUE.equals(exists);
    }

    /**
     * Component-reference edges for every component: {@code component uid -> referenced
     * component uids} (both `component` and Dynamic Zone `components`). One query.
     */
    public Map<String, Set<String>> componentEdges() {
        Map<String, Set<String>> edges = new LinkedHashMap<>();
        jdbcTemplate.query("""
                select ct.uid as source, f.component_uid as target
                  from content_type_fields f
                  join content_types ct on ct.id = f.content_type_id
                 where ct.kind = 'COMPONENT' and f.component_uid is not null
                union all
                select ct.uid as source, jsonb_array_elements_text(f.component_uids) as target
                  from content_type_fields f
                  join content_types ct on ct.id = f.content_type_id
                 where ct.kind = 'COMPONENT' and f.component_uids is not null
                """, rs -> {
            String source = rs.getString("source");
            String target = rs.getString("target");
            edges.computeIfAbsent(source, key -> new LinkedHashSet<>()).add(target);
        });
        return edges;
    }
}
