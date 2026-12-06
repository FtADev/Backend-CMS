package com.cms.media.api;

import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.common.response.ApiResponse;
import com.cms.common.response.FieldError;
import com.cms.common.response.PageResponse;
import com.cms.media.dto.MediaListQuery;
import com.cms.media.dto.MediaResponse;
import com.cms.media.service.MediaContent;
import com.cms.media.service.MediaService;
import com.cms.security.service.Authorities.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Admin media metadata, uploads, replacement and authenticated byte streaming. */
@RestController
@RequestMapping("/api/v1/admin/media")
@Tag(name = "Media", description = "Media upload, metadata, replacement and streaming")
public class MediaController {

    private final MediaService media;

    public MediaController(MediaService media) {
        this.media = media;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('media:read')")
    @Operation(summary = "List media with search, type, visibility, date filters and sort")
    public PageResponse<MediaResponse> list(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String mediaType,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String visibility,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "25") int size,
            @RequestParam(required = false) String sort) {
        return media.list(new MediaListQuery(search,
                mediaType != null && !mediaType.isBlank() ? mediaType : type,
                visibility, instant(from, "from", false), instant(to, "to", true),
                page, size, sort));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('media:read')")
    @Operation(summary = "Get media metadata")
    public ApiResponse<MediaResponse> get(@PathVariable UUID id) {
        return ApiResponse.of(media.get(id));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('media:create')")
    @Operation(summary = "Upload a media file; visibility defaults to Private")
    public ResponseEntity<ApiResponse<MediaResponse>> create(
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String alt,
            @RequestParam(required = false) String caption,
            @RequestParam(required = false) String description,
            @RequestParam(required = false) String visibility,
            @AuthenticationPrincipal CurrentUser caller) {
        MediaResponse created = media.create(file, alt, caption, description, visibility, caller);
        return ResponseEntity.created(ServletUriComponentsBuilder.fromCurrentRequest()
                        .path("/{id}")
                        .buildAndExpand(created.id())
                        .toUri())
                .body(ApiResponse.of(created));
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasAuthority('media:update')")
    @Operation(summary = "Update alt, caption, description or visibility")
    public ApiResponse<MediaResponse> update(@PathVariable UUID id,
                                             @RequestBody(required = false) com.fasterxml.jackson.databind.JsonNode body,
                                             @AuthenticationPrincipal CurrentUser caller) {
        return ApiResponse.of(media.update(id, body, caller));
    }

    @PostMapping(value = "/{id}/replace", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('media:update')")
    @Operation(summary = "Replace the bytes while preserving the media id")
    public ApiResponse<MediaResponse> replace(@PathVariable UUID id,
                                              @RequestParam("file") MultipartFile file,
                                              @AuthenticationPrincipal CurrentUser caller) {
        return ApiResponse.of(media.replace(id, file, caller));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('media:delete')")
    @Operation(summary = "Soft-delete media; force removes draft references with media:manage")
    public ResponseEntity<Void> delete(@PathVariable UUID id,
                                       @RequestParam(defaultValue = "false") boolean force,
                                       @AuthenticationPrincipal CurrentUser caller) {
        media.delete(id, force, caller);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }

    @GetMapping("/{id}/content")
    @PreAuthorize("hasAuthority('media:read')")
    @Operation(summary = "Stream media bytes with optional single Range")
    public ResponseEntity<StreamingResponseBody> content(
            @PathVariable UUID id,
            @RequestHeader(value = HttpHeaders.RANGE, required = false) String range) {
        MediaContent content = media.content(id);
        ByteRange requested;
        try {
            requested = range == null || range.isBlank()
                    ? null : parseRange(range, content.sizeBytes());
        } catch (RangeNotSatisfiable ex) {
            return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                    .header(HttpHeaders.CONTENT_RANGE, "bytes */" + content.sizeBytes())
                    .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                    .header("X-Content-Type-Options", "nosniff")
                    .build();
        }
        long start = requested == null ? 0 : requested.start();
        long end = requested == null ? content.sizeBytes() - 1 : requested.end();
        long length = requested == null ? content.sizeBytes() : end - start + 1;
        HttpStatus status = requested == null ? HttpStatus.OK : HttpStatus.PARTIAL_CONTENT;
        StreamingResponseBody body = output -> media.stream(content, start, length, output);
        ResponseEntity.BodyBuilder response = ResponseEntity.status(status)
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .header(HttpHeaders.CONTENT_TYPE, content.mimeType())
                .header(HttpHeaders.CONTENT_LENGTH, Long.toString(length))
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition(content))
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .cacheControl(CacheControl.noStore().mustRevalidate());
        if (status == HttpStatus.PARTIAL_CONTENT) {
            response.header(HttpHeaders.CONTENT_RANGE,
                    "bytes " + start + "-" + end + "/" + content.sizeBytes());
        }
        return response.body(body);
    }

    private String disposition(MediaContent content) {
        String mime = content.mimeType().toLowerCase(Locale.ROOT);
        boolean inline = mime.startsWith("image/") || mime.startsWith("video/")
                || mime.startsWith("audio/") || "application/pdf".equals(mime);
        String encoded = URLEncoder.encode(content.filename(), StandardCharsets.UTF_8)
                .replace("+", "%20");
        return (inline ? "inline" : "attachment") + "; filename*=UTF-8''" + encoded;
    }

    private ByteRange parseRange(String header, long size) {
        if (!header.startsWith("bytes=") || header.indexOf(',') >= 0) {
            throw new RangeNotSatisfiable();
        }
        String spec = header.substring("bytes=".length()).trim();
        if (spec.isEmpty() || size <= 0) {
            throw new RangeNotSatisfiable();
        }
        int dash = spec.indexOf('-');
        if (dash < 0) {
            throw new RangeNotSatisfiable();
        }
        String first = spec.substring(0, dash).trim();
        String second = spec.substring(dash + 1).trim();
        try {
            if (first.isEmpty()) {
                long suffix = Long.parseLong(second);
                if (suffix <= 0) {
                    throw new RangeNotSatisfiable();
                }
                long start = Math.max(0, size - suffix);
                return new ByteRange(start, size - 1);
            }
            long start = Long.parseLong(first);
            if (start < 0 || start >= size) {
                throw new RangeNotSatisfiable();
            }
            long end = second.isEmpty() ? size - 1 : Long.parseLong(second);
            if (end < start) {
                throw new RangeNotSatisfiable();
            }
            return new ByteRange(start, Math.min(end, size - 1));
        } catch (NumberFormatException ex) {
            throw new RangeNotSatisfiable();
        }
    }

    private Instant instant(String value, String field, boolean endOfDay) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException ignored) {
            try {
                return java.time.OffsetDateTime.parse(value).toInstant();
            } catch (DateTimeParseException ignoredOffset) {
                try {
                    java.time.LocalDate date = java.time.LocalDate.parse(value);
                    return (endOfDay ? date.plusDays(1) : date)
                            .atStartOfDay(java.time.ZoneOffset.UTC).toInstant()
                            .minusNanos(endOfDay ? 1 : 0);
                } catch (DateTimeParseException ex) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED,
                            "Invalid " + field + " timestamp.",
                            List.of(new FieldError(field, "INVALID_DATETIME",
                                    "Use an ISO-8601 instant or date.")));
                }
            }
        }
    }

    private record ByteRange(long start, long end) {
    }

    private static final class RangeNotSatisfiable extends RuntimeException {
    }
}
