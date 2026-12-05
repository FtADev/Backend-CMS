package com.cms.contenttype.dto;

import java.util.List;

/** Where a component is referenced. `mode` is `component` or `dynamic-zone`. */
public record ComponentUsageResponse(String component, List<Usage> usages) {

    public record Usage(
            String contentType,
            String contentTypeName,
            String kind,
            String field,
            String fieldName,
            String mode) {
    }
}
