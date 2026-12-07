package com.cms.locale.api;

import com.cms.common.response.ApiResponse;
import com.cms.locale.dto.LocaleResponse;
import com.cms.locale.service.LocaleService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.concurrent.TimeUnit;

/** Anonymous locale discovery; disabled locales never appear. */
@RestController
@RequestMapping("/api/v1/public/locales")
@Tag(name = "Public Delivery", description = "Anonymous read-only published content")
public class PublicLocaleController {

    private static final CacheControl CACHE =
            CacheControl.maxAge(60, TimeUnit.SECONDS).cachePublic();

    private final LocaleService locales;

    public PublicLocaleController(LocaleService locales) {
        this.locales = locales;
    }

    @GetMapping
    @Operation(summary = "List enabled locales")
    public ResponseEntity<ApiResponse<List<LocaleResponse>>> list() {
        return ResponseEntity.ok().cacheControl(CACHE)
                .body(ApiResponse.of(locales.publicList()));
    }
}
