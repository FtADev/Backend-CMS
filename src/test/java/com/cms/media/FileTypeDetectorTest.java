package com.cms.media;

import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.media.domain.MediaKind;
import com.cms.media.service.DetectedFile;
import com.cms.media.service.FileTypeDetector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileTypeDetectorTest {

    private final FileTypeDetector detector = new FileTypeDetector();

    @TempDir
    Path temp;

    @Test
    void acceptsTheSupportedImageDocumentAudioAndVideoMatrix() throws Exception {
        assertThat(detect(image("png", "PNG"), "a.png", "image/png").mediaKind())
                .isEqualTo(MediaKind.IMAGE);
        assertThat(detect(image("jpg", "JPG"), "a.jpeg", "image/jpeg").extension()).isEqualTo("jpg");
        assertThat(detect(image("gif", "GIF"), "a.gif", "image/gif").mediaKind())
                .isEqualTo(MediaKind.IMAGE);
        DetectedFile webp = detect(webp(), "a.webp", "image/webp");
        assertThat(webp.width()).isEqualTo(7);
        assertThat(webp.height()).isEqualTo(4);
        assertThat(detect(bytes("%PDF-1.7\nbody"), "a.pdf", "application/pdf").mediaKind())
                .isEqualTo(MediaKind.DOCUMENT);
        assertThat(detect(bytes("plain text"), "a.txt", "text/plain").mimeType())
                .isEqualTo("text/plain");
        assertThat(detect(bytes("a,b\n1,2"), "a.csv", "text/csv").mimeType())
                .isEqualTo("text/csv");
        assertThat(detect(office("word/"), "a.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document").extension())
                .isEqualTo("docx");
        assertThat(detect(bytes("ID3payload"), "a.mp3", "audio/mpeg").mediaKind())
                .isEqualTo(MediaKind.AUDIO);
        assertThat(detect(wav(), "a.wav", "audio/wav").mediaKind()).isEqualTo(MediaKind.AUDIO);
        assertThat(detect(mp4(), "a.mp4", "video/mp4").mediaKind()).isEqualTo(MediaKind.VIDEO);
        assertThat(detect(webm(), "a.webm", "video/webm").mediaKind()).isEqualTo(MediaKind.VIDEO);
    }

    @Test
    void rejectsMismatchedExtensionsAndSpoofedMimeHeaders() throws Exception {
        assertThatThrownBy(() -> detect(image("png", "PNG"), "a.jpg", "image/jpeg"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
        assertThatThrownBy(() -> detect(image("png", "PNG"), "a.png", "text/html"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
        assertThatThrownBy(() -> detect(bytes("<html><body>x</body></html>"), "a.txt", "text/plain"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
        assertThatThrownBy(() -> detect(bytes("<svg xmlns=\"http://www.w3.org/2000/svg\"/>"),
                "a.png", "image/png"))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void rejectsEmptyTruncatedAndUnsupportedFiles() throws Exception {
        assertThatThrownBy(() -> detect(bytes(""), "a.png", "image/png"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> detect(new byte[]{(byte) 0x89, 'P', 'N', 'G'},
                "a.png", "image/png"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
        assertThatThrownBy(() -> detect(bytes("MZ executable"), "a.exe", "application/octet-stream"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
    }

    @Test
    void rejectsMacroEnabledOfficeArchivesAndAmbiguousZips() throws Exception {
        assertThatThrownBy(() -> detect(office("word/vbaProject.bin"), "a.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> detect(office("word/"), "a.pdf", "application/pdf"))
                .isInstanceOf(ApiException.class);
    }

    private DetectedFile detect(byte[] bytes, String name, String mime) throws Exception {
        Path file = temp.resolve("detect-" + Math.abs(name.hashCode()) + "-" + bytes.length);
        Files.write(file, bytes);
        return detector.detect(file, name, mime);
    }

    private byte[] image(String format, String ignored) throws Exception {
        BufferedImage image = new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        assertThat(ImageIO.write(image, format, output)).isTrue();
        return output.toByteArray();
    }

    private byte[] webp() {
        byte[] bytes = new byte[30];
        put(bytes, 0, "RIFF");
        put(bytes, 8, "WEBP");
        put(bytes, 12, "VP8X");
        bytes[20] = 0;
        bytes[24] = 6;  // width - 1 = 6
        bytes[27] = 3;  // height - 1 = 3
        return bytes;
    }

    private byte[] wav() {
        byte[] bytes = new byte[44];
        put(bytes, 0, "RIFF");
        put(bytes, 8, "WAVE");
        return bytes;
    }

    private byte[] mp4() {
        byte[] bytes = new byte[24];
        put(bytes, 4, "ftyp");
        put(bytes, 8, "isom");
        return bytes;
    }

    private byte[] webm() {
        byte[] bytes = new byte[64];
        bytes[0] = 0x1A;
        bytes[1] = 0x45;
        bytes[2] = (byte) 0xDF;
        bytes[3] = (byte) 0xA3;
        put(bytes, 16, "webm");
        return bytes;
    }

    private byte[] office(String marker) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zip.write(bytes("<Types/>"));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(marker + (marker.endsWith("/") ? "document.xml" : "")));
            zip.write(bytes("<doc/>"));
            zip.closeEntry();
        }
        return output.toByteArray();
    }

    private byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private void put(byte[] target, int offset, String value) {
        byte[] source = value.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(source, 0, target, offset, source.length);
    }
}
