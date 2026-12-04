package com.cms.common.response;

import com.cms.common.web.RequestContext;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.List;

/**
 * Paginated success envelope. Page numbers are 1-based on the wire, matching the
 * frontend list views; {@link Pageable} is 0-based internally.
 */
public record PageResponse<T>(List<T> data, PageMeta meta) {

    public record PageMeta(
            int page,
            int size,
            long totalElements,
            int totalPages,
            boolean hasNext,
            boolean hasPrevious,
            String requestId,
            Instant timestamp) {
    }

    public static <T> PageResponse<T> of(List<T> data, Pageable pageable, long totalElements) {
        int size = pageable.getPageSize();
        int totalPages = size == 0 ? 0 : (int) Math.ceil((double) totalElements / size);
        int page = pageable.getPageNumber() + 1;
        return new PageResponse<>(List.copyOf(data), new PageMeta(
                page,
                size,
                totalElements,
                totalPages,
                page < totalPages,
                page > 1,
                RequestContext.currentRequestId(),
                Instant.now()));
    }
}
