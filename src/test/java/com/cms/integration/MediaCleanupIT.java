package com.cms.integration;

import com.cms.media.service.FileStorage;
import com.cms.media.service.MediaCleanupService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class MediaCleanupIT extends AbstractIntegrationTest {

    @Autowired
    private MediaCleanupService cleanup;

    @Autowired
    private FileStorage storage;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void removesOnlyOldStagingAndUnreferencedFinalFilesAndReportsMissingRows() throws Exception {
        Path orphan = storage.root().resolve("public/2020/01/orphan-" + UUID.randomUUID() + ".png");
        Files.createDirectories(orphan.getParent());
        Files.writeString(orphan, "orphan", StandardCharsets.UTF_8);
        Files.setLastModifiedTime(orphan, FileTime.from(Instant.now().minus(8, ChronoUnit.DAYS)));

        Path staging = Files.createTempFile(storage.root().resolve(".staging"), "old-", ".tmp");
        Files.writeString(staging, "staged", StandardCharsets.UTF_8);
        Files.setLastModifiedTime(staging, FileTime.from(Instant.now().minus(2, ChronoUnit.DAYS)));

        UUID missing = UUID.randomUUID();
        jdbcTemplate.update("""
                        insert into media_assets
                            (id, original_filename, storage_filename, relative_path, size_bytes,
                             mime_type, media_type, visibility, checksum_sha256)
                        values (?, 'missing.png', ?, ?, 1, 'image/png', 'IMAGE', 'PRIVATE', ?)
                        """,
                missing, missing + ".png", "private/2020/01/" + missing + ".png", "b".repeat(64));

        try {
            MediaCleanupService.CleanupResult result = cleanup.cleanup(Instant.now());
            assertThat(result.stagingRemoved()).isGreaterThanOrEqualTo(1);
            assertThat(result.orphanFilesRemoved()).isGreaterThanOrEqualTo(1);
            assertThat(result.rowsMissingFiles()).isGreaterThanOrEqualTo(1);
            assertThat(orphan).doesNotExist();
            assertThat(staging).doesNotExist();
            assertThat(jdbcTemplate.queryForObject(
                    "select count(*) from media_assets where id = ?", Integer.class, missing))
                    .isEqualTo(1);
        } finally {
            jdbcTemplate.update("delete from media_assets where id = ?", missing);
            Files.deleteIfExists(orphan);
            Files.deleteIfExists(staging);
        }
    }
}
