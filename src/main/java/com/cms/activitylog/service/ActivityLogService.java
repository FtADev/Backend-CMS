package com.cms.activitylog.service;

import com.cms.activitylog.dto.ActivityLogResponse;
import com.cms.activitylog.repository.ActivityLogRepository;
import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.common.response.PageResponse;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Read-only views over the append-only audit trail. */
@Service
public class ActivityLogService {

    private final ActivityLogRepository logs;
    private final ObjectMapper objectMapper;

    public ActivityLogService(ActivityLogRepository logs, ObjectMapper objectMapper) {
        this.logs = logs;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public PageResponse<ActivityLogResponse> list(String actorId, String action, String entityType,
                                                  String entityId, Instant from, Instant to,
                                                  int page, int size, String sort) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "'from' must not be after 'to'.");
        }
        Pageable pageable = ActivityLogRepository.pageable(page, size, sort);
        ActivityLogRepository.Filter filter = new ActivityLogRepository.Filter(
                parseUuid(actorId), blankToNull(action), blankToNull(entityType),
                blankToNull(entityId), from, to);
        List<ActivityLogResponse> data = logs.find(filter, pageable).stream()
                .map(this::toResponse).toList();
        return PageResponse.of(data, pageable, logs.count(filter));
    }

    @Transactional(readOnly = true)
    public ActivityLogResponse get(UUID id) {
        return logs.findById(id).map(this::toResponse)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND,
                        "The activity log entry was not found."));
    }

    private ActivityLogResponse toResponse(ActivityLogRepository.Row row) {
        String actorId = row.actorUserId() != null ? row.actorUserId().toString()
                : row.actorApiClientId() == null ? null : row.actorApiClientId().toString();
        return new ActivityLogResponse(row.id(), actorId, row.actorLabel(), row.action(),
                row.entityType(), row.entityId(), row.summary(), metadata(row.metadataJson()),
                row.createdAt());
    }

    private Map<String, Object> metadata(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception ex) {
            return Map.of();
        }
    }

    private static UUID parseUuid(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "actorId must be a UUID.");
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
