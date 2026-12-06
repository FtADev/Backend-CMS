package com.cms.entry.repository;

import com.cms.entry.domain.MediaReference;
import com.cms.entry.domain.RelationReference;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

/**
 * Derived relation/media rows. Both are replaced in the same transaction as the entry
 * document, so a failed write can never leave a partial index behind.
 */
@Repository
public class EntryRelationRepository {

    private final JdbcTemplate jdbc;

    public EntryRelationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void replaceRelations(UUID sourceEntryId, List<RelationReference> relations) {
        jdbc.update("delete from entry_relations where source_entry_id = ?", sourceEntryId);
        for (RelationReference relation : relations) {
            jdbc.update("""
                            insert into entry_relations
                                (source_entry_id, field_key, target_entry_id, position, target_type_uid)
                            values (?, ?, ?, ?, ?)
                            """,
                    sourceEntryId, relation.fieldKey(), relation.targetEntryId(),
                    relation.position(), relation.targetTypeUid());
        }
    }

    public void replaceMediaRefs(UUID entryId, List<MediaReference> mediaRefs) {
        jdbc.update("delete from entry_media_refs where entry_id = ?", entryId);
        for (MediaReference media : mediaRefs) {
            jdbc.update("""
                            insert into entry_media_refs
                                (entry_id, field_key, asset_id, item_index, json_path)
                            values (?, ?, ?, ?, ?)
                            """,
                    entryId, media.fieldKey(), media.assetId(), media.itemIndex(),
                    media.jsonPath());
        }
    }

    public void deleteForEntry(UUID entryId) {
        jdbc.update("delete from entry_relations where source_entry_id = ?", entryId);
        jdbc.update("delete from entry_media_refs where entry_id = ?", entryId);
    }
}
