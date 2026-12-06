package com.cms.entry.service;

import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.contenttype.dto.EntryFieldSpec;
import com.cms.contenttype.dto.EntrySchemaSpec;
import com.cms.contenttype.service.EntrySchemaService;
import com.cms.entry.domain.Entry;
import com.cms.entry.domain.MediaReference;
import com.cms.entry.repository.EntryRelationRepository;
import com.cms.entry.repository.EntryRepository;
import com.cms.media.service.MediaUsagePort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Entry-owned implementation of the media usage boundary. Forced cleanup edits only the
 * draft document and its derived rows; immutable entry_versions snapshots are untouched.
 */
@Component
public class EntryMediaUsageAdapter implements MediaUsagePort {

    private final JdbcTemplate jdbc;
    private final EntryRepository entries;
    private final EntryRelationRepository relationRows;
    private final EntrySchemaService schemas;

    public EntryMediaUsageAdapter(JdbcTemplate jdbc, EntryRepository entries,
                                  EntryRelationRepository relationRows,
                                  EntrySchemaService schemas) {
        this.jdbc = jdbc;
        this.entries = entries;
        this.relationRows = relationRows;
        this.schemas = schemas;
    }

    @Override
    @Transactional(readOnly = true)
    public List<MediaUsage> findUsages(UUID assetId) {
        String token = "%" + assetId + "%";
        List<MediaUsage> usages = new ArrayList<>(jdbc.query("""
                        select r.entry_id, ct.uid, e.title, e.locale, e.status,
                               r.field_key, r.json_path,
                               (e.status = 'PUBLISHED'
                                or (e.published_data is not null
                                    and e.published_data::text like ?)) as published
                          from entry_media_refs r
                          join entries e on e.id = r.entry_id
                          join content_types ct on ct.id = e.content_type_id
                         where r.asset_id = ?
                         order by r.entry_id, r.field_key, r.json_path
                        """,
                (rs, rowNum) -> new MediaUsage(
                        rs.getObject("entry_id", UUID.class),
                        rs.getString("uid"),
                        rs.getString("title"),
                        rs.getString("locale"),
                        rs.getString("status"),
                        rs.getBoolean("published"),
                        rs.getString("field_key"),
                        rs.getString("json_path")),
                token, assetId));
        usages.addAll(jdbc.query("""
                        select e.id, ct.uid, e.title, e.locale, e.status
                          from entries e
                          join content_types ct on ct.id = e.content_type_id
                         where e.published_data is not null
                           and e.published_data::text like ?
                           and not exists (
                               select 1 from entry_media_refs r
                                where r.entry_id = e.id and r.asset_id = ?)
                         order by e.id
                        """,
                (rs, rowNum) -> new MediaUsage(
                        rs.getObject("id", UUID.class),
                        rs.getString("uid"),
                        rs.getString("title"),
                        rs.getString("locale"),
                        rs.getString("status"),
                        true,
                        null,
                        null),
                token, assetId));
        return usages;
    }

