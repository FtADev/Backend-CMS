package com.cms.common.event;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Recursive metadata sanitizer used before anything is persisted or delivered. It removes
 * sensitive keys, bounds depth/size/lengths, and never keeps request bodies. Sharing it
 * between the audit log and webhooks keeps both consumers equally strict.
 */
public final class MetadataRedactor {

    public static final int MAX_DEPTH = 4;
    public static final int MAX_ENTRIES = 50;
    public static final int MAX_STRING = 500;
    public static final int MAX_LIST = 20;

    private static final Set<String> SENSITIVE = Set.of(
            "password", "passwd", "pwd", "token", "accesstoken", "refreshtoken", "idtoken",
            "secret", "clientsecret", "authorization", "auth", "cookie", "setcookie",
            "credential", "credentials", "privatekey", "accesskey", "apikey", "signature",
            "session", "sessionid", "bearer", "x-forma-signature");

    private MetadataRedactor() {
    }

    public static Map<String, Object> redact(Map<String, Object> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        int count = 0;
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            if (count++ >= MAX_ENTRIES) {
                break;
            }
            String key = entry.getKey();
            if (key == null || isSensitive(key)) {
                continue;
            }
            Object value = sanitize(entry.getValue(), 1);
            if (value != null) {
                result.put(key, value);
            }
        }
        return result;
    }

    public static boolean isSensitive(String key) {
        String normalized = key.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
        for (String marker : SENSITIVE) {
            if (normalized.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    private static Object sanitize(Object value, int depth) {
        if (value == null) {
            return null;
        }
        if (depth > MAX_DEPTH) {
            return null;
        }
        if (value instanceof CharSequence text) {
            String string = text.toString();
            return string.length() <= MAX_STRING ? string : string.substring(0, MAX_STRING);
        }
        if (value instanceof Number || value instanceof Boolean) {
            return value;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> nested = new LinkedHashMap<>();
            int count = 0;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (count++ >= MAX_ENTRIES || entry.getKey() == null) {
                    break;
                }
                String key = entry.getKey().toString();
                if (isSensitive(key)) {
                    continue;
                }
                Object sanitized = sanitize(entry.getValue(), depth + 1);
                if (sanitized != null) {
                    nested.put(key, sanitized);
                }
            }
            return nested.isEmpty() ? null : nested;
        }
        if (value instanceof Iterable<?> iterable) {
            List<Object> list = new ArrayList<>();
            for (Object element : iterable) {
                if (list.size() >= MAX_LIST) {
                    break;
                }
                Object sanitized = sanitize(element, depth + 1);
                if (sanitized != null) {
                    list.add(sanitized);
                }
            }
            return list;
        }
        if (value.getClass().isArray() && !value.getClass().getComponentType().isPrimitive()) {
            return sanitize(java.util.Arrays.asList((Object[]) value), depth);
        }
        return null;
    }
}
