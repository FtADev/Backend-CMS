package com.cms.entry.repository;

import com.cms.entry.dto.EntryFilterClause;
import com.cms.entry.dto.EntryListQuery;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Admin entry search. Every identifier comes from the server-side sort allowlist or the
 * content type's field keys; every value is a bound parameter. JSONB numeric comparisons
 * use a CASE guard so a non-numeric stored value cannot abort the query.
 */
@Repository
public class EntryQueryRepository {

    private static final Pattern SAFE_COLUMN = Pattern.compile("^[a-z][a-z0-9_]*$");

    private final JdbcTemplate jdbc;

    public EntryQueryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public EntryPage find(EntryListQuery query, Pageable pageable) {
        List<String> where = new ArrayList<>();
        List<Object> params = new ArrayList<>();

        if (query.type() != null && !query.type().isBlank()) {
            where.add("ct.uid = ?");
            params.add(query.type());
        }
        if (query.locale() != null && !query.locale().isBlank()) {
            where.add("e.locale = ?");
            params.add(query.locale());
        }
        if (query.status() != null && !query.status().isBlank()) {
            where.add("e.status = ?");
            params.add(query.status());
        }
        if (query.authorId() != null) {
            where.add("e.author_id = ?");
            params.add(query.authorId());
        }
        if (query.slug() != null && !query.slug().isBlank()) {
            where.add("e.slug = ?");
            params.add(query.slug());
        }
        if (query.search() != null && !query.search().isBlank()) {
            where.add("(e.title ilike ? or coalesce(e.slug, '') ilike ?)");
            String term = "%" + query.search().trim() + "%";
            params.add(term);
            params.add(term);
        }
        for (EntryFilterClause filter : query.filters()) {
            appendFilter(filter, where, params);
        }

        String from = " from entries e join content_types ct on ct.id = e.content_type_id";
        String whereSql = where.isEmpty() ? "" : " where " + String.join(" and ", where);

        Long total = jdbc.queryForObject("select count(*)" + from + whereSql,
                Long.class, params.toArray());
        long totalElements = total == null ? 0 : total;

        List<Object> pageParams = new ArrayList<>(params);
        String orderSql = order(pageable.getSort());
        pageParams.add(pageable.getPageSize());
        pageParams.add(pageable.getOffset());

        List<EntryRow> rows = jdbc.query(
                "select e.id, ct.uid as type_uid" + from + whereSql + orderSql
                        + " limit ? offset ?",
                (rs, rowNum) -> new EntryRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("type_uid")),
                pageParams.toArray());
        return new EntryPage(rows, totalElements);
    }

    private void appendFilter(EntryFilterClause filter, List<String> where, List<Object> params) {
        String key = filter.fieldKey();
        List<String> values = filter.values();
        String value = values.isEmpty() ? "" : values.getFirst();
        switch (filter.operator()) {
            case EQ -> {
                // Match scalar values and membership in an array-valued field.
                where.add("(coalesce(e.data ->> ?, '') = ? or e.data -> ? @> jsonb_build_array(?))");
                params.add(key);
                params.add(value);
                params.add(key);
                params.add(value);
            }
            case NE -> {
                where.add("not (coalesce(e.data ->> ?, '') = ? or e.data -> ? @> jsonb_build_array(?))");
                params.add(key);
                params.add(value);
                params.add(key);
                params.add(value);
            }
            case IN -> {
                List<String> terms = new ArrayList<>();
                terms.add("e.data ->> ? in ("
                        + String.join(",", Collections.nCopies(values.size(), "?")) + ")");
                params.add(key);
                params.addAll(values);
                for (String ignored : values) {
                    terms.add("e.data -> ? @> jsonb_build_array(?)");
                    params.add(key);
                    params.add(ignored);
                }
                where.add("(" + String.join(" or ", terms) + ")");
            }
            case CONTAINS -> {
                where.add("e.data ->> ? ilike ?");
                params.add(key);
                params.add("%" + value + "%");
            }
            case GT, GTE, LT, LTE -> {
                where.add("case when jsonb_typeof(e.data -> ?) = 'number' then (e.data ->> ?)::numeric end "
                        + operator(filter.operator()) + " ?");
                params.add(key);
                params.add(key);
                params.add(new BigDecimal(value));
            }
            case EXISTS -> {
                where.add("jsonb_exists(e.data, ?) = ?");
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
        StringBuilder sql = new StringBuilder(" order by ");
        boolean hasId = false;
        List<String> terms = new ArrayList<>();
        for (Sort.Order order : sort) {
            String property = order.getProperty();
            if (!SAFE_COLUMN.matcher(property).matches()) {
                throw new IllegalStateException("Unsafe sort column: " + property);
            }
            hasId = hasId || "id".equals(property);
            terms.add("e." + property + " " + order.getDirection().name().toLowerCase(Locale.ROOT));
        }
        if (terms.isEmpty()) {
            terms.add("e.updated_at desc");
        }
        if (!hasId) {
            terms.add("e.id asc");
        }
        sql.append(String.join(", ", terms));
        return sql.toString();
    }

    public record EntryPage(List<EntryRow> rows, long totalElements) {
    }

    public record EntryRow(UUID id, String typeUid) {
    }
}
