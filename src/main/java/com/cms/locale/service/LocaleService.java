package com.cms.locale.service;

import com.cms.common.event.Events;
import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.common.response.FieldError;
import com.cms.locale.domain.Locale;
import com.cms.locale.dto.CreateLocaleRequest;
import com.cms.locale.dto.LocaleResponse;
import com.cms.locale.repository.LocaleAdminRepository;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Locale administration and the public fallback resolver. Codes are immutable natural
 * keys. Fallback graphs are checked before every write; a disabled locale is never
 * selected for public delivery and can never be used to create new entries.
 */
@Service
public class LocaleService {

    private static final Pattern CODE = Pattern.compile("^[a-z]{2,3}(-[A-Za-z0-9]{1,8})*$");
    private static final Set<String> PATCH_FIELDS = Set.of("label", "direction", "fallback", "enabled");
    private static final int MAX_CHAIN = 8;

    private final LocaleAdminRepository locales;
    private final LocaleSettingsPort settings;
    private final LocaleReferenceCounter references;
    private final Events events;

    public LocaleService(LocaleAdminRepository locales, LocaleSettingsPort settings,
                         LocaleReferenceCounter references, Events events) {
        this.locales = locales;
        this.settings = settings;
        this.references = references;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public List<LocaleResponse> list() {
        return locales.findAllByOrderByPositionAscCodeAsc().stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public List<LocaleResponse> publicList() {
        return locales.findByEnabledTrueOrderByPositionAscCodeAsc().stream().map(this::toResponse).toList();
    }

    @Transactional
    public LocaleResponse create(CreateLocaleRequest request) {
        String code = request.code().trim();
        validateCode(code);
        if (locales.existsById(code)) {
            throw new ApiException(ErrorCode.DUPLICATE_KEY, "Locale '" + code + "' already exists.");
        }
        String label = requireLabel(request.label());
        String direction = requireDirection(request.direction());
        String fallback = trimToNull(request.fallback());
        validateFallback(code, fallback);
        boolean enabled = request.enabled() == null || request.enabled();
        Locale locale = new Locale(code, label, direction, fallback, enabled, locales.maxPosition() + 1);
        try {
            locales.saveAndFlush(locale);
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(ErrorCode.DUPLICATE_KEY, "Locale '" + code + "' already exists.");
        }
        events.record("locale.created", "locale", code, "Locale " + code + " created");
        return toResponse(locale);
    }

    @Transactional
    public LocaleResponse update(String code, JsonNode body) {
        Locale locale = locales.findForUpdate(code)
                .orElseThrow(() -> notFound(code));
        if (body == null || !body.isObject()) {
            throw new ApiException(ErrorCode.MALFORMED_REQUEST, "The locale patch must be a JSON object.");
        }
        body.fieldNames().forEachRemaining(field -> {
            if (!PATCH_FIELDS.contains(field)) {
                throw validation(field, "UNKNOWN_FIELD", "This field cannot be updated.");
            }
        });

        String label = locale.getLabel();
        String direction = locale.getDirection();
        String fallback = locale.getFallbackCode();
        boolean enabled = locale.isEnabled();

        if (body.has("label")) {
            label = requireLabel(text(body.get("label"), "label"));
        }
        if (body.has("direction")) {
            direction = requireDirection(text(body.get("direction"), "direction"));
        }
        if (body.has("fallback")) {
            JsonNode value = body.get("fallback");
            fallback = value == null || value.isNull() ? null : trimToNull(text(value, "fallback"));
            validateFallback(code, fallback);
        }
        if (body.has("enabled")) {
            JsonNode value = body.get("enabled");
            if (value == null || !value.isBoolean()) {
                throw validation("enabled", "BOOLEAN_REQUIRED", "enabled must be true or false.");
            }
            enabled = value.booleanValue();
        }

        locale.describe(label, direction);
        locale.changeFallback(fallback);
        locale.changeEnabled(enabled);
        locales.saveAndFlush(locale);
        events.record("locale.updated", "locale", code, "Locale " + code + " updated");
        return toResponse(locale);
    }

    /**
     * Deletion is guarded by the settings singleton, references from entries and the
     * reverse fallback graph. The row lock serialises concurrent updates/deletions.
     */
    @Transactional
    public void delete(String code) {
        Locale locale = locales.findForUpdate(code)
                .orElseThrow(() -> notFound(code));
        LocaleSettingsPort.LocaleDefaults defaults = settings.defaults();
        if (code.equals(defaults.defaultLocale()) || code.equals(defaults.fallbackLocale())) {
            throw new ApiException(ErrorCode.CONFLICT,
                    "Locale '" + code + "' is the configured default or fallback locale.");
        }
        long entries = references.count(code);
        if (entries > 0) {
            throw new ApiException(ErrorCode.CONFLICT,
                    "Locale '" + code + "' is still used by " + entries + " entry or entries.");
        }
        if (locales.existsByFallbackCode(code)) {
            throw new ApiException(ErrorCode.CONFLICT,
                    "Locale '" + code + "' is the fallback of another locale.");
        }
        try {
            locales.delete(locale);
            locales.flush();
            events.record("locale.deleted", "locale", code, "Locale " + code + " deleted");
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(ErrorCode.CONFLICT,
                    "Locale '" + code + "' is still referenced and cannot be deleted.");
        }
    }

    /**
     * Ordered, cycle-safe public fallback chain. The first entry is the requested (or
     * default) locale; later entries are only considered when a document is missing.
     */
    @Transactional(readOnly = true)
    public List<String> publicFallbackChain(String requested) {
        LocaleSettingsPort.LocaleDefaults defaults = settings.defaults();
        String start;
        if (StringUtils.hasText(requested)) {
            String wanted = requested.trim();
            Locale locale = locales.findById(wanted).orElseThrow(() -> notFound(wanted));
            if (!locale.isEnabled()) {
                throw notFound(wanted);
            }
            start = wanted;
        } else {
            start = firstEnabled(defaults.defaultLocale(),
                    defaults.fallbackLocale(),
                    locales.findByEnabledTrueOrderByPositionAscCodeAsc().stream()
                            .map(Locale::getCode).findFirst().orElse(null));
        }

        List<String> chain = new ArrayList<>();
        Set<String> visited = new LinkedHashSet<>();
        appendChain(start, chain, visited);
        // Settings defaults are a final safety net when no locale declares a fallback.
        appendChain(defaults.fallbackLocale(), chain, visited);
        appendChain(defaults.defaultLocale(), chain, visited);
        if (chain.isEmpty()) {
            throw new ApiException(ErrorCode.NOT_FOUND, "No enabled locale is configured.");
        }
        return List.copyOf(chain);
    }

    @Transactional(readOnly = true)
    public String publicCollectionLocale(String requested) {
        return publicFallbackChain(requested).getFirst();
    }

    private void appendChain(String start, List<String> chain, Set<String> visited) {
        String current = start;
        int hops = 0;
        while (StringUtils.hasText(current) && chain.size() < MAX_CHAIN && hops < MAX_CHAIN) {
            if (!visited.add(current)) {
                return;
            }
            Optional<Locale> found = locales.findById(current);
            if (found.isEmpty()) {
                return;
            }
            Locale locale = found.get();
            if (locale.isEnabled()) {
                chain.add(locale.getCode());
            }
            current = locale.getFallbackCode();
            hops++;
        }
    }

    private String firstEnabled(String... candidates) {
        for (String candidate : candidates) {
            if (!StringUtils.hasText(candidate)) {
                continue;
            }
            Optional<Locale> locale = locales.findById(candidate);
            if (locale.isPresent() && locale.get().isEnabled()) {
                return candidate;
            }
        }
        return null;
    }

    /** Rejects an unknown or disabled locale for settings and menu writes. */
    @Transactional(readOnly = true)
    public void requireEnabledLocale(String code, String field) {
        Optional<Locale> locale = locales.findById(code);
        if (locale.isEmpty()) {
            throw validation(field, "UNKNOWN_LOCALE", "Locale '" + code + "' does not exist.");
        }
        if (!locale.get().isEnabled()) {
            throw validation(field, "LOCALE_DISABLED", "Locale '" + code + "' is disabled.");
        }
    }

    /**
     * The settings default/fallback pair adds one edge to the locale fallback graph.
     * Reject the pair when that edge would close a cycle (identical codes are allowed,
     * as seeded by V1) or when either locale is disabled.
     */
    @Transactional(readOnly = true)
    public void requireSafeSettingsFallback(String defaultLocale, String fallbackLocale) {
        if (defaultLocale.equals(fallbackLocale)) {
            return;
        }
        Set<String> visited = new LinkedHashSet<>();
        String current = fallbackLocale;
        int hops = 0;
        while (StringUtils.hasText(current) && hops++ < 32) {
            if (!visited.add(current)) {
                return;
            }
            if (current.equals(defaultLocale)) {
                throw validation("fallbackLocale", "FALLBACK_CYCLE",
                        "The settings fallback would create a locale fallback cycle.");
            }
            Optional<Locale> locale = locales.findById(current);
            if (locale.isEmpty()) {
                return;
            }
            current = locale.get().getFallbackCode();
        }
    }

    private void validateFallback(String code, String fallback) {
        if (fallback == null) {
            return;
        }
        if (fallback.equals(code)) {
            throw validation("fallback", "SELF_FALLBACK", "A locale cannot fall back to itself.");
        }
        Optional<Locale> target = locales.findById(fallback);
        if (target.isEmpty()) {
            throw validation("fallback", "UNKNOWN_LOCALE", "Fallback locale '" + fallback + "' does not exist.");
        }
        Set<String> visited = new LinkedHashSet<>();
        String current = fallback;
        int hops = 0;
        while (StringUtils.hasText(current) && hops++ < 32) {
            if (!visited.add(current)) {
                throw validation("fallback", "FALLBACK_CYCLE", "The fallback chain contains a cycle.");
            }
            if (current.equals(code)) {
                throw validation("fallback", "FALLBACK_CYCLE", "The fallback chain would create a cycle.");
            }
            Optional<Locale> locale = locales.findById(current);
            if (locale.isEmpty()) {
                break;
            }
            current = locale.get().getFallbackCode();
        }
    }

    private void validateCode(String code) {
        if (!CODE.matcher(code).matches()) {
            throw validation("code", "INVALID_LOCALE_CODE",
                    "Locale codes must look like en, fa-IR or zh-Hant.");
        }
    }

    private String requireLabel(String value) {
        String label = trimToNull(value);
        if (label == null) {
            throw validation("label", "REQUIRED", "A locale label is required.");
        }
        if (label.length() > 80) {
            throw validation("label", "MAX_LENGTH", "A locale label may contain at most 80 characters.");
        }
        return label;
    }

    private String requireDirection(String value) {
        String direction = trimToNull(value);
        if (!"ltr".equals(direction) && !"rtl".equals(direction)) {
            throw validation("direction", "INVALID_DIRECTION", "Direction must be 'ltr' or 'rtl'.");
        }
        return direction;
    }

    private String text(JsonNode value, String field) {
        if (value == null || !value.isTextual()) {
            throw validation(field, "TEXT_REQUIRED", field + " must be a string.");
        }
        return value.textValue();
    }

    private LocaleResponse toResponse(Locale locale) {
        return new LocaleResponse(locale.getCode(), locale.getLabel(), locale.getDirection(),
                locale.getFallbackCode(), locale.isEnabled());
    }

    private ApiException notFound(String code) {
        return new ApiException(ErrorCode.NOT_FOUND, "Locale '" + code + "' was not found.");
    }

    private ApiException validation(String field, String code, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message,
                List.of(new FieldError(field, code, message)));
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
