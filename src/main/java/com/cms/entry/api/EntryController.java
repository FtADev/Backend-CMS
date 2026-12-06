package com.cms.entry.api;

import com.cms.common.response.ApiResponse;
import com.cms.common.response.PageResponse;
import com.cms.entry.dto.CreateEntryRequest;
import com.cms.entry.dto.CreateTranslationRequest;
import com.cms.entry.dto.EntryReferenceResponse;
import com.cms.entry.dto.EntryRelationResponse;
import com.cms.entry.dto.EntryResponse;
import com.cms.entry.dto.EntryRevisionResponse;
import com.cms.entry.dto.EntryRevisionSummary;
import com.cms.entry.dto.UpdateEntryRequest;
import com.cms.entry.service.EntryService;
import com.cms.security.service.Authorities.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.List;
import java.util.UUID;

/** Admin entry CRUD, revisions, relations and translation groups. */
@RestController
@RequestMapping("/api/v1/admin/entries")
@Tag(name = "Entries", description = "Content entries, revisions, relations and translations")
public class EntryController {

    private final EntryService entries;

    public EntryController(EntryService entries) {
        this.entries = entries;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('content:read')")
    @Operation(summary = "List entries with pagination, filters, sort and search")
    public PageResponse<EntryResponse> list(
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String locale,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) UUID authorId,
            @RequestParam(required = false) String slug,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "25") int size,
            @RequestParam(required = false) String sort,
            @RequestParam MultiValueMap<String, String> params) {
        return entries.list(type, locale, status, authorId, slug, search,
                page, size, sort, params);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('content:read')")
    @Operation(summary = "Get one entry with its working JSONB document")
    public ApiResponse<EntryResponse> get(@PathVariable UUID id) {
        return ApiResponse.of(entries.get(id));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('content:create')")
    @Operation(summary = "Create a draft entry; optionally join a translation group")
    public ResponseEntity<ApiResponse<EntryResponse>> create(
            @Valid @RequestBody CreateEntryRequest request,
            @AuthenticationPrincipal CurrentUser caller) {
        EntryResponse created = entries.create(request, caller);
        return ResponseEntity.created(location(created.id()))
                .body(ApiResponse.of(created));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('content:update')")
    @Operation(summary = "Replace an entry's editable document with optimistic concurrency")
    public ApiResponse<EntryResponse> update(
            @PathVariable UUID id,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody UpdateEntryRequest request,
            @AuthenticationPrincipal CurrentUser caller) {
        return ApiResponse.of(entries.update(id, request, ifMatch, caller));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('content:delete')")
    @Operation(summary = "Delete an entry that is not the target of a relation")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        entries.delete(id);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }

    @GetMapping("/{id}/revisions")
    @PreAuthorize("hasAuthority('content:read')")
    @Operation(summary = "List an entry's immutable revision summaries, newest first")
    public ApiResponse<List<EntryRevisionSummary>> revisions(@PathVariable UUID id) {
        return ApiResponse.of(entries.revisions(id));
    }

    @GetMapping("/{id}/revisions/{version}")
    @PreAuthorize("hasAuthority('content:read')")
    @Operation(summary = "Get one historical revision including its full data snapshot")
    public ApiResponse<EntryRevisionResponse> revision(@PathVariable UUID id,
                                                       @PathVariable int version) {
        return ApiResponse.of(entries.revision(id, version));
    }

    @GetMapping("/{id}/relations")
    @PreAuthorize("hasAuthority('content:read')")
    @Operation(summary = "List an entry's outgoing relations with target metadata")
    public ApiResponse<List<EntryRelationResponse>> relations(@PathVariable UUID id) {
        return ApiResponse.of(entries.relations(id));
    }

    @GetMapping("/{id}/references")
    @PreAuthorize("hasAuthority('content:read')")
    @Operation(summary = "List entries that relate to this entry (reverse lookup)")
    public PageResponse<EntryReferenceResponse> references(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "25") int size) {
        return entries.references(id, page, size);
    }

    @GetMapping("/{id}/translations")
    @PreAuthorize("hasAuthority('content:read')")
    @Operation(summary = "List every locale version in this entry's translation group")
    public ApiResponse<List<EntryResponse>> translations(@PathVariable UUID id) {
        return ApiResponse.of(entries.translations(id));
    }

    @PostMapping("/{id}/translations")
    @PreAuthorize("hasAuthority('content:create')")
    @Operation(summary = "Create a new locale version in the same translation group")
    public ResponseEntity<ApiResponse<EntryResponse>> createTranslation(
            @PathVariable UUID id,
            @Valid @RequestBody CreateTranslationRequest request,
            @AuthenticationPrincipal CurrentUser caller) {
        EntryResponse created = entries.createTranslation(id, request, caller);
        return ResponseEntity.created(location(created.id()))
                .body(ApiResponse.of(created));
    }

    private java.net.URI location(UUID id) {
        return ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(id)
                .toUri();
    }
}
