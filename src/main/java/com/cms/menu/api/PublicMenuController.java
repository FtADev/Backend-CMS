package com.cms.menu.api;

import com.cms.common.response.ApiResponse;
import com.cms.menu.dto.MenuResponse;
import com.cms.menu.service.MenuService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.concurrent.TimeUnit;

/** Anonymous menu delivery with locale fallback and unpublished-entry filtering. */
@RestController
@RequestMapping("/api/v1/public/menus")
@Tag(name = "Public Delivery", description = "Anonymous read-only published content")
public class PublicMenuController {

    private static final CacheControl CACHE =
            CacheControl.maxAge(60, TimeUnit.SECONDS).cachePublic();

    private final MenuService menus;

    public PublicMenuController(MenuService menus) {
        this.menus = menus;
    }

    @GetMapping("/{uid}")
    @Operation(summary = "Get one menu for a locale, without unpublished entry targets")
    public ResponseEntity<ApiResponse<MenuResponse>> get(
            @PathVariable String uid,
            @RequestParam(required = false) String locale,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        MenuService.PublicView view = menus.publicMenu(uid, locale);
        String etag = "\"menu-" + uid + "-" + view.version() + "\"";
        if (matches(ifNoneMatch, etag)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).cacheControl(CACHE)
                    .header(HttpHeaders.CONTENT_LANGUAGE, view.body().locale()).build();
        }
        return ResponseEntity.ok().eTag(etag).cacheControl(CACHE)
                .header(HttpHeaders.CONTENT_LANGUAGE, view.body().locale())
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
