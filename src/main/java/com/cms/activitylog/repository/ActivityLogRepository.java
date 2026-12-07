package com.cms.activitylog.repository;

import com.cms.common.web.Pagination;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Append-only rows; the only write is an insert and the only deletion is retention. */
@Repository
public class ActivityLogRepository {

    private final JdbcTemplate jdbc;

    public ActivityLogRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(Row row) {
        jdbc.update("""
                        insert into activity_logs
                            (actor_user_id, actor_api_client_id, actor_label, action, entity_type,
                             entity_id, summary, metadata, ip_hash, request_id)
                        values (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?)
                        """,
                row.actorUserId(), row.actorApiClientId(), row.actorLabel(), row.action(),
                row.entityType(), row.entityId(), row.summary(), row.metadataJson(),
                row.ipHash(), row.requestId());
    }

    public List<Row> find(Filter filter, Pageable pageable) {
        List<Object> args = new ArrayList<>();
        String where = where(filter, args);
        args.add(pageable.getPageSize());
        args.add(pageable.getOffset());
        String direction = pageable.getSort().getOrderFor("createdAt") != null
                && pageable.getSort().getOrderFor("createdAt").isAscending() ? "asc" : "desc";
        return jdbc.query("""
                select id, actor_user_id, actor_api_client_id, actor_label, action, entity_type,
                       entity_id, summary, metadata::text, ip_hash, request_id, created_at
                  from activity_logs
                """ + where + " order by created_at " + direction + ", id " + direction
                        + " limit ? offset ?",
                this::map, args.toArray());
    }

    public long count(Filter filter) {
        List<Object> args = new ArrayList<>();
        String where = where(filter, args);
        Long count = jdbc.queryForObject("select count(*) from activity_logs" + where,
                Long.class, args.toArray());
        return count == null ? 0 : count;
    }

    public Optional<Row> findById(UUID id) {
        return jdbc.query("""
                select id, actor_user_id, actor_api_client_id, actor_label, action, entity_type,
                       entity_id, summary, metadata::text, ip_hash, request_id, created_at
                  from activity_logs where id = ?
                """, this::map, id).stream().findFirst();
    }

    public int pruneOlderThan(Instant cutoff) {
        return jdbc.update("delete from activity_logs where created_at < ?", Timestamp.from(cutoff));
    }

    private String where(Filter filter, List<Object> args) {
        StringBuilder where = new StringBuilder(" where 1 = 1");
        if (filter.actorId() != null) {
            where.append(" and (actor_user_id = ? or actor_api_client_id = ?)");
            args.add(filter.actorId());
            args.add(filter.actorId());
        }
        if (filter.action() != null) {
            where.append(" and action = ?");
            args.add(filter.action());
        }
        if (filter.entityType() != null) {
            where.append(" and entity_type = ?");
            args.add(filter.entityType());
        }
        if (filter.entityId() != null) {
            where.append(" and entity_id = ?");
            args.add(filter.entityId());
        }
        if (filter.from() != null) {
            where.append(" and created_at >= ?");
            args.add(Timestamp.from(filter.from()));
        }
        if (filter.to() != null) {
            where.append(" and created_at <= ?");
            args.add(Timestamp.from(filter.to()));
        }
        return where.toString();
    }

    private Row map(ResultSet rs, int index) throws SQLException {
        return new Row(
                rs.getObject("id", UUID.class),
                rs.getObject("actor_user_id", UUID.class),
                rs.getObject("actor_api_client_id", UUID.class),
                rs.getString("actor_label"),
                rs.getString("action"),
                rs.getString("entity_type"),
                rs.getString("entity_id"),
                rs.getString("summary"),
                rs.getString("metadata"),
                rs.getString("ip_hash"),
                rs.getString("request_id"),
                rs.getTimestamp("created_at").toInstant());
    }

    public record Row(UUID id, UUID actorUserId, UUID actorApiClientId, String actorLabel,
                      String action, String entityType, String entityId, String summary,
                      String metadataJson, String ipHash, String requestId, Instant createdAt) {
    }

    public record Filter(UUID actorId, String action, String entityType, String entityId,
                         Instant from, Instant to) {
    }

    /** Only {@code createdAt} may be sorted; the service rejects anything else. */
    public static final Map<String, String> SORT_FIELDS = Map.of("createdAt", "createdAt");

    public static Pageable pageable(int page, int size, String sort) {
        return Pagination.pageable(page, size, sort, SORT_FIELDS);
    }
}
