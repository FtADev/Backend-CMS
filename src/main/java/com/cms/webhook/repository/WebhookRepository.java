package com.cms.webhook.repository;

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

/** Endpoint configuration and the durable delivery queue. */
@Repository
public class WebhookRepository {

    private final JdbcTemplate jdbc;

    public WebhookRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ endpoints

    public List<EndpointRow> findAll() {
        return jdbc.query("""
                select id, name, url, secret_ciphertext, secret_prefix, events, enabled,
                       last_success_at, last_failure_at, consecutive_failures, created_at, updated_at
                  from webhook_endpoints order by created_at desc, id
                """, this::mapEndpoint);
    }

    public Optional<EndpointRow> findById(UUID id) {
        return jdbc.query("""
                select id, name, url, secret_ciphertext, secret_prefix, events, enabled,
                       last_success_at, last_failure_at, consecutive_failures, created_at, updated_at
                  from webhook_endpoints where id = ?
                """, this::mapEndpoint, id).stream().findFirst();
    }

    public Optional<EndpointRow> findForUpdate(UUID id) {
        return jdbc.query("""
                select id, name, url, secret_ciphertext, secret_prefix, events, enabled,
                       last_success_at, last_failure_at, consecutive_failures, created_at, updated_at
                  from webhook_endpoints where id = ? for update
                """, this::mapEndpoint, id).stream().findFirst();
    }

    public List<UUID> findEnabledForEvent(String event) {
        return jdbc.query("""
                select id from webhook_endpoints where enabled and ? = any(events)
                """, (rs, index) -> rs.getObject("id", UUID.class), event);
    }

    public void insert(UUID id, String name, String url, byte[] secretCiphertext,
                       String secretPrefix, List<String> events, boolean enabled, UUID createdBy) {
        jdbc.update("""
                        insert into webhook_endpoints
                            (id, name, url, secret_ciphertext, secret_prefix, events, enabled, created_by)
                        values (?, ?, ?, ?, ?, ?::text[], ?, ?)
                        """, id, name, url, secretCiphertext, secretPrefix, arrayLiteral(events),
                enabled, createdBy);
    }

    public int update(UUID id, String name, String url, List<String> events, boolean enabled) {
        return jdbc.update("""
                        update webhook_endpoints
                           set name = ?, url = ?, events = ?::text[], enabled = ?, updated_at = now()
                         where id = ?
                        """, name, url, arrayLiteral(events), enabled, id);
    }

    public int rotateSecret(UUID id, byte[] secretCiphertext, String secretPrefix) {
        return jdbc.update("""
                        update webhook_endpoints
                           set secret_ciphertext = ?, secret_prefix = ?, updated_at = now()
                         where id = ?
                        """, secretCiphertext, secretPrefix, id);
    }

    public int delete(UUID id) {
        return jdbc.update("delete from webhook_endpoints where id = ?", id);
    }

    public void recordSuccess(UUID id) {
        jdbc.update("""
                update webhook_endpoints
                   set last_success_at = now(), consecutive_failures = 0
                 where id = ?
                """, id);
    }

    public void recordFailure(UUID id) {
        jdbc.update("""
                update webhook_endpoints
                   set last_failure_at = now(), consecutive_failures = consecutive_failures + 1
                 where id = ?
                """, id);
    }

    // ----------------------------------------------------------------- deliveries

