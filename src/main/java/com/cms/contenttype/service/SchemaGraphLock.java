package com.cms.contenttype.service;

import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.PreparedStatement;

/**
 * Transaction-level serialization for schema graph mutations.
 *
 * <p>Every write that can add, move or remove a component reference (component create/
 * update, content-type create/update/field changes, and the relation/component deletion
 * guards) first takes the same PostgreSQL advisory transaction lock. The lock is released
 * automatically on commit or rollback. Because every writer takes this single lock first
 * and only then locks its content-type row, graph validation always sees the graph that
 * the transaction will commit and there is no lock-ordering cycle.
 */
@Component
public class SchemaGraphLock {

    /** Stable key for "content-model graph"; arbitrary but never reused elsewhere. */
    private static final long GRAPH_LOCK_KEY = 0x464F524D41L;

    private final JdbcTemplate jdbcTemplate;

    public SchemaGraphLock(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Must be called inside the transaction that performs the graph write. */
    public void acquire() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The schema graph lock requires an active transaction.");
        }
        jdbcTemplate.execute((ConnectionCallback<Void>) connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement("select pg_advisory_xact_lock(?)")) {
                statement.setLong(1, GRAPH_LOCK_KEY);
                statement.execute();
            }
            return null;
        });
    }
}
