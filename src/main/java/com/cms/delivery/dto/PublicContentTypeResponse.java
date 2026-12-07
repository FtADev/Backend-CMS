package com.cms.delivery.dto;

import java.util.List;

public record PublicContentTypeResponse(
        String id,
        String api,
        String name,
        String description,
        String kind,
        List<PublicFieldResponse> fields) {
}