    /** Inserts one queued attempt and returns its exact id for the API response. */
    public UUID enqueue(UUID webhookId, String event, String payloadJson, UUID parentDeliveryId) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                        insert into webhook_deliveries
                            (id, webhook_id, event, payload, next_retry_at, parent_delivery_id)
                        values (?, ?, ?, ?::jsonb, now(), ?)
                        """, id, webhookId, event, payloadJson, parentDeliveryId);
        return id;
    }

    public List<DeliveryRow> deliveries(UUID webhookId, int limit, int offset) {
        return jdbc.query("""
                select id, webhook_id, event, status_code, succeeded, attempt, error,
                       duration_ms, attempted_at, next_retry_at, claimed_until, created_at
                  from webhook_deliveries
                 where webhook_id = ?
                 order by coalesce(attempted_at, created_at) desc, id desc
                 limit ? offset ?
                """, this::mapDelivery, webhookId, limit, offset);
    }

    public long countDeliveries(UUID webhookId) {
        Long count = jdbc.queryForObject(
                "select count(*) from webhook_deliveries where webhook_id = ?", Long.class, webhookId);
        return count == null ? 0 : count;
    }

    public Optional<DeliveryRow> findDelivery(UUID id) {
        return jdbc.query("""
                select id, webhook_id, event, status_code, succeeded, attempt, error,
                       duration_ms, attempted_at, next_retry_at, claimed_until, created_at
                  from webhook_deliveries where id = ?
                """, this::mapDelivery, id).stream().findFirst();
    }

    /** Redelivery copies the stored bytes without exposing them to the API layer. */
    public Optional<String> findPayload(UUID id) {
        return jdbc.query("select payload::text from webhook_deliveries where id = ?",
                (rs, index) -> rs.getString(1), id).stream().findFirst();
    }

    /**
     * Claims due deliveries for one worker using {@code SKIP LOCKED}. The lease prevents a
     * second worker from sending the same attempt while the first is in flight.
     */
    public List<ClaimRow> claim(int batch, long leaseMillis) {
        return jdbc.query("""
                update webhook_deliveries d
                   set claimed_until = now() + make_interval(secs => ?),
                       attempt = d.attempt + 1
                 where d.id in (
                       select id from webhook_deliveries
                        where succeeded = false
                          and next_retry_at is not null
                          and next_retry_at <= now()
                          and (claimed_until is null or claimed_until < now())
                          and exists (select 1 from webhook_endpoints e
                                       where e.id = webhook_id and e.enabled)
                        order by next_retry_at, id
                        limit ?
                        for update skip locked)
                returning d.id, d.webhook_id, d.event, d.payload::text, d.attempt
                """, (rs, index) -> new ClaimRow(
                rs.getObject("id", UUID.class),
                rs.getObject("webhook_id", UUID.class),
                rs.getString("event"),
                rs.getString("payload"),
                rs.getInt("attempt")), leaseMillis / 1000.0, batch);
    }

    public void complete(UUID id, boolean succeeded, Integer statusCode, String error,
                         Integer durationMs, Instant nextRetryAt) {
        jdbc.update("""
                        update webhook_deliveries
                           set succeeded = ?, status_code = ?, error = ?, duration_ms = ?,
                               attempted_at = now(), next_retry_at = ?, claimed_until = null
                         where id = ?
                        """, succeeded, statusCode, error, durationMs, timestamp(nextRetryAt), id);
    }

    /** Keeps only the newest {@code limit} rows for an endpoint. */
    public int pruneHistory(UUID webhookId, int limit) {
        return jdbc.update("""
                        delete from webhook_deliveries
                         where webhook_id = ?
                           and id not in (
                               select id from webhook_deliveries
                                where webhook_id = ?
                                order by coalesce(attempted_at, created_at) desc, id desc
                                limit ?)
                        """, webhookId, webhookId, limit);
    }

    public int pruneOlderThan(Instant cutoff) {
        return jdbc.update("delete from webhook_deliveries where created_at < ?", Timestamp.from(cutoff));
    }

    private EndpointRow mapEndpoint(ResultSet rs, int index) throws SQLException {
        return new EndpointRow(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getString("url"),
                rs.getBytes("secret_ciphertext"),
                rs.getString("secret_prefix"),
                List.of(strings(rs.getArray("events"))),
                rs.getBoolean("enabled"),
                instant(rs, "last_success_at"),
                instant(rs, "last_failure_at"),
                rs.getInt("consecutive_failures"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private DeliveryRow mapDelivery(ResultSet rs, int index) throws SQLException {
        return new DeliveryRow(
                rs.getObject("id", UUID.class),
                rs.getObject("webhook_id", UUID.class),
                rs.getString("event"),
                rs.getObject("status_code", Integer.class),
                rs.getBoolean("succeeded"),
                rs.getInt("attempt"),
                rs.getString("error"),
                rs.getObject("duration_ms", Integer.class),
                instant(rs, "attempted_at"),
                instant(rs, "next_retry_at"),
                instant(rs, "claimed_until"),
                rs.getTimestamp("created_at").toInstant());
    }

    private static Timestamp timestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getTimestamp(column) == null ? null : rs.getTimestamp(column).toInstant();
    }

    private static String[] strings(Array array) throws SQLException {
        if (array == null) {
            return new String[0];
        }
        return Arrays.stream((Object[]) array.getArray()).map(Object::toString).toArray(String[]::new);
    }

    /** Connection-independent text[] literal, cast in SQL. */
    static String arrayLiteral(List<String> values) {
        return "{" + values.stream()
                .map(value -> "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"")
                .collect(java.util.stream.Collectors.joining(",")) + "}";
    }

    public record EndpointRow(UUID id, String name, String url, byte[] secretCiphertext,
                              String secretPrefix, List<String> events, boolean enabled,
                              Instant lastSuccessAt, Instant lastFailureAt,
                              int consecutiveFailures, Instant createdAt, Instant updatedAt) {
    }

    public record DeliveryRow(UUID id, UUID webhookId, String event, Integer statusCode,
                              boolean succeeded, int attempt, String error, Integer durationMs,
                              Instant attemptedAt, Instant nextRetryAt, Instant claimedUntil,
                              Instant createdAt) {
    }

    public record ClaimRow(UUID id, UUID webhookId, String event, String payload, int attempt) {
    }
}