    @Override
    @Transactional
    public int removeDraftReferences(UUID assetId) {
        List<MediaUsage> usages = findUsages(assetId);
        if (usages.stream().anyMatch(MediaUsage::published)) {
            throw new ApiException(ErrorCode.MEDIA_IN_USE,
                    "The media asset is referenced by published content and cannot be removed.");
        }
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select entry_id, json_path
                  from entry_media_refs
                 where asset_id = ?
                 order by entry_id, json_path
                """, assetId);
        if (rows.stream().anyMatch(row -> {
            String path = (String) row.get("json_path");
            return path == null || path.isBlank();
        })) {
            throw new ApiException(ErrorCode.MEDIA_IN_USE,
                    "A legacy media reference has no JSON path and cannot be cleaned safely.");
        }
        Map<UUID, List<String>> pointersByEntry = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            UUID entryId = (UUID) row.get("entry_id");
            pointersByEntry.computeIfAbsent(entryId, ignored -> new ArrayList<>())
                    .add((String) row.get("json_path"));
        }
        int cleaned = 0;
        for (UUID entryId : pointersByEntry.keySet().stream()
                .sorted(Comparator.naturalOrder()).toList()) {
            Entry entry = entries.findForUpdate(entryId).orElse(null);
            if (entry == null) {
                continue;
            }
            JsonNode data = entry.getData();
            if (!(data instanceof ObjectNode root)) {
                continue;
            }
            ObjectNode copy = root.deepCopy();
            // Remove higher array indexes first so removing one item does not shift
            // the pointer of another reference to the same asset.
            pointersByEntry.get(entryId).stream()
                    .sorted(this::pointerOrder)
                    .forEach(pointer -> removePointer(copy, pointer));
            EntrySchemaSpec schema = schemas.requireEntrySchema(entry.getContentTypeId());
            entry.replaceContent(entry.getTitle(), entry.getSlug(), copy, null);
            entries.saveAndFlush(entry);
            relationRows.replaceMediaRefs(entryId, extractMediaRefs(schema, copy,
                    schemas.componentSchemas()));
            cleaned++;
        }
        jdbc.update("delete from entry_media_refs where asset_id = ?", assetId);
        return cleaned;
    }

    private int pointerOrder(String left, String right) {
        String[] a = left.split("/");
        String[] b = right.split("/");
        int length = Math.min(a.length, b.length);
        for (int i = 0; i < length; i++) {
            boolean aNumber = a[i].matches("\\d+");
            boolean bNumber = b[i].matches("\\d+");
            if (aNumber && bNumber) {
                int compared = Integer.compare(Integer.parseInt(b[i]), Integer.parseInt(a[i]));
                if (compared != 0) {
                    return compared;
                }
            } else {
                int compared = a[i].compareTo(b[i]);
                if (compared != 0) {
                    return compared;
                }
            }
        }
        return Integer.compare(b.length, a.length);
    }

    private void removePointer(ObjectNode root, String pointer) {
        String[] parts = pointer.split("/");
        if (parts.length < 2) {
            return;
        }
        JsonNode parent = root;
        for (int i = 1; i < parts.length - 1; i++) {
            String segment = unescape(parts[i]);
            if (parent instanceof ObjectNode object) {
                parent = object.get(segment);
            } else if (parent instanceof ArrayNode array && segment.matches("\\d+")) {
                int index = Integer.parseInt(segment);
                parent = index < array.size() ? array.get(index) : null;
            } else {
                return;
            }
            if (parent == null) {
                return;
            }
        }
        String last = unescape(parts[parts.length - 1]);
        if (parent instanceof ObjectNode object) {
            object.remove(last);
        } else if (parent instanceof ArrayNode array && last.matches("\\d+")) {
            int index = Integer.parseInt(last);
            if (index < array.size()) {
                array.remove(index);
            }
        }
    }

    private List<MediaReference> extractMediaRefs(EntrySchemaSpec schema, JsonNode data,
                                                   Map<String, EntrySchemaSpec> components) {
        List<MediaReference> refs = new ArrayList<>();
        if (data != null && data.isObject()) {
            collect(schema.fields(), (ObjectNode) data, "", refs, components, 0);
        }
        return refs;
    }

    private void collect(List<EntryFieldSpec> fields, ObjectNode values, String base,
                         List<MediaReference> refs, Map<String, EntrySchemaSpec> components,
                         int depth) {
        if (depth > 5) {
            return;
        }
        for (EntryFieldSpec field : fields) {
            JsonNode value = values.get(field.key());
            if (value == null || value.isNull()) {
                continue;
            }
            String path = base + "/" + escape(field.key());
            if ("Media".equals(field.type())) {
                collectMedia(field, value, path, refs, field.multiple());
            } else if ("Multiple Media".equals(field.type())) {
                collectMedia(field, value, path, refs, true);
            } else if ("Component".equals(field.type()) && value.isObject()
                    && field.component() != null) {
                EntrySchemaSpec component = components.get(field.component());
                if (component != null) {
                    collect(component.fields(), (ObjectNode) value, path, refs, components, depth + 1);
                }
            } else if ("Dynamic Zone".equals(field.type()) && value.isArray()) {
                for (int i = 0; i < value.size(); i++) {
                    JsonNode block = value.get(i);
                    if (!block.isObject()) {
                        continue;
                    }
                    JsonNode componentNode = block.get("component");
                    JsonNode blockFields = block.get("fields");
                    if (componentNode == null || !componentNode.isTextual()
                            || !(blockFields instanceof ObjectNode object)) {
                        continue;
                    }
                    EntrySchemaSpec component = components.get(componentNode.textValue());
                    if (component != null) {
                        collect(component.fields(), object, path + "/" + i + "/fields",
                                refs, components, depth + 1);
                    }
                }
            }
        }
    }

    private void collectMedia(EntryFieldSpec field, JsonNode value, String path,
                              List<MediaReference> refs, boolean many) {
        if (many) {
            if (!value.isArray()) {
                return;
            }
            for (int i = 0; i < value.size(); i++) {
                addMedia(field, value.get(i), path + "/" + i, i, refs);
            }
        } else {
            addMedia(field, value, path, 0, refs);
        }
    }

    private void addMedia(EntryFieldSpec field, JsonNode value, String path, int index,
                          List<MediaReference> refs) {
        if (value == null || !value.isObject()) {
            return;
        }
        JsonNode id = value.get("id");
        if (id == null || !id.isTextual()) {
            return;
        }
        try {
            refs.add(new MediaReference(field.key(), UUID.fromString(id.textValue()), index, path));
        } catch (IllegalArgumentException ignored) {
            // Validation already rejected malformed ids; cleanup only follows valid rows.
        }
    }

    private String escape(String value) {
        return value.replace("~", "~0").replace("/", "~1");
    }

    private String unescape(String value) {
        return value.replace("~1", "/").replace("~0", "~");
    }
}
