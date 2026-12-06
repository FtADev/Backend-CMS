package com.cms.media.service;

import com.cms.media.domain.MediaVisibility;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

/**
 * Filesystem boundary. Implementations must never expose absolute paths outside this
 * interface, must keep every path under the configured root, and must never use an
 * uploaded filename as a storage path.
 */
public interface FileStorage {

    StagedFile stage(InputStream input, long maxBytes);

    StoredFile commit(StagedFile staged, String extension, MediaVisibility visibility);

    StoredFile relocate(String relativePath, MediaVisibility targetVisibility);

    Path resolveExisting(String relativePath, MediaVisibility expectedVisibility);

    void delete(String relativePath);

    void deleteStaged(Path stagedPath);

    void copyRange(Path file, long start, long length, OutputStream output);

    List<ManagedFile> managedFiles();

    List<Path> stagingFiles();

    Path root();

    record StagedFile(Path path, long sizeBytes, String sha256) {
    }

    record StoredFile(String storageFilename, String relativePath, long sizeBytes, String sha256) {
    }

    record ManagedFile(Path path, String relativePath, Instant modifiedAt) {
    }
}
