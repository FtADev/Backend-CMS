package com.cms.media.service;

import com.cms.media.domain.MediaKind;

/** Result of content-based detection, never of the client filename or MIME header. */
public record DetectedFile(MediaKind mediaKind, String mimeType, String extension,
                           Integer width, Integer height) {
}
