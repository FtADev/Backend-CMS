package com.cms.settings.service;

import com.cms.common.event.Events;
import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.common.response.FieldError;
import com.cms.locale.service.LocaleService;
import com.cms.security.service.Authorities.CurrentUser;
import com.cms.settings.dto.PublicSettingsResponse;
import com.cms.settings.dto.UpdateSettingsRequest;
import com.cms.settings.dto.WorkspaceSettingsResponse;
import com.cms.settings.repository.SettingsRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The singleton workspace settings. Every value is validated against a typed rule before
 * the row is written; arbitrary JSON never reaches a column. The version check plus the
 * row lock make simultaneous full-document saves detectable.
 */
@Service
public class SettingsService {

    private static final Pattern EMAIL =
            Pattern.compile("^[A-Za-z0-9._%+'-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final Pattern PLACEHOLDER =
            Pattern.compile("\\{(slug|locale|apiId|id)\\}");
    private static final Set<String> SAFE_SCHEMES = Set.of("http", "https");
    private static final int MAX_PAGE_SIZE = 100;

    private final SettingsRepository settings;
    private final LocaleService locales;
    private final Events events;
    private final long multipartLimitMb;

    public SettingsService(SettingsRepository settings, LocaleService locales, Events events,
                           @Value("${spring.servlet.multipart.max-file-size:25MB}") String multipartLimit) {
        this.settings = settings;
        this.locales = locales;
        this.events = events;
        this.multipartLimitMb = parseMegabytes(multipartLimit);
    }

    @Transactional(readOnly = true)
    public WorkspaceSettingsResponse get() {
        return toResponse(require());
    }

    @Transactional
    public WorkspaceSettingsResponse update(UpdateSettingsRequest request, CurrentUser actor) {
        SettingsRepository.Row current = settings.findForUpdate()
                .orElseThrow(() -> new ApiException(ErrorCode.INTERNAL_ERROR,
                        "The workspace settings row is missing."));

        String workspaceName = required(request.workspaceName(), "workspaceName", 120);
        String cmsName = required(request.cmsName(), "cmsName", 80);
        String timezone = requireTimezone(request.timezone());
        String adminEmail = optionalEmail(request.adminEmail());
        String defaultLocale = required(request.defaultLocale(), "defaultLocale", 16);
        String fallbackLocale = required(request.fallbackLocale(), "fallbackLocale", 16);
        locales.requireEnabledLocale(defaultLocale, "defaultLocale");
        locales.requireEnabledLocale(fallbackLocale, "fallbackLocale");
        locales.requireSafeSettingsFallback(defaultLocale, fallbackLocale);

        int maxUploadMb = bounded(request.maxUploadMb(), "maxUploadMb", 1,
                (int) Math.max(1, multipartLimitMb));
        int pageSize = bounded(request.pageSize(), "pageSize", 1, MAX_PAGE_SIZE);
        int maxPageSize = bounded(request.maxPageSize(), "maxPageSize", 1, MAX_PAGE_SIZE);
        if (pageSize > maxPageSize) {
            throw validation("pageSize", "PAGE_SIZE_EXCEEDS_MAX",
                    "pageSize must be less than or equal to maxPageSize.");
        }
        String previewUrlTemplate = previewTemplate(request.previewUrlTemplate());

        SettingsRepository.Row updated = new SettingsRepository.Row(
                current.version(), workspaceName, cmsName, timezone, adminEmail,
                defaultLocale, fallbackLocale, maxUploadMb, pageSize, maxPageSize,
                previewUrlTemplate, actor == null ? null : actor.id(), current.updatedAt());

        if (request.version() != null && request.version() != current.version()) {
            throw new ApiException(ErrorCode.CONCURRENT_MODIFICATION,
                    "The settings were modified by someone else. Reload and retry.");
        }
        int rows = settings.update(updated, actor == null ? null : actor.id());
        if (rows != 1) {
            throw new ApiException(ErrorCode.CONCURRENT_MODIFICATION,
                    "The settings were modified by someone else. Reload and retry.");
        }
        events.record("settings.updated", "settings", "1", "Workspace settings updated",
                Map.of("fields", "workspaceName,cmsName,timezone,locales,limits"));
        return toResponse(settings.find().orElseThrow(() -> new ApiException(
                ErrorCode.INTERNAL_ERROR, "The workspace settings row is missing.")));
    }

    /** Anonymous projection: only the five public-safe fields are ever selected. */
    @Transactional(readOnly = true)
    public PublicView publicSettings() {
        SettingsRepository.Row row = require();
        return new PublicView(new PublicSettingsResponse(row.workspaceName(), row.cmsName(),
                row.defaultLocale(), row.fallbackLocale(), row.timezone()), row.version());
    }

    @Transactional(readOnly = true)
    public long version() {
        return require().version();
    }

    private SettingsRepository.Row require() {
        return settings.find().orElseThrow(() -> new ApiException(ErrorCode.INTERNAL_ERROR,
                "The workspace settings row is missing."));
    }

    private WorkspaceSettingsResponse toResponse(SettingsRepository.Row row) {
        return new WorkspaceSettingsResponse(row.version(), row.workspaceName(), row.cmsName(),
                row.timezone(), row.adminEmail(), row.defaultLocale(), row.fallbackLocale(),
                row.maxUploadMb(), row.pageSize(), row.maxPageSize(), row.previewUrlTemplate());
    }

    private String required(String value, String field, int max) {
        String text = trimToNull(value);
        if (text == null) {
            throw validation(field, "REQUIRED", field + " is required.");
        }
        if (text.length() > max) {
            throw validation(field, "MAX_LENGTH",
                    field + " may contain at most " + max + " characters.");
        }
        return text;
    }

    private String requireTimezone(String value) {
        String text = required(value, "timezone", 64);
        try {
            ZoneId.of(text);
        } catch (DateTimeException ex) {
            throw validation("timezone", "INVALID_TIMEZONE", "timezone must be a valid ZoneId.");
        }
        return text;
    }

    private String optionalEmail(String value) {
        String text = trimToNull(value);
        if (text == null) {
            return null;
        }
        if (text.length() > 320 || !EMAIL.matcher(text).matches()) {
            throw validation("adminEmail", "INVALID_EMAIL", "adminEmail must be a valid address.");
        }
        return text;
    }

    private int bounded(Integer value, String field, int min, int max) {
        if (value == null) {
            throw validation(field, "REQUIRED", field + " is required.");
        }
        if (value < min || value > max) {
            throw validation(field, "OUT_OF_RANGE",
                    field + " must be between " + min + " and " + max + ".");
        }
        return value;
    }

    /**
     * A preview template is rendered by a frontend, never fetched by the server. Only
     * http(s) is accepted, credentials are rejected, and placeholders are limited to the
     * documented set so the value stays a template rather than executable markup.
     */
    private String previewTemplate(String value) {
        String text = trimToNull(value);
        if (text == null) {
            return null;
        }
        if (text.length() > 500) {
            throw validation("previewUrlTemplate", "MAX_LENGTH",
                    "previewUrlTemplate may contain at most 500 characters.");
        }
        Matcher matcher = PLACEHOLDER.matcher(text);
        String probe = matcher.replaceAll("x");
        if (probe.contains("{") || probe.contains("}")) {
            throw validation("previewUrlTemplate", "UNKNOWN_PLACEHOLDER",
                    "Only {slug}, {locale}, {apiId} and {id} placeholders are supported.");
        }
        try {
            URI uri = URI.create(probe);
            if (uri.getScheme() == null || !SAFE_SCHEMES.contains(uri.getScheme().toLowerCase())) {
                throw validation("previewUrlTemplate", "UNSAFE_SCHEME",
                        "previewUrlTemplate must use http or https.");
            }
            if (uri.getHost() == null) {
                throw validation("previewUrlTemplate", "INVALID_URL",
                        "previewUrlTemplate must contain a valid host.");
            }
            if (uri.getUserInfo() != null) {
                throw validation("previewUrlTemplate", "CREDENTIALS_NOT_ALLOWED",
                        "previewUrlTemplate must not contain credentials.");
            }
        } catch (IllegalArgumentException ex) {
            throw validation("previewUrlTemplate", "INVALID_URL",
                    "previewUrlTemplate must be a valid URL template.");
        }
        return text;
    }

    private ApiException validation(String field, String code, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message,
                List.of(new FieldError(field, code, message)));
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private static long parseMegabytes(String value) {
        String text = value == null ? "" : value.trim().toUpperCase();
        try {
            if (text.endsWith("MB")) {
                return Long.parseLong(text.substring(0, text.length() - 2).trim());
            }
            if (text.endsWith("KB")) {
                return Math.max(1, Long.parseLong(text.substring(0, text.length() - 2).trim()) / 1024);
            }
            if (text.endsWith("GB")) {
                return Long.parseLong(text.substring(0, text.length() - 2).trim()) * 1024;
            }
            return Long.parseLong(text);
        } catch (NumberFormatException ex) {
            return 25;
        }
    }

    /** Public projection with the version used for its ETag. */
    public record PublicView(PublicSettingsResponse body, long version) {
    }
}
