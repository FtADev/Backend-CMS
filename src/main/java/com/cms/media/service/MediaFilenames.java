package com.cms.media.service;

import java.util.Locale;

/** Display-only filename handling. This never influences the storage path. */
public final class MediaFilenames {

    private MediaFilenames() {
    }

    public static String displayName(String raw) {
        if (raw == null || raw.isBlank()) {
            return "file";
        }
        String portable = raw.replace('\\', '/');
        int slash = portable.lastIndexOf('/');
        String name = slash >= 0 ? portable.substring(slash + 1) : portable;
        name = name.replaceAll("[\\p{Cntrl}]", "").trim();
        if (name.isBlank() || ".".equals(name) || "..".equals(name)) {
            return "file";
        }
        if (name.length() <= 255) {
            return name;
        }
        int dot = name.lastIndexOf('.');
        String suffix = dot > 0 && name.length() - dot <= 10 ? name.substring(dot) : "";
        return name.substring(0, 255 - suffix.length()) + suffix;
    }

    public static String extension(String raw) {
        String name = displayName(raw);
        int dot = name.lastIndexOf('.');
        if (dot < 1 || dot == name.length() - 1) {
            return "";
        }
        String extension = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        return extension.matches("[a-z0-9]{1,8}") ? extension : "";
    }
}
