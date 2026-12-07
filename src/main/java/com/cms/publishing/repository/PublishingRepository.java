package com.cms.publishing.repository;

import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.entry.domain.EntryStatus;
import com.cms.publishing.dto.PublishingEntryView;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Publishing writes are deliberately SQL-shaped: a row lock plus conditional updates
 * gives the same guarantee to the manual endpoint and every scheduler tick. No query
 * here ever writes entries.data except when copying it into a publication snapshot.
 */
@Repository
public class PublishingRepository {

    private static final String SELECT = """
            select e.id, e.content_type_id, ct.uid as type_uid, ct.version as schema_version,
                   e.locale, e.slug, e.title, e.status,
                   e.data::text as data_json, e.published_data::text as published_json,
                   e.published_at, e.scheduled_at, e.published_revision, e.review_reason,
                   e.author_id, e.version, e.created_at, e.updated_at
              from entries e
              join content_types ct on ct.id = e.content_type_id
            """;

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public PublishingRepository(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public Optional<Row> findForUpdate(UUID id) {
        return jdbc.query(SELECT + " where e.id = ? for update of e", this::map, id)
                .stream().findFirst();
    }

    public Optional<Row> findById(UUID id) {
        return jdbc.query(SELECT + " where e.id = ?", this::map, id)
                .stream().findFirst();
    }

    public List<UUID> dueIds(Instant now, int limit) {
        return jdbc.queryForList("""
                select id from entries
                 where status = 'SCHEDULED' and scheduled_at <= ?
                 order by scheduled_at asc, id asc
                 limit ?
                """, UUID.class, java.sql.Timestamp.from(now), limit);
    }

    public int maxRevision(UUID entryId) {
        Integer value = jdbc.queryForObject(
                "select coalesce(max(version), 0) from entry_versions where entry_id = ?",
                Integer.class, entryId);
        return value == null ? 0 : value;
    }

    public int appendRevision(UUID entryId, int schemaVersion, JsonNode data, UUID actorId,
                              String note) {
        int version = maxRevision(entryId) + 1;
        jdbc.update("""
                insert into entry_versions
                    (entry_id, version, schema_version, data, status, published, created_by, note)
                values (?, ?, ?, ?::jsonb, 'PUBLISHED', true, ?, ?)
                """, entryId, version, schemaVersion, json(data), actorId, note);
        return version;
    }

    public int updateState(UUID id, EntryStatus status, Instant scheduledAt, String reviewReason,
                           UUID actorId, long expectedVersion) {
        return jdbc.update("""
                update entries
                   set status = ?, scheduled_at = ?, review_reason = ?, updated_by = ?,
                       updated_at = now(), version = version + 1
                 where id = ? and version = ?
                """, status.name(), timestamp(scheduledAt), reviewReason, actorId,
                id, expectedVersion);
    }

    public int updatePublished(UUID id, JsonNode publishedData, Instant publishedAt,
                               int publishedRevision, UUID actorId, long expectedVersion) {
        return jdbc.update("""
                update entries
                   set status = 'PUBLISHED', published_data = ?::jsonb, published_at = ?,
                       published_revision = ?, scheduled_at = null, review_reason = null,
                       updated_by = ?, updated_at = now(), version = version + 1
                 where id = ? and version = ?
                """, json(publishedData), timestamp(publishedAt), publishedRevision, actorId,
                id, expectedVersion);
    }

    public void pruneDraftRevisions(UUID entryId, int cutoff) {
        jdbc.update("""
                delete from entry_versions
                 where entry_id = ? and version <= ? and published = false
                """, entryId, cutoff);
    }

    public long count(String status) {
        Long value = jdbc.queryForObject("select count(*) from entries where status = ?",
                Long.class, status);
        return value == null ? 0 : value;
    }

    public List<Row> page(String status, int offset, int limit) {
        String order = "IN_REVIEW".equals(status)
                ? " order by e.updated_at asc, e.id asc"
                : " order by e.scheduled_at asc, e.id asc";
        return jdbc.query(SELECT + " where e.status = ?" + order + " limit ? offset ?",
                this::map, status, limit, offset);
    }

    private Row map(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        try {
            JsonNode data = read(rs.getString("data_json"));
            JsonNode published = read(rs.getString("published_json"));
            return new Row(
                    rs.getObject("id", UUID.class),
                    rs.getObject("content_type_id", UUID.class),
                    rs.getString("type_uid"),
                    rs.getInt("schema_version"),
                    rs.getString("locale"),
                    rs.getString("slug"),
                    rs.getString("title"),
                    EntryStatus.valueOf(rs.getString("status")),
                    data,
                    published,
                    instant(rs, "published_at"),
                    instant(rs, "scheduled_at"),
                    (Integer) rs.getObject("published_revision"),
                    rs.getString("review_reason"),
                    rs.getObject("author_id", UUID.class),
                    rs.getLong("version"),
                    instant(rs, "created_at"),
                    instant(rs, "updated_at"));
        } catch (JsonProcessingException ex) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR,
                    "Stored entry JSON could not be read.", null, ex);
        }
    }

    public PublishingEntryView view(Row row) {
        return new PublishingEntryView(row.id(), row.typeUid(), row.title(),
                row.status().wireValue(), row.locale(), row.authorId(), row.createdAt(),
                row.updatedAt(), row.publishedAt(), row.scheduledAt(), row.publishedRevision(),
                row.reviewReason(), row.version());
    }

    private JsonNode read(String value) throws JsonProcessingException {
        return value == null ? null : objectMapper.readTree(value);
    }

    private String json(JsonNode value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR,
                    "Entry JSON could not be serialized.", null, ex);
        }
    }

    private static java.sql.Timestamp timestamp(Instant instant) {
        return instant == null ? null : java.sql.Timestamp.from(instant);
    }

    private static Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        java.sql.Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    public record Row(
            UUID id,
            UUID contentTypeId,
            String typeUid,
            int schemaVersion,
            String locale,
            String slug,
            String title,
            EntryStatus status,
            JsonNode data,
            JsonNode publishedData,
            Instant publishedAt,
            Instant scheduledAt,
            Integer publishedRevision,
            String reviewReason,
            UUID authorId,
            long version,
            Instant createdAt,
            Instant updatedAt) {
    }
}
