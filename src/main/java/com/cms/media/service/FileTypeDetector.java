package com.cms.media.service;

import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.media.domain.MediaKind;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Content-based allowlist. SVG, HTML, XML, archives and executables are deliberately not
 * supported. A client MIME header and extension only have to agree with the detected
 * bytes; neither is trusted.
 */
@Component
public class FileTypeDetector {

    private static final int HEADER_BYTES = 64 * 1024;
    private static final Set<String> VIDEO_BRANDS = Set.of(
            "isom", "iso2", "mp41", "mp42", "avc1", "M4V ", "dash", "MSNV");

    public DetectedFile detect(Path file, String originalFilename, String suppliedContentType) {
        long size;
        try {
            size = Files.size(file);
        } catch (IOException ex) {
            throw unsupported("The uploaded file could not be inspected.");
        }
        if (size <= 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "The uploaded file is empty.");
        }
        byte[] header = header(file);
        String extension = MediaFilenames.extension(originalFilename);
        DetectedFile detected = detectMagic(file, header, extension);
        if (!detected.extension().equals(extension)
                && !(detected.mediaKind() == MediaKind.IMAGE && "jpeg".equals(extension)
                && "jpg".equals(detected.extension()))) {
            throw unsupported("File extension does not match the detected content.");
        }
        checkSuppliedMime(detected.mimeType(), suppliedContentType);
        if (detected.mediaKind() == MediaKind.IMAGE) {
            Integer width = detected.width();
            Integer height = detected.height();
            if (width == null || height == null || width <= 0 || height <= 0) {
                throw unsupported("The image dimensions could not be read; the file is malformed.");
            }
        }
        return detected;
    }

    private DetectedFile detectMagic(Path file, byte[] header, String extension) {
        if (startsWith(header, 0xFF, 0xD8, 0xFF)) {
            return image(file, "jpg", "image/jpeg", extension, Set.of("jpg", "jpeg"));
        }
        if (startsWith(header, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)) {
            return image(file, "png", "image/png", extension, Set.of("png"));
        }
        if (ascii(header, 0, 6).equals("GIF87a") || ascii(header, 0, 6).equals("GIF89a")) {
            return image(file, "gif", "image/gif", extension, Set.of("gif"));
        }
        if (ascii(header, 0, 4).equals("RIFF") && ascii(header, 8, 4).equals("WEBP")) {
            return webp(file, header, extension);
        }
        if (ascii(header, 0, 5).equals("%PDF-")) {
            return new DetectedFile(MediaKind.DOCUMENT, "application/pdf", "pdf", null, null);
        }
        if (startsWith(header, 0x50, 0x4B, 0x03, 0x04)) {
            return office(file, extension);
        }
        if (ascii(header, 0, 4).equals("RIFF") && ascii(header, 8, 4).equals("WAVE")) {
            return new DetectedFile(MediaKind.AUDIO, "audio/wav", "wav", null, null);
        }
        if (startsWith(header, 0x49, 0x44, 0x33)
                || (header.length > 1 && (header[0] & 0xFF) == 0xFF
                && (header[1] & 0xE0) == 0xE0)) {
            return new DetectedFile(MediaKind.AUDIO, "audio/mpeg", "mp3", null, null);
        }
        if (header.length >= 12 && ascii(header, 4, 4).equals("ftyp")) {
            return mp4(header, extension);
        }
        if (startsWith(header, 0x1A, 0x45, 0xDF, 0xA3)
                && ascii(header, 0, Math.min(header.length, 65536)).contains("webm")) {
            return new DetectedFile(MediaKind.VIDEO, "video/webm", "webm", null, null);
        }
        if (("txt".equals(extension) || "csv".equals(extension)) && isSafeText(header)) {
            return "csv".equals(extension)
                    ? new DetectedFile(MediaKind.DOCUMENT, "text/csv", "csv", null, null)
                    : new DetectedFile(MediaKind.DOCUMENT, "text/plain", "txt", null, null);
        }
        throw unsupported("File content is not a supported image, document, audio or video format.");
    }

    private DetectedFile image(Path file, String canonical, String mime, String extension,
                               Set<String> allowed) {
        requireExtension(extension, allowed);
        int[] dimensions = imageIoDimensions(file);
        return new DetectedFile(MediaKind.IMAGE, mime, canonical,
                dimensions == null ? null : dimensions[0],
                dimensions == null ? null : dimensions[1]);
    }

    private DetectedFile webp(Path file, byte[] header, String extension) {
        requireExtension(extension, Set.of("webp"));
        int[] dimensions = webpDimensions(header);
        return new DetectedFile(MediaKind.IMAGE, "image/webp", "webp",
                dimensions == null ? null : dimensions[0],
                dimensions == null ? null : dimensions[1]);
    }

    private DetectedFile office(Path file, String extension) {
        Set<String> allowed = Set.of("docx", "xlsx", "pptx");
        requireExtension(extension, allowed);
        String kind = officeKind(file);
        if (kind == null) {
            throw unsupported("ZIP and macro-enabled Office files are not accepted.");
        }
        return switch (kind) {
            case "docx" -> new DetectedFile(MediaKind.DOCUMENT,
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    "docx", null, null);
            case "xlsx" -> new DetectedFile(MediaKind.DOCUMENT,
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    "xlsx", null, null);
            default -> new DetectedFile(MediaKind.DOCUMENT,
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                    "pptx", null, null);
        };
    }

    private String officeKind(Path file) {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            boolean contentTypes = false;
            boolean word = false;
            boolean excel = false;
            boolean powerPoint = false;
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if ("[Content_Types].xml".equals(name)) {
                    contentTypes = true;
                }
                if (name.startsWith("word/")) {
                    word = true;
                }
                if (name.startsWith("xl/")) {
                    excel = true;
                }
                if (name.startsWith("ppt/")) {
                    powerPoint = true;
                }
                if (name.endsWith("vbaProject.bin")) {
                    return null;
                }
            }
            int kinds = (word ? 1 : 0) + (excel ? 1 : 0) + (powerPoint ? 1 : 0);
            if (!contentTypes || kinds != 1) {
                return null;
            }
            return word ? "docx" : excel ? "xlsx" : "pptx";
        } catch (IOException ex) {
            return null;
        }
    }

    private DetectedFile mp4(byte[] header, String extension) {
        String brand = ascii(header, 8, 4);
        if (brand.startsWith("M4A") || brand.startsWith("M4B")) {
            requireExtension(extension, Set.of("m4a"));
            return new DetectedFile(MediaKind.AUDIO, "audio/mp4", "m4a", null, null);
        }
        if (VIDEO_BRANDS.contains(brand)) {
            requireExtension(extension, Set.of("mp4"));
            return new DetectedFile(MediaKind.VIDEO, "video/mp4", "mp4", null, null);
        }
        throw unsupported("Unrecognized MP4 brand.");
    }

    private void checkSuppliedMime(String detected, String supplied) {
        if (supplied == null || supplied.isBlank()) {
            return;
        }
        String normalized = supplied.toLowerCase(Locale.ROOT).split(";", 2)[0].trim();
        if (normalized.isBlank() || "application/octet-stream".equals(normalized)) {
            return;
        }
        if (normalized.equals(detected)
                || ("image/jpeg".equals(detected)
                && ("image/jpg".equals(normalized) || "image/pjpeg".equals(normalized)))) {
            return;
        }
        throw unsupported("The declared MIME type does not match the file content.");
    }

    private void requireExtension(String extension, Set<String> allowed) {
        if (!allowed.contains(extension)) {
            throw unsupported("File extension does not match the detected content.");
        }
    }

    private byte[] header(Path file) {
        try (InputStream input = Files.newInputStream(file)) {
            return input.readNBytes(HEADER_BYTES);
        } catch (IOException ex) {
            throw unsupported("The uploaded file could not be inspected.");
        }
    }

    private int[] imageIoDimensions(Path file) {
        try (ImageInputStream input = ImageIO.createImageInputStream(file.toFile())) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                return new int[]{reader.getWidth(0), reader.getHeight(0)};
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException ex) {
            return null;
        }
    }

    private int[] webpDimensions(byte[] header) {
        if (header.length < 30) {
            return null;
        }
        String chunk = ascii(header, 12, 4);
        if ("VP8X".equals(chunk)) {
            int width = 1 + ((header[24] & 0xFF) | ((header[25] & 0xFF) << 8) | ((header[26] & 0xFF) << 16));
            int height = 1 + ((header[27] & 0xFF) | ((header[28] & 0xFF) << 8) | ((header[29] & 0xFF) << 16));
            return new int[]{width, height};
        }
        if ("VP8 ".equals(chunk) && header.length >= 30
                && (header[23] & 0xFF) == 0x9D && (header[24] & 0xFF) == 0x01
                && (header[25] & 0xFF) == 0x2A) {
            int width = ((header[26] & 0xFF) | ((header[27] & 0xFF) << 8)) & 0x3FFF;
            int height = ((header[28] & 0xFF) | ((header[29] & 0xFF) << 8)) & 0x3FFF;
            return new int[]{width, height};
        }
        if ("VP8L".equals(chunk) && header.length >= 25 && (header[20] & 0xFF) == 0x2F) {
            int b1 = header[21] & 0xFF;
            int b2 = header[22] & 0xFF;
            int b3 = header[23] & 0xFF;
            int b4 = header[24] & 0xFF;
            int width = 1 + ((b1 | (b2 << 8)) & 0x3FFF);
            int height = 1 + (((b2 >> 6) | (b3 << 2) | (b4 << 10)) & 0x3FFF);
            return new int[]{width, height};
        }
        return null;
    }

    private boolean isSafeText(byte[] header) {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(header)).toString();
        } catch (CharacterCodingException ex) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\u0000' || (Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t')) {
                return false;
            }
        }
        String trimmed = text.replace("\uFEFF", "").stripLeading().toLowerCase(Locale.ROOT);
        return !trimmed.startsWith("<") && !trimmed.contains("<?xml")
                && !trimmed.contains("<!doctype") && !trimmed.contains("<svg");
    }

    private boolean startsWith(byte[] bytes, int... prefix) {
        if (bytes.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if ((bytes[i] & 0xFF) != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private String ascii(byte[] bytes, int offset, int length) {
        if (bytes.length < offset + length) {
            return "";
        }
        return new String(bytes, offset, length, StandardCharsets.US_ASCII);
    }

    private ApiException unsupported(String message) {
        return new ApiException(ErrorCode.UNSUPPORTED_MEDIA_TYPE, message);
    }
}
