package com.cms.delivery.repository;

import com.cms.entry.dto.EntryFilterClause;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Read-only delivery SQL. Every entry query selects {@code published_data}; there is no
 * column projection or fallback path to {@code entries.data} in this module. Filter
 * identifiers are schema keys and sort identifiers are a server-side allowlist; all
 * values remain bound parameters.
 */
@Repository
public class DeliveryRepository {

    private final JdbcTemplate jdbc;

    public DeliveryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<PublicType> types() {
        List<PublicTypeRow> rows = jdbc.query("""
                select id, uid, api_id, name, description, kind, title_field,
                       public_api_enabled, active
                  from content_types
                 where active
                 order by name asc, uid asc
                """, (rs, rowNum) -> new PublicTypeRow(
                rs.getObject("id", UUID.class),
                rs.getString("uid"),
                rs.getString("api_id"),
                rs.getString("name"),
                rs.getString("description"),
                rs.getString("kind"),
                rs.getString("title_field"),
                rs.getBoolean("public_api_enabled")));

        Map<UUID, List<PublicField>> fields = new LinkedHashMap<>();
        jdbc.query("""
                select content_type_id, key, name, type, required, localized, help, options::text,
                       target_uid, cardinality, min_value, max_value, min_length, max_length,
                       precision, multiple, component_uid, component_uids::text, media_types::text,
                       public_read
                  from content_type_fields
                 order by content_type_id, position asc
                """, rs -> {
            UUID typeId = rs.getObject("content_type_id", UUID.class);
            fields.computeIfAbsent(typeId, ignored -> new ArrayList<>()).add(new PublicField(
                    rs.getString("key"),
                    rs.getString("name"),
                    rs.getString("type"),
                    rs.getBoolean("required"),
                    rs.getBoolean("localized"),
                    rs.getString("help"),
                    strings(rs.getString("options")),
                    rs.getString("target_uid"),
                    rs.getString("cardinality"),
                    rs.getBigDecimal("min_value"),
                    rs.getBigDecimal("max_value"),
                    (Integer) rs.getObject("min_length"),
                    (Integer) rs.getObject("max_length"),
                    (Integer) rs.getObject("precision"),
                    rs.getBoolean("multiple"),
                    rs.getString("component_uid"),
                    strings(rs.getString("component_uids")),
                    strings(rs.getString("media_types")),
                    rs.getBoolean("public_read")));
        });

        List<PublicType> result = new ArrayList<>();
        for (PublicTypeRow row : rows) {
            result.add(new PublicType(row.id(), row.uid(), row.apiId(), row.name(),
                    row.description(), row.kind(), row.titleField(), row.publicApiEnabled(),
                    List.copyOf(fields.getOrDefault(row.id(), List.of()))));
        }
        return result;
    }

    public long count(UUID typeId, String locale, List<EntryFilterClause> filters) {
        List<Object> params = new ArrayList<>();
        String where = where(typeId, locale, filters, params);
        Long value = jdbc.queryForObject("""
                select count(*) from entries e
                 where e.status = 'PUBLISHED' and e.published_data is not null
                """ + where, Long.class, params.toArray());
        return value == null ? 0 : value;
    }

    public List<PublishedRow> page(UUID typeId, String locale, List<EntryFilterClause> filters,
                                   Pageable pageable) {
        List<Object> params = new ArrayList<>();
        String where = where(typeId, locale, filters, params);
        params.add(pageable.getPageSize());
        params.add(pageable.getOffset());
        return jdbc.query("""
                select e.id, ct.uid as type_uid, e.locale, e.slug, e.published_at,
                       e.published_revision, e.published_data::text as published_json
                  from entries e join content_types ct on ct.id = e.content_type_id
                 where e.status = 'PUBLISHED' and e.published_data is not null
                """ + where + order(pageable.getSort()) + " limit ? offset ?",
                this::mapPublished, params.toArray());
    }

