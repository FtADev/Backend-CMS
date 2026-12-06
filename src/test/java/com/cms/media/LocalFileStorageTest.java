package com.cms.media;

import com.cms.common.exception.ApiException;
import com.cms.config.properties.MediaStorageProperties;
import com.cms.media.domain.MediaVisibility;
import com.cms.media.service.FileStorage;
import com.cms.media.service.LocalFileStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalFileStorageTest {

    @TempDir
    Path temp;

    @Test
    void storesUuidNamesUnderDateAndSeparatesPublicFromPrivate() {
        LocalFileStorage storage = new LocalFileStorage(
                new MediaStorageProperties(temp.resolve("root").toString(), null));
        FileStorage.StagedFile staged = storage.stage(
                new ByteArrayInputStream("private bytes".getBytes(StandardCharsets.UTF_8)), 100);
        FileStorage.StoredFile stored = storage.commit(staged, "txt", MediaVisibility.PRIVATE);

        assertThat(stored.relativePath()).matches("private/\\d{4}/\\d{2}/[0-9a-f-]+\\.txt");
        assertThat(stored.storageFilename()).matches("[0-9a-f-]+\\.txt");
        assertThat(storage.resolveExisting(stored.relativePath(), MediaVisibility.PRIVATE))
                .isRegularFile();

        FileStorage.StagedFile publicStage = storage.stage(
                new ByteArrayInputStream("public bytes".getBytes(StandardCharsets.UTF_8)), 100);
        FileStorage.StoredFile published = storage.commit(publicStage, "txt", MediaVisibility.PUBLIC);
        assertThat(published.relativePath()).startsWith("public/");
        assertThatThrownBy(() -> storage.resolveExisting(published.relativePath(),
                MediaVisibility.PRIVATE)).isInstanceOf(ApiException.class);
    }

    @Test
    void rejectsTraversalAbsoluteWindowsAndSymlinkEscapes() throws Exception {
        LocalFileStorage storage = new LocalFileStorage(
                new MediaStorageProperties(temp.resolve("root").toString(), null));
        for (String path : new String[]{"../../etc/passwd", "..\\windows\\x", "/etc/passwd",
                "C:/windows/x", "private/../../x", "public/../private"}) {
            assertThatThrownBy(() -> storage.resolveExisting(path, null))
                    .as(path)
                    .isInstanceOf(ApiException.class);
        }

        Path outside = temp.resolve("outside.txt");
        Files.writeString(outside, "outside");
        Path link = storage.root().resolve("private/link.txt");
        try {
            Files.createSymbolicLink(link, outside);
        } catch (UnsupportedOperationException | java.nio.file.FileSystemException ex) {
            return; // Windows without symlink privilege; covered where supported.
        }
        assertThatThrownBy(() -> storage.resolveExisting("private/link.txt", null))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void cleansStagingFilesAndStreamsOnlyTheRequestedRange() throws Exception {
        LocalFileStorage storage = new LocalFileStorage(
                new MediaStorageProperties(temp.resolve("root").toString(), null));
        FileStorage.StagedFile staged = storage.stage(
                new ByteArrayInputStream("0123456789".getBytes(StandardCharsets.UTF_8)), 100);
        FileStorage.StoredFile stored = storage.commit(staged, "txt", MediaVisibility.PRIVATE);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        storage.copyRange(storage.resolveExisting(stored.relativePath(), null), 2, 4, output);
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("2345");

        FileStorage.StagedFile abandoned = storage.stage(
                new ByteArrayInputStream("x".getBytes(StandardCharsets.UTF_8)), 100);
        assertThat(storage.stagingFiles()).contains(abandoned.path());
        storage.deleteStaged(abandoned.path());
        assertThat(storage.stagingFiles()).doesNotContain(abandoned.path());

        storage.delete(stored.relativePath());
        assertThatThrownBy(() -> storage.resolveExisting(stored.relativePath(), null))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void enforcesTheConfiguredLimitWhileStreaming() {
        LocalFileStorage storage = new LocalFileStorage(
                new MediaStorageProperties(temp.resolve("root").toString(), null));
        assertThatThrownBy(() -> storage.stage(
                new ByteArrayInputStream("12345".getBytes(StandardCharsets.UTF_8)), 4))
                .isInstanceOf(ApiException.class);
    }
}
