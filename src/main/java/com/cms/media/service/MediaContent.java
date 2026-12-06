package com.cms.media.service;

import com.cms.media.domain.MediaVisibility;

import java.nio.file.Path;

/** Internal streaming details; the controller never serializes the path. */
public record MediaContent(Path path, String mimeType, String filename,
                           long sizeBytes, MediaVisibility visibility) {
}