    public Optional<PublishedRow> findBySlug(UUID typeId, String locale, String slug) {
        return jdbc.query("""
                select e.id, ct.uid as type_uid, e.locale, e.slug, e.published_at,
                       e.published_revision, e.published_data::text as published_json
                  from entries e join content_types ct on ct.id = e.content_type_id
                 where ct.id = ? and e.status = 'PUBLISHED' and e.published_data is not null
                   and e.locale = ? and e.slug = ?
                 limit 1
                """, this::mapPublished, typeId, locale, slug).stream().findFirst();
    }

    public Optional<PublishedRow> findSingle(UUID typeId, String locale) {
        return jdbc.query("""
                select e.id, ct.uid as type_uid, e.locale, e.slug, e.published_at,
                       e.published_revision, e.published_data::text as published_json
                  from entries e join content_types ct on ct.id = e.content_type_id
                 where ct.id = ? and e.status = 'PUBLISHED' and e.published_data is not null
                   and e.locale = ?
                 order by e.published_at desc, e.id asc
                 limit 1
                """, this::mapPublished, typeId, locale).stream().findFirst();
    }

    public Optional<PublishedRow> findPublishedById(UUID id, String locale) {
        return jdbc.query("""
                select e.id, ct.uid as type_uid, e.locale, e.slug, e.published_at,
                       e.published_revision, e.published_data::text as published_json
                  from entries e join content_types ct on ct.id = e.content_type_id
                 where e.id = ? and e.status = 'PUBLISHED' and e.published_data is not null
                   and ct.active and ct.public_api_enabled and e.locale = ?
                 limit 1
                """, this::mapPublished, id, locale).stream().findFirst();
    }

    public Optional<MediaRow> publicMedia(UUID id) {
        return jdbc.query("""
                select id, relative_path, width, height, alt
                  from media_assets
                 where id = ? and deleted_at is null and visibility = 'PUBLIC'
                   and relative_path like 'public/%'
                """, (rs, rowNum) -> new MediaRow(
                rs.getObject("id", UUID.class), rs.getString("relative_path"),
                (Integer) rs.getObject("width"), (Integer) rs.getObject("height"),
                rs.getString("alt")), id).stream().findFirst();
    }

    public List<MediaRow> publicMedia(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        return jdbc.query("""
                select id, relative_path, width, height, alt
                  from media_assets
                 where id in (""" + placeholders + """
                ) and deleted_at is null and visibility = 'PUBLIC'
                   and relative_path like 'public/%'
                """, (rs, rowNum) -> new MediaRow(
                rs.getObject("id", UUID.class), rs.getString("relative_path"),
                (Integer) rs.getObject("width"), (Integer) rs.getObject("height"),
                rs.getString("alt")), ids.toArray());
    }

    private String where(UUID typeId, String locale, List<EntryFilterClause> filters,
                         List<Object> params) {
        List<String> terms = new ArrayList<>();
        terms.add("e.content_type_id = ?");
        terms.add("e.locale = ?");
        params.add(typeId);
        params.add(locale);
        for (EntryFilterClause filter : filters) {
            appendFilter(filter, terms, params);
        }
        return " and " + String.join(" and ", terms);
    }

