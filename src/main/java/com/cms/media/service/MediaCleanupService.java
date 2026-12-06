package com.cms.media.service;

import com.cms.config.properties.MediaProperties;
import com.cms.media.domain.MediaAsset;
import com.cms.media.repository.MediaAssetRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

/**
 * Conservative cleanup: staging files older than the retention threshold, and final files
 * with no database row older than the orphan threshold. It never deletes a file merely
 * because no entry references it, and never walks outside the managed public/private
 * subtrees.
 */
@Component
public class MediaCleanupService {

    private static final Logger log = LoggerFactory.getLogger(MediaCleanupService.class);

    private final FileStorage storage;
    private final MediaAssetRepository assets;
    private final MediaProperties properties;

    public MediaCleanupService(FileStorage storage, MediaAssetRepository assets,
                               MediaProperties properties) {
        this.storage = storage;
        this.assets = assets;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${cms.media.cleanup.interval-ms:21600000}")
    public void scheduledCleanup() {
        if (properties.cleanup().enabled()) {
            cleanup(Instant.now());
        }
    }

    public CleanupResult cleanup(Instant now) {
        int staging = cleanStaging(now);
        int orphans = cleanOrphans(now);
        int missing = reportMissingFiles();
        if (staging > 0 || orphans > 0 || missing > 0) {
            log.info("media_cleanup stagingRemoved={} orphanFilesRemoved={} rowsMissingFiles={}",
                    staging, orphans, missing);
        }
        return new CleanupResult(staging, orphans, missing);
    }

    private int cleanStaging(Instant now) {
        int removed = 0;
        Instant threshold = now.minus(properties.cleanup().stagingRetention());
        for (Path path : storage.stagingFiles()) {
            try {
                if (Files.getLastModifiedTime(path).toInstant().isBefore(threshold)) {
                    storage.deleteStaged(path);
                    removed++;
                }
            } catch (IOException ex) {
                log.warn("media_cleanup staging_stat_failed");
            }
        }
        return removed;
    }

    private int cleanOrphans(Instant now) {
        int removed = 0;
        Instant threshold = now.minus(properties.cleanup().orphanRetention());
        for (FileStorage.ManagedFile file : storage.managedFiles()) {
            if (file.modifiedAt().isAfter(threshold)
                    || assets.existsByRelativePathAndDeletedAtIsNull(file.relativePath())) {
                continue;
            }
            try {
                storage.delete(file.relativePath());
                removed++;
            } catch (RuntimeException ex) {
                log.warn("media_cleanup orphan_delete_failed path={} message={}",
                        file.relativePath(), ex.getMessage());
            }
        }
        return removed;
    }

    private int reportMissingFiles() {
        int missing = 0;
        List<MediaAsset> active = assets.findAll().stream()
                .filter(asset -> !asset.isDeleted())
                .toList();
        for (MediaAsset asset : active) {
            try {
                storage.resolveExisting(asset.getRelativePath(), asset.getVisibility());
            } catch (RuntimeException ex) {
                missing++;
                log.warn("media_file_missing assetId={} relativePath={}",
                        asset.getId(), asset.getRelativePath());
            }
        }
        return missing;
    }

    public record CleanupResult(int stagingRemoved, int orphanFilesRemoved,
                                int rowsMissingFiles) {
    }
}
