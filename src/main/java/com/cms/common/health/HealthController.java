package com.cms.common.health;

import com.cms.common.response.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/** Liveness plus database reachability, used by deployments and the operations screen. */
@RestController
@RequestMapping("/api/v1/admin/health")
@Tag(name = "Health", description = "Application and database status")
public class HealthController {

    private static final Logger log = LoggerFactory.getLogger(HealthController.class);

    private final JdbcTemplate jdbcTemplate;

    public HealthController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('settings:read')")
    @Operation(summary = "Application and database health")
    public ResponseEntity<ApiResponse<HealthResponse>> health() {
        long startedAt = System.nanoTime();
        boolean databaseUp;
        String product = null;
        try {
            Integer probe = jdbcTemplate.queryForObject("select 1", Integer.class);
            databaseUp = probe != null && probe == 1;
            product = jdbcTemplate.execute((ConnectionCallback<String>) connection -> {
                var metadata = connection.getMetaData();
                return metadata.getDatabaseProductName() + " " + metadata.getDatabaseProductVersion();
            });
        } catch (DataAccessException ex) {
            log.warn("health_check_database_unavailable reason={}", ex.getMostSpecificCause().getMessage());
            databaseUp = false;
        }

        long latencyMs = (System.nanoTime() - startedAt) / 1_000_000;
        HealthResponse body = new HealthResponse(
                databaseUp ? "UP" : "DOWN",
                new DatabaseHealth(databaseUp ? "UP" : "DOWN", product, latencyMs),
                Instant.now());

        return databaseUp
                ? ResponseEntity.ok(ApiResponse.of(body))
                : ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(ApiResponse.of(body));
    }

    public record HealthResponse(String status, DatabaseHealth database, Instant checkedAt) {
    }

    public record DatabaseHealth(String status, String product, long latencyMs) {
    }
}
