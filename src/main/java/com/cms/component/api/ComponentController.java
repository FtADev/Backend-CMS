package com.cms.component.api;

import com.cms.common.response.ApiResponse;
import com.cms.component.service.ComponentService;
import com.cms.contenttype.dto.ComponentUsageResponse;
import com.cms.contenttype.dto.ContentTypeResponse;
import com.cms.contenttype.dto.CreateContentTypeRequest;
import com.cms.contenttype.dto.FieldRequest;
import com.cms.contenttype.dto.FieldsRequest;
import com.cms.contenttype.dto.UpdateContentTypeRequest;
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

/** Component administration. Every handler carries its permission gate. */
@RestController
@RequestMapping("/api/v1/admin/components")
@Tag(name = "Components", description = "Reusable component schemas, usage and cycle guards")
public class ComponentController {

    private final ComponentService components;

    public ComponentController(ComponentService components) {
        this.components = components;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('components:read')")
    @Operation(summary = "List components with their full schema definitions")
    public ApiResponse<List<ContentTypeResponse>> list(@RequestParam(required = false) String search) {
        return ApiResponse.of(components.list(search));
    }

    @GetMapping("/{uid}")
    @PreAuthorize("hasAuthority('components:read')")
    @Operation(summary = "Get one component by uid")
    public ApiResponse<ContentTypeResponse> get(@PathVariable String uid) {
        return ApiResponse.of(components.get(uid));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('components:create')")
    @Operation(summary = "Create a component; rejects cycles and nesting deeper than 5")
    public ResponseEntity<ApiResponse<ContentTypeResponse>> create(
            @Valid @RequestBody CreateContentTypeRequest request,
            @AuthenticationPrincipal CurrentUser caller) {
        ContentTypeResponse created = components.create(request, caller);
        return ResponseEntity
                .created(ServletUriComponentsBuilder.fromCurrentRequest()
                        .path("/{uid}")
                        .buildAndExpand(created.id())
                        .toUri())
                .body(ApiResponse.of(created));
    }

    @PutMapping("/{uid}")
    @PreAuthorize("hasAuthority('components:update')")
    @Operation(summary = "Replace a component's metadata and field list")
    public ApiResponse<ContentTypeResponse> update(
            @PathVariable String uid,
            @Valid @RequestBody UpdateContentTypeRequest request,
            @AuthenticationPrincipal CurrentUser caller) {
        return ApiResponse.of(components.update(uid, request, caller));
    }

    @PutMapping("/{uid}/fields")
    @PreAuthorize("hasAuthority('components:update')")
    @Operation(summary = "Replace and reorder a component's field list")
    public ApiResponse<ContentTypeResponse> replaceFields(
            @PathVariable String uid,
            @Valid @RequestBody FieldsRequest request,
            @AuthenticationPrincipal CurrentUser caller) {
        return ApiResponse.of(components.replaceFields(uid, request.fields(), caller));
    }

    @DeleteMapping("/{uid}")
    @PreAuthorize("hasAuthority('components:delete')")
    @Operation(summary = "Delete an unused component")
    public ResponseEntity<Void> delete(@PathVariable String uid) {
        components.delete(uid);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }

    @GetMapping("/{uid}/usage")
    @PreAuthorize("hasAuthority('components:read')")
    @Operation(summary = "List the content types and fields referencing a component")
    public ApiResponse<ComponentUsageResponse> usage(@PathVariable String uid) {
        return ApiResponse.of(components.usage(uid));
    }
}
