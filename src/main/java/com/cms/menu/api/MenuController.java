package com.cms.menu.api;

import com.cms.common.response.ApiResponse;
import com.cms.menu.dto.CreateMenuRequest;
import com.cms.menu.dto.MenuResponse;
import com.cms.menu.dto.UpdateMenuRequest;
import com.cms.menu.dto.UpdateMenuTreeRequest;
import com.cms.menu.service.MenuService;
import com.cms.security.service.Authorities.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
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

import java.net.URI;
import java.util.List;

/** Localized menus with a bounded, validated nested item tree. */
@RestController
@RequestMapping("/api/v1/admin/menus")
@Tag(name = "Menus", description = "Localized navigation menus and nested items")
public class MenuController {

    private final MenuService menus;

    public MenuController(MenuService menus) {
        this.menus = menus;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('menus:read')")
    @Operation(summary = "List menus, optionally filtered by locale")
    public ApiResponse<List<MenuResponse>> list(@RequestParam(required = false) String locale) {
        return ApiResponse.of(menus.list(locale));
    }

    @GetMapping("/{uid}")
    @PreAuthorize("hasAuthority('menus:read')")
    @Operation(summary = "Get one menu with its nested items")
    public ApiResponse<MenuResponse> get(@PathVariable String uid) {
        return ApiResponse.of(menus.get(uid));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('menus:create')")
    @Operation(summary = "Create a menu")
    public ResponseEntity<ApiResponse<MenuResponse>> create(
            @RequestBody CreateMenuRequest request,
            @AuthenticationPrincipal CurrentUser actor) {
        MenuResponse created = menus.create(request, actor);
        return ResponseEntity.created(location(created.uid())).body(ApiResponse.of(created));
    }

    @PutMapping("/{uid}")
    @PreAuthorize("hasAuthority('menus:update')")
    @Operation(summary = "Update menu metadata and/or replace the item tree")
    public ApiResponse<MenuResponse> update(@PathVariable String uid,
                                            @RequestBody UpdateMenuRequest request,
                                            @AuthenticationPrincipal CurrentUser actor) {
        return ApiResponse.of(menus.update(uid, request, actor));
    }

    @PutMapping("/{uid}/items")
    @PreAuthorize("hasAuthority('menus:update')")
    @Operation(summary = "Replace only the item tree; menu metadata is unchanged")
    public ApiResponse<MenuResponse> updateItems(@PathVariable String uid,
                                                 @RequestBody UpdateMenuTreeRequest request,
                                                 @AuthenticationPrincipal CurrentUser actor) {
        return ApiResponse.of(menus.updateItems(uid, request, actor));
    }

    @DeleteMapping("/{uid}")
    @PreAuthorize("hasAuthority('menus:delete')")
    @Operation(summary = "Delete a menu and its items")
    public ResponseEntity<Void> delete(@PathVariable String uid,
                                       @AuthenticationPrincipal CurrentUser actor) {
        menus.delete(uid, actor);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }

    private URI location(String uid) {
        return ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{uid}").buildAndExpand(uid).toUri();
    }
}
