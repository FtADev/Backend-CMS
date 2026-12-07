package com.cms.apiclient.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** API-client rows. Only the hash of the secret is ever read or written. */
@Repository
public class ApiClientRepository {

    private static final String COLUMNS = """
            id, name, description, public_id, secret_hash, token_prefix, scopes, status,
            expires_at, last_used_at, revoked_at, created_at, updated_at
            """;

    private final JdbcTemplate jdbc;

    public ApiClientRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Row> findAll() {
        return jdbc.query("select " + COLUMNS + " from api_clients order by created_at desc, id",
                this::map);
    }

    public Optional<Row> findById(UUID id) {
        return jdbc.query("select " + COLUMNS + " from api_clients where id = ?", this::map, id)
                .stream().findFirst();
    }

    public Optional<Row> findForUpdate(UUID id) {
        return jdbc.query("select " + COLUMNS + " from api_clients where id = ? for update",
                this::map, id).stream().findFirst();
    }

    public Optional<Row> findByPublicId(String publicId) {
        return jdbc.query("select " + COLUMNS + " from api_clients where public_id = ?",
                this::map, publicId).stream().findFirst();
    }

    public void insert(Row row, UUID createdBy) {
        jdbc.update("""
                        insert into api_clients (id, name, description, public_id, secret_hash,
                                                 token_prefix, scopes, status, expires_at, created_by)
                        values (?, ?, ?, ?, ?, ?, ?::text[], 'ACTIVE', ?, ?)
                        """,
                row.id(), row.name(), row.description(), row.publicId(), row.secretHash(),
                row.tokenPrefix(), arrayLiteral(row.scopes()), timestamp(row.expiresAt()), createdBy);
    }

    public int update(UUID id, String name, String description, List<String> scopes,
                      String status, Instant expiresAt) {
        return jdbc.update("""
                        update api_clients
                           set name = ?, description = ?, scopes = ?::text[], status = ?,
                               expires_at = ?, updated_at = now()
                         where id = ?
                        """,
                name, description, arrayLiteral(scopes), status, timestamp(expiresAt), id);
    }

    public int rotate(UUID id, String secretHash, String tokenPrefix) {
        return jdbc.update("""
                        update api_clients
                           set secret_hash = ?, token_prefix = ?, updated_at = now()
                         where id = ?
                        """, secretHash, tokenPrefix, id);
    }

    public int revoke(UUID id) {
        return jdbc.update("""
                        update api_clients
                           set status = 'REVOKED', revoked_at = now(), updated_at = now()
                         where id = ? and status <> 'REVOKED'
                        """, id);
    }

    /** Throttled write: at most one update per client per 60 seconds. */
    public void touchLastUsed(UUID id) {
        jdbc.update("""
                        update api_clients
                           set last_used_at = now()
                         where id = ?
                           and (last_used_at is null or last_used_at < now() - interval '60 seconds')
                        """, id);
    }

    private String[] scopesOf(ResultSet rs) throws SQLException {
        Array array = rs.getArray("scopes");
        if (array == null) {
            return new String[0];
        }
        return Arrays.stream((Object[]) array.getArray()).map(Object::toString).toArray(String[]::new);
    }

    private Row map(ResultSet rs, int index) throws SQLException {
        return new Row(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getString("description"),
                rs.getString("public_id"),
                rs.getString("secret_hash").trim(),
                rs.getString("token_prefix"),
                List.of(scopesOf(rs)),
                rs.getString("status"),
                rs.getTimestamp("expires_at") == null ? null : rs.getTimestamp("expires_at").toInstant(),
                rs.getTimestamp("last_used_at") == null ? null : rs.getTimestamp("last_used_at").toInstant(),
                rs.getTimestamp("revoked_at") == null ? null : rs.getTimestamp("revoked_at").toInstant(),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    /**
     * A text[] literal, sent as a bound string and cast in SQL. This avoids handing a
     * connection-bound {@code java.sql.Array} to a different pooled connection.
     */
    private static Timestamp timestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    static String arrayLiteral(List<String> values) {
        return "{" + values.stream()
                .map(value -> "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"")
                .collect(java.util.stream.Collectors.joining(",")) + "}";
    }

    public record Row(UUID id, String name, String description, String publicId, String secretHash,
                      String tokenPrefix, List<String> scopes, String status, Instant expiresAt,
                      Instant lastUsedAt, Instant revokedAt, Instant createdAt, Instant updatedAt) {
    }
}
