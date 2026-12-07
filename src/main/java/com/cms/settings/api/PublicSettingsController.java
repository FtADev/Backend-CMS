package com.cms.settings.api;

import com.cms.common.response.ApiResponse;
import com.cms.settings.dto.PublicSettingsResponse;
import com.cms.settings.service.SettingsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.concurrent.TimeUnit;

/** Anonymous delivery of the public-safe settings subset. */
@RestController
@RequestMapping("/api/v1/public/settings")
@Tag(name = "Public Delivery", description = "Anonymous read-only published content")
public class PublicSettingsController {

    private static final CacheControl CACHE =
            CacheControl.maxAge(60, TimeUnit.SECONDS).cachePublic();

    private final SettingsService settings;

    public PublicSettingsController(SettingsService settings) {
        this.settings = settings;
    }

    @GetMapping
    @Operation(summary = "Read the public workspace settings subset")
    public ResponseEntity<ApiResponse<PublicSettingsResponse>> get(
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        SettingsService.PublicView view = settings.publicSettings();
        String etag = "\"settings-" + view.version() + "\"";
        if (matches(ifNoneMatch, etag)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).cacheControl(CACHE).build();
        }
        return ResponseEntity.ok().eTag(etag).cacheControl(CACHE)
                .body(ApiResponse.of(view.body()));
    }

    private boolean matches(String header, String etag) {
        if (header == null || header.isBlank()) {
            return false;
        }
        for (String candidate : header.split(",")) {
            String normalized = candidate.trim().replaceFirst("^W/", "").replace("\"", "");
            if ("*".equals(normalized) || normalized.equals(etag.replace("\"", ""))) {
                return true;
            }
        }
        return false;
    }
}
