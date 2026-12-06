package com.cms.integration;

import com.cms.media.service.FileStorage;
import com.cms.support.AbstractEntryIT;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class MediaIT extends AbstractEntryIT {

    @Autowired
    private FileStorage storage;

    private final List<UUID> uploads = new ArrayList<>();

    @AfterEach
    void removeUploads() {
        for (UUID id : uploads) {
            List<String> paths = jdbcTemplate.queryForList(
                    "select relative_path from media_assets where id = ?", String.class, id);
            for (String path : paths) {
                try {
                    storage.delete(path);
                } catch (RuntimeException ignored) {
                    // The test may already have removed or hidden the file.
                }
            }
            jdbcTemplate.update("delete from entry_media_refs where asset_id = ?", id);
            jdbcTemplate.update("delete from media_assets where id = ?", id);
        }
        uploads.clear();
    }

    private byte[] image(String format, int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, format, output);
        return output.toByteArray();
    }

    private UUID upload(Session admin, byte[] bytes, String filename, String mime,
                        String visibility) throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", filename, mime, bytes);
        var request = multipart("/api/v1/admin/media").file(file);
        if (visibility != null) {
            request.param("visibility", visibility);
        }
        MvcResult result = mockMvc.perform(authedWrite(request, admin))
                .andExpect(status().isCreated())
                .andExpect(header().exists(HttpHeaders.LOCATION))
                .andReturn();
        UUID id = UUID.fromString(body(result).path("data").path("id").asText());
        uploads.add(id);
        return id;
    }

    private String createMediaType(Session admin) throws Exception {
        String type = "media-test-" + suffix();
        createContentType(admin, titled(schema(type, "Media test", "Collection Type", List.of(
                field("title", "Title", "Text", Map.of("required", true)),
                field("cover", "Cover", "Media"))), "title"));
        return type;
    }

    @Test
    void uploadsPrivateByDefaultAndReturnsTheExactMediaContract() throws Exception {
        Session admin = superAdmin();
        UUID id = upload(admin, image("png", 3, 2), "photo.png", "image/png", null);

        mockMvc.perform(authed(get("/api/v1/admin/media/" + id), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("photo.png"))
                .andExpect(jsonPath("$.data.originalFilename").value("photo.png"))
                .andExpect(jsonPath("$.data.type").value("Image"))
                .andExpect(jsonPath("$.data.mimeType").value("image/png"))
                .andExpect(jsonPath("$.data.visibility").value("Private"))
                .andExpect(jsonPath("$.data.url").doesNotExist())
                .andExpect(jsonPath("$.data.width").value(3))
                .andExpect(jsonPath("$.data.height").value(2))
                .andExpect(jsonPath("$.data.createdAt").exists());
        assertThat(jdbcTemplate.queryForObject(
                "select relative_path from media_assets where id = ?", String.class, id))
                .startsWith("private/");
    }

    @Test
    void publicUploadGetsAnOriginRelativeUrlAndIsServedWithoutAuthentication() throws Exception {
        Session admin = superAdmin();
        UUID id = upload(admin, image("png", 2, 2), "public.png", "image/png", "Public");
        String url = jdbcTemplate.queryForObject("""
                select '/media/' || substring(relative_path from 8) from media_assets where id = ?
                """, String.class, id);
        assertThat(url).startsWith("/media/");

        mockMvc.perform(authed(get("/api/v1/admin/media/" + id), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.url").value(url));
        mockMvc.perform(get(url))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "image/png"));
    }

    @Test
    void privateContentRequiresAuthenticationAndMediaReadAndSupportsRanges() throws Exception {
        Session admin = superAdmin();
        UUID id = upload(admin, image("png", 2, 2), "private.png", "image/png", "Private");
        byte[] bytes = Files.readAllBytes(storage.resolveExisting(
                jdbcTemplate.queryForObject("select relative_path from media_assets where id = ?",
                        String.class, id), null));

        mockMvc.perform(get("/api/v1/admin/media/" + id + "/content"))
                .andExpect(status().isUnauthorized());

        Session restricted = loginWithPermissions(admin,
                Map.of("content", List.of("read")));
        mockMvc.perform(authed(get("/api/v1/admin/media/" + id + "/content"), restricted))
                .andExpect(status().isForbidden());

        mockMvc.perform(authed(get("/api/v1/admin/media/" + id + "/content"), admin))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string(HttpHeaders.ACCEPT_RANGES, "bytes"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                        org.hamcrest.Matchers.startsWith("inline")));

        mockMvc.perform(authed(get("/api/v1/admin/media/" + id + "/content"), admin)
                        .header(HttpHeaders.RANGE, "bytes=1-3"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string(HttpHeaders.CONTENT_RANGE,
                        "bytes 1-3/" + bytes.length))
                .andExpect(header().string(HttpHeaders.CONTENT_LENGTH, "3"));

        mockMvc.perform(authed(get("/api/v1/admin/media/" + id + "/content"), admin)
                        .header(HttpHeaders.RANGE, "bytes=-2"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string(HttpHeaders.CONTENT_RANGE,
                        "bytes " + (bytes.length - 2) + "-" + (bytes.length - 1) + "/" + bytes.length));

        mockMvc.perform(authed(get("/api/v1/admin/media/" + id + "/content"), admin)
                        .header(HttpHeaders.RANGE, "bytes=" + bytes.length + "-"))
                .andExpect(status().isRequestedRangeNotSatisfiable());
    }

    @Test
    void updatesMetadataPartiallyAndMovesAFileWhenVisibilityChanges() throws Exception {
        Session admin = superAdmin();
        UUID id = upload(admin, image("png", 2, 2), "move.png", "image/png", "Private");
        String oldPath = jdbcTemplate.queryForObject(
                "select relative_path from media_assets where id = ?", String.class, id);

        mockMvc.perform(authedWrite(patch("/api/v1/admin/media/" + id), admin,
                        Map.of("alt", "Updated alt")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.alt").value("Updated alt"))
                .andExpect(jsonPath("$.data.visibility").value("Private"));

        mockMvc.perform(authedWrite(patch("/api/v1/admin/media/" + id), admin,
                        Map.of("visibility", "Public", "caption", "A caption")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.visibility").value("Public"))
                .andExpect(jsonPath("$.data.url").exists());

        String newPath = jdbcTemplate.queryForObject(
                "select relative_path from media_assets where id = ?", String.class, id);
        assertThat(newPath).startsWith("public/");
        assertThat(storage.resolveExisting(newPath, null)).isRegularFile();
        assertThatThrownBy(() -> storage.resolveExisting(oldPath, null)).isInstanceOf(RuntimeException.class);
    }

    @Test
    void replacesBytesWithoutChangingTheAssetIdOrEntryReference() throws Exception {
        Session admin = superAdmin();
        UUID id = upload(admin, image("png", 2, 2), "before.png", "image/png", "Private");
        String type = createMediaType(admin);
        UUID entry = createEntry(admin, type, Map.of("title", "Uses media",
                "cover", Map.of("id", id.toString())));

        String oldPath = jdbcTemplate.queryForObject(
                "select relative_path from media_assets where id = ?", String.class, id);
        MockMultipartFile replacement = new MockMultipartFile("file", "after.jpg",
                "image/jpeg", image("jpg", 4, 5));
        MvcResult result = mockMvc.perform(authedWrite(
                        multipart("/api/v1/admin/media/" + id + "/replace").file(replacement), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(id.toString()))
                .andExpect(jsonPath("$.data.mimeType").value("image/jpeg"))
                .andExpect(jsonPath("$.data.width").value(4))
                .andReturn();
        assertThat(body(result).path("data").path("id").asText()).isEqualTo(id.toString());
        assertThat(jdbcTemplate.queryForObject(
                "select relative_path from media_assets where id = ?", String.class, id))
                .isNotEqualTo(oldPath);
        assertThatThrownBy(() -> storage.resolveExisting(oldPath, null))
                .isInstanceOf(RuntimeException.class);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from entry_media_refs where entry_id = ? and asset_id = ?",
                Integer.class, entry, id)).isEqualTo(1);
    }

    @Test
    void keepsDuplicateChecksumsAsSeparateAssets() throws Exception {
        Session admin = superAdmin();
        byte[] bytes = image("png", 2, 2);
        UUID first = upload(admin, bytes, "duplicate-a.png", "image/png", "Private");
        UUID second = upload(admin, bytes, "duplicate-b.png", "image/png", "Private");
        assertThat(jdbcTemplate.queryForObject(
                "select count(distinct checksum_sha256) from media_assets where id in (?, ?)",
                Integer.class, first, second)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from media_assets where id in (?, ?)", Integer.class, first, second))
                .isEqualTo(2);
    }

    @Test
    void listsWithSearchTypeVisibilityPaginationAndAllowlistedSort() throws Exception {
        Session admin = superAdmin();
        upload(admin, image("png", 2, 2), "alpha.png", "image/png", "Private");
        upload(admin, image("jpg", 2, 2), "beta.jpg", "image/jpeg", "Public");

        mockMvc.perform(authed(get("/api/v1/admin/media")
                        .param("search", "alpha")
                        .param("mediaType", "Image")
                        .param("visibility", "Private")
                        .param("page", "1")
                        .param("size", "1")
                        .param("sort", "createdAt,desc"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.totalElements").value(1))
                .andExpect(jsonPath("$.data[0].name").value("alpha.png"));

        mockMvc.perform(authed(get("/api/v1/admin/media")
                        .param("sort", "password"), admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_SORT"));
    }

    @Test
    void rejectsSpoofedAndOversizedUploadsWithoutLeavingRows() throws Exception {
        Session admin = superAdmin();
        int before = jdbcTemplate.queryForObject("select count(*) from media_assets", Integer.class);
        MockMultipartFile spoof = new MockMultipartFile("file", "spoof.png",
                "image/png", "not an image".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        mockMvc.perform(authedWrite(multipart("/api/v1/admin/media").file(spoof), admin))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.error.code").value("UNSUPPORTED_MEDIA_TYPE"));

        jdbcTemplate.update("update settings set max_upload_mb = 1 where id = 1");
        try {
            byte[] boundaryBytes = new byte[1024 * 1024];
            java.util.Arrays.fill(boundaryBytes, (byte) 'a');
            MockMultipartFile boundary = new MockMultipartFile("file", "boundary.txt",
                    "text/plain", boundaryBytes);
            MvcResult accepted = mockMvc.perform(authedWrite(
                            multipart("/api/v1/admin/media").file(boundary), admin))
                    .andExpect(status().isCreated())
                    .andReturn();
            uploads.add(UUID.fromString(body(accepted).path("data").path("id").asText()));

            MockMultipartFile large = new MockMultipartFile("file", "large.txt",
                    "text/plain", new byte[1024 * 1024 + 1]);
            mockMvc.perform(authedWrite(multipart("/api/v1/admin/media").file(large), admin))
                    .andExpect(status().isPayloadTooLarge())
                    .andExpect(jsonPath("$.error.code").value("PAYLOAD_TOO_LARGE"));
        } finally {
            jdbcTemplate.update("update settings set max_upload_mb = 25 where id = 1");
        }
        assertThat(jdbcTemplate.queryForObject("select count(*) from media_assets", Integer.class))
                .isEqualTo(before + 1);
    }

    @Test
    void draftReferencesBlockOrdinaryDeletionAndForceRequiresMediaManage() throws Exception {
        Session admin = superAdmin();
        UUID id = upload(admin, image("png", 2, 2), "used.png", "image/png", "Private");
        String type = createMediaType(admin);
        UUID entry = createEntry(admin, type, Map.of("title", "Draft use",
                "cover", Map.of("id", id.toString())));

        mockMvc.perform(authedWrite(delete("/api/v1/admin/media/" + id), admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("MEDIA_IN_USE"));

        Session editor = loginWithPermissions(admin, Map.of("media", List.of("delete")));
        mockMvc.perform(authedWrite(delete("/api/v1/admin/media/" + id).param("force", "true"), editor))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));

        String path = jdbcTemplate.queryForObject(
                "select relative_path from media_assets where id = ?", String.class, id);
        mockMvc.perform(authedWrite(delete("/api/v1/admin/media/" + id).param("force", "true"), admin))
                .andExpect(status().isNoContent());
        assertThatThrownBy(() -> storage.resolveExisting(path, null))
                .isInstanceOf(RuntimeException.class);

        assertThat(jdbcTemplate.queryForObject(
                "select deleted_at is not null from media_assets where id = ?", Boolean.class, id))
                .isTrue();
        assertThat(jdbcTemplate.queryForObject(
                "select data ->> 'cover' from entries where id = ?", String.class, entry))
                .isNull();
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from entry_versions where entry_id = ?", Integer.class, entry))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "select data -> 'cover' ->> 'id' from entry_versions where entry_id = ?",
                String.class, entry)).isEqualTo(id.toString());
        mockMvc.perform(authed(get("/api/v1/admin/media/" + id + "/content"), admin))
                .andExpect(status().isNotFound());
    }

    @Test
    void publishedReferencesAlwaysBlockEvenWithForce() throws Exception {
        Session admin = superAdmin();
        UUID id = upload(admin, image("png", 2, 2), "published.png", "image/png", "Private");
        String type = createMediaType(admin);
        UUID entry = createEntry(admin, type, Map.of("title", "Published use",
                "cover", Map.of("id", id.toString())));
        jdbcTemplate.update("""
                update entries set status = 'PUBLISHED', published_data = data where id = ?
                """, entry);

        mockMvc.perform(authedWrite(delete("/api/v1/admin/media/" + id).param("force", "true"), admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("MEDIA_IN_USE"));
    }

    @Test
    void exposesEveryMediaEndpointInOpenApi() throws Exception {
        JsonNode paths = objectMapper.readTree(mockMvc.perform(get("/v3/api-docs"))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .path("paths");
        for (String path : List.of(
                "/api/v1/admin/media",
                "/api/v1/admin/media/{id}",
                "/api/v1/admin/media/{id}/content",
                "/api/v1/admin/media/{id}/replace")) {
            assertThat(paths.has(path)).as("OpenAPI path %s", path).isTrue();
        }
    }

    @Test
    void requiresAuthenticationAndMediaPermissionsOnEveryHandler() throws Exception {
        Session admin = superAdmin();
        UUID id = upload(admin, image("png", 2, 2), "guard.png", "image/png", "Private");
        Session noMedia = loginWithPermissions(admin, Map.of("content", List.of("read")));

        mockMvc.perform(get("/api/v1/admin/media")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/admin/media/" + id)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/admin/media/" + id + "/content"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(authed(get("/api/v1/admin/media"), noMedia)).andExpect(status().isForbidden());
        mockMvc.perform(authed(get("/api/v1/admin/media/" + id), noMedia))
                .andExpect(status().isForbidden());
        mockMvc.perform(authedWrite(delete("/api/v1/admin/media/" + id), noMedia))
                .andExpect(status().isForbidden());
    }

}
