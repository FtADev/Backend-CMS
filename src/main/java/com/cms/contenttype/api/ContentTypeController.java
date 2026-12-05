package com.cms.contenttype.api;

import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.common.response.ApiResponse;
import com.cms.contenttype.domain.ContentTypeKind;
import com.cms.contenttype.dto.ContentTypeResponse;
import com.cms.contenttype.dto.CreateContentTypeRequest;
import com.cms.contenttype.dto.FieldRequest;
import com.cms.contenttype.dto.FieldsRequest;
import com.cms.contenttype.dto.SchemaVersionResponse;
import com.cms.contenttype.dto.SchemaVersionSummary;
import com.cms.contenttype.dto.UpdateContentTypeRequest;
import com.cms.contenttype.service.ContentTypeService;
import com.cms.security.service.Authorities.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.List;
import java.util.Set;

/** Content-type and field administration. Every handler carries its permission gate. */
@RestController
@RequestMapping("/api/v1/admin/content-types")
@Tag(name = "Content types", description = "Content type schemas, fields and version history")
public class ContentTypeController {

    private static final Set<ContentTypeKind> ENTRY_KINDS =
            Set.of(ContentTypeKind.COLLECTION, ContentTypeKind.SINGLE);

    private final ContentTypeService contentTypes;

    public ContentTypeController(ContentTypeService contentTypes) {
        this.contentTypes = contentTypes;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('content-types:read')")
    @Operation(summary = "List content types and single types with their full schema definitions")
    public ApiResponse<List<ContentTypeResponse>> list(
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) String search) {
        return ApiResponse.of(contentTypes.list(parseEntryKinds(kind), search));
    }

    @GetMapping("/{uid}")
    @PreAuthorize("hasAuthority('content-types:read')")
    @Operation(summary = "Get one content type by uid")
    public ApiResponse<ContentTypeResponse> get(@PathVariable String uid) {
        return ApiResponse.of(contentTypes.get(uid, ENTRY_KINDS));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('content-types:create')")
    @Operation(summary = "Create a content type or single type")
    public ResponseEntity<ApiResponse<ContentTypeResponse>> create(
            @Valid @RequestBody CreateContentTypeRequest request,
            @AuthenticationPrincipal CurrentUser caller) {
        ContentTypeKind kind = parseCreateKind(request.kind());
        ContentTypeResponse created = contentTypes.create(kind, request, caller);
        return ResponseEntity
                .created(ServletUriComponentsBuilder.fromCurrentRequest()
                        .path("/{uid}")
                        .buildAndExpand(created.id())
                        .toUri())
                .body(ApiResponse.of(created));
    }

    @PutMapping("/{uid}")
    @PreAuthorize("hasAuthority('content-types:update')")
    @Operation(summary = "Replace a content type's metadata and field list")
    public ApiResponse<ContentTypeResponse> update(
            @PathVariable String uid,
            @Valid @RequestBody UpdateContentTypeRequest request,
            @AuthenticationPrincipal CurrentUser caller) {
        return ApiResponse.of(contentTypes.update(uid, request, ENTRY_KINDS, caller));
    }

    @DeleteMapping("/{uid}")
    @PreAuthorize("hasAuthority('content-types:delete')")
    @Operation(summary = "Delete an unused content type")
    public ResponseEntity<Void> delete(@PathVariable String uid) {
        contentTypes.delete(uid, ENTRY_KINDS);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }

    @PostMapping("/{uid}/fields")
    @PreAuthorize("hasAuthority('content-types:update')")
    @Operation(summary = "Append one field to a content type")
    public ResponseEntity<ApiResponse<ContentTypeResponse>> addField(
            @PathVariable String uid,
            @Valid @RequestBody FieldRequest request,
            @AuthenticationPrincipal CurrentUser caller) {
        ContentTypeResponse updated = contentTypes.addField(uid, request, ENTRY_KINDS, caller);
        return ResponseEntity
                .created(ServletUriComponentsBuilder.fromCurrentRequest()
                        .path("/{key}")
                        .buildAndExpand(request.key())
                        .toUri())
                .body(ApiResponse.of(updated));
    }

    @PutMapping("/{uid}/fields")
    @PreAuthorize("hasAuthority('content-types:update')")
    @Operation(summary = "Replace and reorder a content type's field list")
    public ApiResponse<ContentTypeResponse> replaceFields(
            @PathVariable String uid,
            @Valid @RequestBody FieldsRequest request,
            @AuthenticationPrincipal CurrentUser caller) {
        return ApiResponse.of(contentTypes.replaceFields(uid, request.fields(), ENTRY_KINDS, caller));
    }

    @PutMapping("/{uid}/fields/{key}")
    @PreAuthorize("hasAuthority('content-types:update')")
    @Operation(summary = "Update one field's configuration; the key is immutable")
    public ApiResponse<ContentTypeResponse> updateField(
            @PathVariable String uid,
            @PathVariable String key,
            @Valid @RequestBody FieldRequest request,
            @AuthenticationPrincipal CurrentUser caller) {
        return ApiResponse.of(contentTypes.updateField(uid, key, request, ENTRY_KINDS, caller));
    }

    @DeleteMapping("/{uid}/fields/{key}")
    @PreAuthorize("hasAuthority('content-types:update')")
    @Operation(summary = "Remove one field from a content type")
    public ResponseEntity<Void> removeField(@PathVariable String uid, @PathVariable String key) {
        contentTypes.removeField(uid, key, ENTRY_KINDS, null);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }

    @GetMapping("/{uid}/versions")
    @PreAuthorize("hasAuthority('content-types:read')")
    @Operation(summary = "List a content type's schema version history")
    public ApiResponse<List<SchemaVersionSummary>> versions(@PathVariable String uid) {
        return ApiResponse.of(contentTypes.history(uid, ENTRY_KINDS));
    }

    @GetMapping("/{uid}/versions/{version}")
    @PreAuthorize("hasAuthority('content-types:read')")
    @Operation(summary = "Get one stored schema snapshot")
    public ApiResponse<SchemaVersionResponse> version(@PathVariable String uid, @PathVariable int version) {
        return ApiResponse.of(contentTypes.version(uid, version, ENTRY_KINDS));
    }

    private static Set<ContentTypeKind> parseEntryKinds(String kind) {
        if (kind == null || kind.isBlank()) {
            return ENTRY_KINDS;
        }
        ContentTypeKind parsed = ContentTypeKind.fromWire(kind)
                .orElseThrow(() -> new ApiException(ErrorCode.SCHEMA_INVALID,
                        "Unknown content type kind '" + kind + "'."));
        if (parsed == ContentTypeKind.COMPONENT) {
            throw new ApiException(ErrorCode.SCHEMA_INVALID,
                    "Components are managed through /api/v1/admin/components.");
        }
        return Set.of(parsed);
    }

    private static ContentTypeKind parseCreateKind(String kind) {
        if (kind == null || kind.isBlank()) {
            return ContentTypeKind.COLLECTION;
        }
        ContentTypeKind parsed = ContentTypeKind.fromWire(kind)
                .orElseThrow(() -> new ApiException(ErrorCode.SCHEMA_INVALID,
                        "Unknown content type kind '" + kind + "'."));
        if (parsed == ContentTypeKind.COMPONENT) {
            throw new ApiException(ErrorCode.SCHEMA_INVALID,
                    "Components are created through /api/v1/admin/components.");
        }
        return parsed;
    }
}
