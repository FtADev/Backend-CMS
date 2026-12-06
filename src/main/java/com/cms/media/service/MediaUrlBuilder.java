package com.cms.media.service;

import com.cms.config.properties.MediaStorageProperties;
import com.cms.media.domain.MediaAsset;
import com.cms.media.domain.MediaVisibility;
import org.springframework.stereotype.Component;

/** Public URL only for public, non-deleted assets. Never a filesystem path. */
@Component
public class MediaUrlBuilder {

    private final String publicBaseUrl;

    public MediaUrlBuilder(MediaStorageProperties properties) {
        String base = properties.publicBaseUrl() == null ? "/media" : properties.publicBaseUrl().trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        this.publicBaseUrl = base.isBlank() ? "/media" : base;
    }

    public String url(MediaAsset asset) {
        if (asset == null || asset.isDeleted() || asset.getVisibility() != MediaVisibility.PUBLIC) {
            return null;
        }
        String relative = asset.getRelativePath();
        if (!relative.startsWith("public/")) {
            return null;
        }
        return publicBaseUrl + "/" + relative.substring("public/".length());
    }
}
