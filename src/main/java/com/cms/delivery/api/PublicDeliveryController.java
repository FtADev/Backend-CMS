package com.cms.delivery.api;

import com.cms.common.response.ApiResponse;
import com.cms.common.response.PageResponse;
import com.cms.delivery.dto.DeliveryDocument;
import com.cms.delivery.dto.DeliveryPage;
import com.cms.delivery.dto.PublicContentTypeResponse;
import com.cms.delivery.dto.PublicDocumentResponse;
import com.cms.delivery.service.DeliveryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Anonymous, read-only delivery of published snapshots. */
@RestController
@RequestMapping("/api/v1/public")
@Tag(name = "Public Delivery", description = "Anonymous read-only published content")
public class PublicDeliveryController {

    private static final Set<String> QUERY_PARAMS =
            Set.of("locale", "page", "size", "sort", "fields", "populate");
    private static final CacheControl CACHE = CacheControl.maxAge(60, TimeUnit.SECONDS).cachePublic();

    private final DeliveryService delivery;

    public PublicDeliveryController(DeliveryService delivery) {
        this.delivery = delivery;
    }

    @GetMapping("/content-types")
    @Operation(summary = "List public content types and their publicly readable fields")
    public ResponseEntity<ApiResponse<List<PublicContentTypeResponse>>> contentTypes() {
        return ResponseEntity.ok().cacheControl(CACHE).body(ApiResponse.of(delivery.contentTypes()));
    }

    @GetMapping("/content-types/{apiId}")
    @Operation(summary = "Get one public content type")
    public ResponseEntity<ApiResponse<PublicContentTypeResponse>> contentType(
            @PathVariable String apiId) {
        return ResponseEntity.ok().cacheControl(CACHE)
                .body(ApiResponse.of(delivery.contentType(apiId)));
    }

    @GetMapping("/{apiId}")
    @Operation(summary = "List published documents for a collection")
    public ResponseEntity<PageResponse<PublicDocumentResponse>> collection(
            @PathVariable String apiId,
            @RequestParam(required = false) String locale,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "25") int size,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String fields,
            @RequestParam(required = false) String populate,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch,
            @RequestParam MultiValueMap<String, String> params) {
        rejectUnknownParameters(params);
        DeliveryPage result = delivery.collection(apiId, locale, page, size, sort, fields,
                populate, params);
        if (notModified(ifNoneMatch, result.etag())) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                    .eTag(result.etag()).cacheControl(CACHE)
                    .header(HttpHeaders.CONTENT_LANGUAGE, result.locale()).build();
        }
        return ResponseEntity.ok().eTag(result.etag()).cacheControl(CACHE)
                .header(HttpHeaders.CONTENT_LANGUAGE, result.locale()).body(result.body());
    }

    @GetMapping("/{apiId}/{slug}")
    @Operation(summary = "Get one published document by slug, with locale fallback")
    public ResponseEntity<ApiResponse<PublicDocumentResponse>> document(
            @PathVariable String apiId,
            @PathVariable String slug,
            @RequestParam(required = false) String locale,
            @RequestParam(required = false) String fields,
            @RequestParam(required = false) String populate,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        DeliveryDocument result = delivery.document(apiId, slug, locale, fields, populate);
        if (notModified(ifNoneMatch, result.etag())) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                    .eTag(result.etag()).cacheControl(CACHE)
                    .header(HttpHeaders.CONTENT_LANGUAGE, result.locale()).build();
        }
        return ResponseEntity.ok().eTag(result.etag()).cacheControl(CACHE)
                .header(HttpHeaders.CONTENT_LANGUAGE, result.locale())
                .body(ApiResponse.of(result.body()));
    }

    private void rejectUnknownParameters(MultiValueMap<String, String> params) {
        for (String key : params.keySet()) {
            if (QUERY_PARAMS.contains(key) || key.startsWith("filter[")) {
                continue;
            }
            throw new com.cms.common.exception.ApiException(
                    com.cms.common.exception.ErrorCode.VALIDATION_FAILED,
                    "Unknown query parameter '" + key + "'.");
        }
    }

    private boolean notModified(String header, String etag) {
        if (header == null || header.isBlank()) {
            return false;
        }
        for (String candidate : header.split(",")) {
            String normalized = candidate.trim()
                    .replaceFirst("^W/", "")
                    .replace("\"", "");
            if ("*".equals(normalized) || normalized.equals(etag)) {
                return true;
            }
        }
        return false;
    }
}
