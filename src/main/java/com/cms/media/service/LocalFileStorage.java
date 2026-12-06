package com.cms.media.service;

import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.config.properties.MediaStorageProperties;
import com.cms.media.domain.MediaVisibility;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Managed media storage under {@code MEDIA_ROOT}: {@code public/yyyy/MM/},
 * {@code private/yyyy/MM/} and {@code .staging/}. Every path is normalized and checked
 * against the real root; symlinked directories and files are rejected.
 */
@Component
public class LocalFileStorage implements FileStorage {

    private static final Pattern EXTENSION = Pattern.compile("^[a-z0-9]{2,5}$");
    private static final Pattern WINDOWS_DRIVE = Pattern.compile("^[A-Za-z]:.*");
    private static final int BUFFER = 64 * 1024;
    private static final DateTimeFormatter YEAR = DateTimeFormatter.ofPattern("yyyy");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MM");

    private final Path root;
    private final Path realRoot;
    private final Path publicRoot;
    private final Path privateRoot;
    private final Path stagingRoot;

    public LocalFileStorage(MediaStorageProperties properties) {
        try {
            this.root = Path.of(properties.mediaRoot()).toAbsolutePath().normalize();
            Files.createDirectories(root);
            this.realRoot = root.toRealPath();
            this.publicRoot = area("public");
            this.privateRoot = area("private");
            this.stagingRoot = area(".staging");
        } catch (IOException ex) {
            throw new IllegalStateException("MEDIA_ROOT is not a usable directory.", ex);
        }
    }

    @Override
    public Path root() {
        return root;
    }

