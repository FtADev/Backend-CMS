package com.cms.common.web;

import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.util.Map;

/**
 * Translates the wire pagination contract into a {@link Pageable}. Page numbers are
 * 1-based on the wire (matching {@link com.cms.common.response.PageResponse}); unsupported
 * sort fields are rejected instead of being passed to the persistence layer.
 */
public final class Pagination {

    public static final int DEFAULT_SIZE = 25;
    public static final int MAX_SIZE = 100;

    private Pagination() {
    }

    /**
     * @param page    1-based page number
     * @param size    page size, already bounded by bean validation
     * @param sort    {@code field} or {@code field,asc|desc}
     * @param allowed wire field name to entity property name
     */
    public static Pageable pageable(int page, int size, String sort, Map<String, String> allowed) {
        if (page < 1) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Page number must be 1 or greater.");
        }
        if (size < 1 || size > MAX_SIZE) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "Page size must be between 1 and " + MAX_SIZE + ".");
        }
        return PageRequest.of(page - 1, size, sort(sort, allowed));
    }

    private static Sort sort(String sort, Map<String, String> allowed) {
        if (sort == null || sort.isBlank()) {
            return Sort.unsorted();
        }
        String[] parts = sort.split(",");
        if (parts.length > 2) {
            throw new ApiException(ErrorCode.INVALID_SORT, "Sort accepts 'field' or 'field,asc|desc'.");
        }
        String requested = parts[0].trim();
        String property = allowed.get(requested);
        if (property == null) {
            throw new ApiException(ErrorCode.INVALID_SORT, "Unsupported sort field '" + requested + "'.");
        }
        Sort.Direction direction = parts.length == 2 && "desc".equalsIgnoreCase(parts[1].trim())
                ? Sort.Direction.DESC
                : Sort.Direction.ASC;
        if (parts.length == 2 && !"asc".equalsIgnoreCase(parts[1].trim()) && !"desc".equalsIgnoreCase(parts[1].trim())) {
            throw new ApiException(ErrorCode.INVALID_SORT, "Sort direction must be 'asc' or 'desc'.");
        }
        return Sort.by(direction, property);
    }
}
