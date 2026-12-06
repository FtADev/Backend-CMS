package com.cms.entry.repository;

import com.cms.entry.dto.EntryReferenceResponse;
import com.cms.entry.dto.EntryRelationResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Relation lookups. Batch type resolution keeps validator writes and reverse-reference
 * pages free of per-row N+1 queries.
 */
@Repository
public class EntryReferenceLookup {

    private final JdbcTemplate jdbc;

    public EntryReferenceLookup(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<UUID, String> findTypeUids(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        String placeholders = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        Map<UUID, String> result = new HashMap<>();
        jdbc.query("""
                        select e.id, ct.uid
                        from entries e join content_types ct on ct.id = e.content_type_id
                        where e.id in (%s)
                        """.formatted(placeholders),
                rs -> {
                    result.put(rs.getObject("id", UUID.class), rs.getString("uid"));
                },
                ids.toArray());
        return result;
    }

    public long countReferences(UUID targetEntryId) {
        Long count = jdbc.queryForObject(
                "select count(*) from entry_relations where target_entry_id = ?",
                Long.class, targetEntryId);
        return count == null ? 0 : count;
    }

    public List<EntryRelationResponse> listRelations(UUID sourceEntryId) {
        return jdbc.query("""
                        select r.field_key, r.position, r.target_entry_id, ct.uid as target_type,
                               t.title, t.locale
                        from entry_relations r
                        join entries t on t.id = r.target_entry_id
                        join content_types ct on ct.id = t.content_type_id
                        where r.source_entry_id = ?
                        order by r.field_key, r.position
                        """,
                (rs, rowNum) -> new EntryRelationResponse(
                        rs.getString("field_key"),
                        rs.getInt("position"),
                        rs.getObject("target_entry_id", UUID.class),
                        rs.getString("target_type"),
                        rs.getString("title"),
                        rs.getString("locale")),
                sourceEntryId);
    }

    public List<EntryReferenceResponse> pageReferences(UUID targetEntryId, int limit, long offset) {
        return jdbc.query("""
                        select r.source_entry_id, ct.uid as type, s.title, s.locale,
                               r.field_key, r.position
                        from entry_relations r
                        join entries s on s.id = r.source_entry_id
                        join content_types ct on ct.id = s.content_type_id
                        where r.target_entry_id = ?
                        order by s.updated_at desc, s.id, r.field_key, r.position
                        limit ? offset ?
                        """,
                (rs, rowNum) -> new EntryReferenceResponse(
                        rs.getObject("source_entry_id", UUID.class),
                        rs.getString("type"),
                        rs.getString("title"),
                        rs.getString("locale"),
                        rs.getString("field_key"),
                        rs.getInt("position")),
                targetEntryId, limit, offset);
    }

    /**
     * Detects a component still present in stored block values even after it was removed
     * from every schema. Used by the component deletion guard; the JSON path is a
     * constant, never client-built.
     */
    public boolean componentUsedInEntryData(String componentUid) {
        Boolean used = jdbc.queryForObject("""
                        select exists (
                            select 1 from entries
                            where jsonb_path_exists(data, '$.** ? (@.component == $uid)',
                                                    jsonb_build_object('uid', ?::text))
                        )
                        """,
                Boolean.class, componentUid);
        return Boolean.TRUE.equals(used);
    }
}