    private void appendFilter(EntryFilterClause filter, List<String> terms, List<Object> params) {
        String key = filter.fieldKey();
        List<String> values = filter.values();
        String value = values.isEmpty() ? "" : values.getFirst();
        switch (filter.operator()) {
            case EQ -> {
                terms.add("(coalesce(e.published_data ->> ?, '') = ? "
                        + "or e.published_data -> ? @> jsonb_build_array(?))");
                params.add(key);
                params.add(value);
                params.add(key);
                params.add(value);
            }
            case NE -> {
                terms.add("not (coalesce(e.published_data ->> ?, '') = ? "
                        + "or e.published_data -> ? @> jsonb_build_array(?))");
                params.add(key);
                params.add(value);
                params.add(key);
                params.add(value);
            }
            case IN -> {
                List<String> alternatives = new ArrayList<>();
                alternatives.add("e.published_data ->> ? in ("
                        + String.join(",", Collections.nCopies(values.size(), "?")) + ")");
                params.add(key);
                params.addAll(values);
                for (String ignored : values) {
                    alternatives.add("e.published_data -> ? @> jsonb_build_array(?)");
                    params.add(key);
                    params.add(ignored);
                }
                terms.add("(" + String.join(" or ", alternatives) + ")");
            }
            case CONTAINS -> {
                terms.add("e.published_data ->> ? ilike ?");
                params.add(key);
                params.add("%" + value + "%");
            }
            case GT, GTE, LT, LTE -> {
                terms.add("case when jsonb_typeof(e.published_data -> ?) = 'number' "
                        + "then (e.published_data ->> ?)::numeric end " + operator(filter.operator()) + " ?");
                params.add(key);
                params.add(key);
                params.add(new BigDecimal(value));
            }
            case EXISTS -> {
                terms.add("jsonb_exists(e.published_data, ?) = ?");
                params.add(key);
                params.add(Boolean.parseBoolean(value));
            }
        }
    }

    private String operator(EntryFilterClause.Operator operator) {
        return switch (operator) {
            case GT -> ">";
            case GTE -> ">=";
            case LT -> "<";
            case LTE -> "<=";
            default -> throw new IllegalStateException("Not a comparison operator: " + operator);
        };
    }

    private String order(Sort sort) {
        if (sort == null || sort.isUnsorted()) {
            return " order by e.published_at desc, e.id asc";
        }
        List<String> terms = new ArrayList<>();
        for (Sort.Order item : sort) {
            String column = switch (item.getProperty()) {
                case "publishedAt" -> "e.published_at";
                case "title" -> "e.title";
                case "slug" -> "e.slug";
                case "id" -> "e.id";
                default -> throw new IllegalStateException("Unsafe public sort column: "
                        + item.getProperty());
            };
            terms.add(column + " " + item.getDirection().name().toLowerCase(java.util.Locale.ROOT));
        }
        if (sort.stream().noneMatch(item -> item.getProperty().equals("id"))) {
            terms.add("e.id asc");
        }
        return " order by " + String.join(", ", terms);
    }

    private PublishedRow mapPublished(ResultSet rs, int rowNum) throws SQLException {
        return new PublishedRow(
                rs.getObject("id", UUID.class),
                rs.getString("type_uid"),
                rs.getString("locale"),
                rs.getString("slug"),
                rs.getTimestamp("published_at") == null ? null : rs.getTimestamp("published_at").toInstant(),
                (Integer) rs.getObject("published_revision"),
                rs.getString("published_json"));
    }

    private List<String> strings(String json) {
        if (json == null || json.isBlank() || "null".equals(json)) {
            return List.of();
        }
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().readValue(json,
                    new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {
                    });
        } catch (Exception ex) {
            return List.of();
        }
    }

    public record PublicType(UUID id, String uid, String apiId, String name, String description,
                             String kind, String titleField, boolean publicApiEnabled,
                             List<PublicField> fields) {
    }

    public record PublicField(String key, String name, String type, boolean required,
                              boolean localized, String help, List<String> options,
                              String target, String cardinality, BigDecimal min, BigDecimal max,
                              Integer minLength, Integer maxLength, Integer precision,
                              boolean multiple, String component, List<String> components,
                              List<String> mediaTypes, boolean publicRead) {
    }

    public record PublishedRow(UUID id, String typeUid, String locale, String slug,
                               java.time.Instant publishedAt, Integer publishedRevision,
                               String publishedJson) {
    }

    public record MediaRow(UUID id, String relativePath, Integer width, Integer height, String alt) {
    }

    private record PublicTypeRow(UUID id, String uid, String apiId, String name, String description,
                                 String kind, String titleField, boolean publicApiEnabled) {
    }
}
