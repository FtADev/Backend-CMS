package com.cms.settings.api;

import com.cms.common.response.ApiResponse;
import com.cms.security.service.Authorities.CurrentUser;
import com.cms.settings.dto.UpdateSettingsRequest;
import com.cms.settings.dto.WorkspaceSettingsResponse;
import com.cms.settings.service.SettingsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Singleton workspace settings; secrets are configuration, never stored here. */
@RestController
@RequestMapping("/api/v1/admin/settings")
@Tag(name = "Settings", description = "Singleton workspace settings")
public class SettingsController {

    private final SettingsService settings;

    public SettingsController(SettingsService settings) {
        this.settings = settings;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('settings:read')")
    @Operation(summary = "Read the workspace settings")
    public ApiResponse<WorkspaceSettingsResponse> get() {
        return ApiResponse.of(settings.get());
    }

    @PutMapping
    @PreAuthorize("hasAuthority('settings:update')")
    @Operation(summary = "Replace the workspace settings document")
    public ApiResponse<WorkspaceSettingsResponse> update(
            @RequestBody UpdateSettingsRequest request,
            @AuthenticationPrincipal CurrentUser actor) {
        return ApiResponse.of(settings.update(request, actor));
    }
}
