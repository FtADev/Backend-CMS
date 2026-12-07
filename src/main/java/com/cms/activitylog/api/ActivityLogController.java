package com.cms.activitylog.api;

import com.cms.activitylog.dto.ActivityLogResponse;
import com.cms.activitylog.service.ActivityLogService;
import com.cms.common.response.ApiResponse;
import com.cms.common.response.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

/** Append-only audit trail; there is deliberately no create, update or delete route. */
@RestController
@RequestMapping("/api/v1/admin/activity-logs")
@Tag(name = "Activity Logs", description = "Append-only audit trail")
public class ActivityLogController {

    private final ActivityLogService logs;

    public ActivityLogController(ActivityLogService logs) {
        this.logs = logs;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('activity-logs:read')")
    @Operation(summary = "List audit records with bounded filters")
    public PageResponse<ActivityLogResponse> list(
            @RequestParam(required = false) String actorId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String entityType,
            @RequestParam(required = false) String entityId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "25") int size,
            @RequestParam(required = false) String sort) {
        return logs.list(actorId, action, entityType, entityId, from, to, page, size, sort);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('activity-logs:read')")
    @Operation(summary = "Get one audit record")
    public ApiResponse<ActivityLogResponse> get(@PathVariable UUID id) {
        return ApiResponse.of(logs.get(id));
    }
}