    @Override
    public StagedFile stage(InputStream input, long maxBytes) {
        Path staged = null;
        try {
            staged = Files.createTempFile(stagingRoot, "upload-", ".tmp");
            MessageDigest digest = sha256();
            long total = 0;
            byte[] buffer = new byte[BUFFER];
            try (OutputStream output = Files.newOutputStream(staged, StandardOpenOption.WRITE)) {
                int read;
                while ((read = input.read(buffer)) != -1) {
                    total += read;
                    if (total > maxBytes) {
                        throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE,
                                "The uploaded file exceeds the configured limit of "
                                        + maxBytes + " bytes.");
                    }
                    output.write(buffer, 0, read);
                    digest.update(buffer, 0, read);
                }
            }
            return new StagedFile(staged, total, HexFormat.of().formatHex(digest.digest()));
        } catch (IOException ex) {
            deleteQuietly(staged);
            throw new ApiException(ErrorCode.INTERNAL_ERROR,
                    "The uploaded file could not be stored.", null, ex);
        } catch (RuntimeException ex) {
            deleteQuietly(staged);
            throw ex;
        }
    }

    @Override
    public StoredFile commit(StagedFile staged, String extension, MediaVisibility visibility) {
        if (extension == null || !EXTENSION.matcher(extension).matches()) {
            throw new ApiException(ErrorCode.UNSUPPORTED_MEDIA_TYPE,
                    "The detected file extension is not supported.");
        }
        try {
            Path area = areaFor(visibility);
            LocalDate today = LocalDate.now(ZoneOffset.UTC);
            Path dir = directory(area, today.format(YEAR), today.format(MONTH));
            String storageFilename = UUID.randomUUID() + "." + extension;
            Path target = dir.resolve(storageFilename).normalize();
            ensureInside(area, target);
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                throw new ApiException(ErrorCode.CONFLICT, "A storage name collision occurred.");
            }
            move(staged.path(), target);
            permissions(target, visibility);
            return new StoredFile(storageFilename, relative(target), staged.sizeBytes(), staged.sha256());
        } catch (IOException ex) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR,
                    "The uploaded file could not be finalized.", null, ex);
        }
    }

    @Override
    public StoredFile relocate(String relativePath, MediaVisibility targetVisibility) {
        Path source = resolveExisting(relativePath, null);
        String filename = source.getFileName().toString();
        String[] parts = relativePath.split("/");
        if (parts.length < 4) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "The stored media path is invalid.");
        }
        try {
            Path targetArea = areaFor(targetVisibility);
            Path dir = directory(targetArea, parts[1], parts[2]);
            Path target = dir.resolve(filename).normalize();
            ensureInside(targetArea, target);
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                throw new ApiException(ErrorCode.CONFLICT, "The target media path already exists.");
            }
            move(source, target);
            permissions(target, targetVisibility);
            return new StoredFile(filename, relative(target), Files.size(target), null);
        } catch (IOException ex) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR,
                    "The media file could not be moved.", null, ex);
        }
    }

    @Override
    public Path resolveExisting(String relativePath, MediaVisibility expectedVisibility) {
        Path path = safeResolve(relativePath);
        String normalized = relative(path);
        MediaVisibility area = normalized.startsWith("public/") ? MediaVisibility.PUBLIC
                : normalized.startsWith("private/") ? MediaVisibility.PRIVATE : null;
        if (area == null) {
            throw new ApiException(ErrorCode.NOT_FOUND, "The media file was not found.");
        }
        if (expectedVisibility != null && area != expectedVisibility) {
            throw new ApiException(ErrorCode.NOT_FOUND, "The media file was not found.");
        }
        try {
            if (Files.isSymbolicLink(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                throw new ApiException(ErrorCode.NOT_FOUND, "The media file was not found.");
            }
            Path real = path.toRealPath();
            if (!real.startsWith(realRoot)) {
                throw new ApiException(ErrorCode.NOT_FOUND, "The media file was not found.");
            }
            return real;
        } catch (IOException ex) {
            throw new ApiException(ErrorCode.NOT_FOUND, "The media file was not found.", null, ex);
        }
    }

    @Override
    public void delete(String relativePath) {
        try {
            Path path = safeResolve(relativePath);
            if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                return;
            }
            if (Files.isSymbolicLink(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                throw new ApiException(ErrorCode.INTERNAL_ERROR, "Refusing to delete an unsafe media path.");
            }
            Path real = path.toRealPath();
            if (!real.startsWith(realRoot)) {
                throw new ApiException(ErrorCode.INTERNAL_ERROR, "Refusing to delete a path outside MEDIA_ROOT.");
            }
            Files.deleteIfExists(real);
        } catch (IOException ex) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR,
                    "The media file could not be removed.", null, ex);
        }
    }

    @Override
    public void deleteStaged(Path stagedPath) {
        if (stagedPath == null) {
            return;
        }
        try {
            Path normalized = stagedPath.toAbsolutePath().normalize();
            if (normalized.getParent() != null
                    && normalized.getParent().toRealPath().equals(stagingRoot)
                    && !Files.isSymbolicLink(normalized)) {
                Files.deleteIfExists(normalized);
            }
        } catch (IOException ignored) {
            // Best effort; the scheduled staging cleanup retries later.
        }
    }

    @Override
    public void copyRange(Path file, long start, long length, OutputStream output) {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            channel.position(start);
            ByteBuffer buffer = ByteBuffer.allocate(BUFFER);
            long remaining = length;
            while (remaining > 0) {
                buffer.clear();
                buffer.limit((int) Math.min(buffer.capacity(), remaining));
                int read = channel.read(buffer);
                if (read < 0) {
                    break;
                }
                output.write(buffer.array(), 0, read);
                remaining -= read;
            }
            output.flush();
        } catch (IOException ex) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR,
                    "The media file could not be streamed.", null, ex);
        }
    }

    @Override
    public List<ManagedFile> managedFiles() {
        List<ManagedFile> files = new ArrayList<>();
        for (Path area : List.of(publicRoot, privateRoot)) {
            try (Stream<Path> walk = Files.walk(area)) {
                walk.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                        .filter(path -> !Files.isSymbolicLink(path))
                        .forEach(path -> files.add(new ManagedFile(path, relative(path), modified(path))));
            } catch (IOException ex) {
                throw new ApiException(ErrorCode.INTERNAL_ERROR,
                        "The media storage could not be inspected.", null, ex);
            }
        }
        return files;
    }

    @Override
    public List<Path> stagingFiles() {
        try (Stream<Path> list = Files.list(stagingRoot)) {
            return list.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    .filter(path -> !Files.isSymbolicLink(path))
                    .toList();
        } catch (IOException ex) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR,
                    "The staging directory could not be inspected.", null, ex);
        }
    }

    private Path area(String name) throws IOException {
        Path path = root.resolve(name).normalize();
        if (!path.startsWith(root)) {
            throw new IOException("Media area escapes MEDIA_ROOT.");
        }
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(path)) {
            throw new IOException("Media area must not be a symbolic link.");
        }
        Files.createDirectories(path);
        Path real = path.toRealPath();
        if (!real.startsWith(realRoot)) {
            throw new IOException("Media area escapes MEDIA_ROOT.");
        }
        return real;
    }

    private Path areaFor(MediaVisibility visibility) {
        return visibility == MediaVisibility.PUBLIC ? publicRoot : privateRoot;
    }

    private Path directory(Path area, String year, String month) throws IOException {
        if (!year.matches("\\d{4}") || !month.matches("\\d{2}")) {
            throw new IOException("Invalid media date directory.");
        }
        Path yearDir = area.resolve(year);
        if (Files.exists(yearDir, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(yearDir)) {
            throw new IOException("Media directory must not be a symbolic link.");
        }
        Files.createDirectories(yearDir);
        if (!yearDir.toRealPath().startsWith(area)) {
            throw new IOException("Media directory escapes its area.");
        }
        Path monthDir = yearDir.resolve(month);
        if (Files.exists(monthDir, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(monthDir)) {
            throw new IOException("Media directory must not be a symbolic link.");
        }
        Files.createDirectories(monthDir);
        if (!monthDir.toRealPath().startsWith(area)) {
            throw new IOException("Media directory escapes its area.");
        }
        return monthDir;
    }

    private Path safeResolve(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            throw new ApiException(ErrorCode.NOT_FOUND, "The media file was not found.");
        }
        String portable = relativePath.replace('\\', '/');
        if (portable.startsWith("/") || WINDOWS_DRIVE.matcher(portable).matches()
                || portable.contains("../") || portable.startsWith("..")
                || portable.contains("/..")) {
            throw new ApiException(ErrorCode.NOT_FOUND, "The media file was not found.");
        }
        Path relative;
        try {
            relative = Path.of(portable).normalize();
        } catch (RuntimeException ex) {
            throw new ApiException(ErrorCode.NOT_FOUND, "The media file was not found.");
        }
        if (relative.isAbsolute() || relative.startsWith("..")) {
            throw new ApiException(ErrorCode.NOT_FOUND, "The media file was not found.");
        }
        Path resolved = root.resolve(relative).normalize();
        ensureInside(root, resolved);
        String normalized = relative(resolved);
        if (!normalized.startsWith("public/") && !normalized.startsWith("private/")) {
            throw new ApiException(ErrorCode.NOT_FOUND, "The media file was not found.");
        }
        return resolved;
    }

    private String relative(Path path) {
        return root.relativize(path).toString().replace('\\', '/');
    }

    private void move(Path source, Path target) throws IOException {
        ensureInside(root, target);
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(source, target);
        } catch (FileAlreadyExistsException ex) {
            throw new ApiException(ErrorCode.CONFLICT, "The target media path already exists.");
        }
    }

    /** Public files need web-server read access; private files stay owner-only where POSIX applies. */
    private void permissions(Path path, MediaVisibility visibility) {
        try {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(
                    visibility == MediaVisibility.PUBLIC ? "rw-r--r--" : "rw-------"));
        } catch (UnsupportedOperationException | IOException ignored) {
            // Windows ACLs follow the service account and deployment guidance in MEDIA.md.
        }
    }

    private void ensureInside(Path allowedRoot, Path path) {
        if (!path.normalize().startsWith(allowedRoot.normalize())) {
            throw new ApiException(ErrorCode.NOT_FOUND, "The media path is outside the storage root.");
        }
    }

    private Instant modified(Path path) {
        try {
            return Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toInstant();
        } catch (IOException ex) {
            return Instant.EPOCH;
        }
    }

    private MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable.", ex);
        }
    }

    private void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // Scheduled staging cleanup will retry.
        }
    }
}
