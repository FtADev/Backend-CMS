package com.cms.locale.api;

import com.cms.common.response.ApiResponse;
import com.cms.locale.dto.CreateLocaleRequest;
import com.cms.locale.dto.LocaleResponse;
import com.cms.locale.service.LocaleService;
import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;

/** Locale CRUD with stable codes and cycle-safe fallback graphs. */
@RestController
@RequestMapping("/api/v1/admin/locales")
@Tag(name = "Locales", description = "Workspace locales, direction and fallback chains")
public class LocaleController {

    private final LocaleService locales;

    public LocaleController(LocaleService locales) {
        this.locales = locales;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('settings:read')")
    @Operation(summary = "List every configured locale in display order")
    public ApiResponse<List<LocaleResponse>> list() {
        return ApiResponse.of(locales.list());
    }

    @PostMapping
    @PreAuthorize("hasAuthority('settings:update')")
    @Operation(summary = "Create a locale")
    public ResponseEntity<ApiResponse<LocaleResponse>> create(
            @Valid @RequestBody CreateLocaleRequest request) {
        LocaleResponse created = locales.create(request);
        return ResponseEntity.created(location(created.code()))
                .body(ApiResponse.of(created));
    }

    @PatchMapping("/{code}")
    @PreAuthorize("hasAuthority('settings:update')")
    @Operation(summary = "Update a locale label, direction, fallback or enabled state")
    public ApiResponse<LocaleResponse> update(@PathVariable String code,
                                              @RequestBody JsonNode body) {
        return ApiResponse.of(locales.update(code, body));
    }

    @DeleteMapping("/{code}")
    @PreAuthorize("hasAuthority('settings:update')")
    @Operation(summary = "Delete an unused, non-default locale")
    public ResponseEntity<Void> delete(@PathVariable String code) {
        locales.delete(code);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }

    private URI location(String code) {
        return ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{code}")
                .buildAndExpand(code)
                .toUri();
    }
}
