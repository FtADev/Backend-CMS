package com.cms.apiclient.dto;

import java.time.Instant;
import java.util.List;

public record CreateApiClientRequest(
        String name,
        String description,
        List<String> scopes,
        Instant expiresAt) {
}
