package com.cms.media.service;

import com.cms.common.event.Events;
import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.common.exception.RateLimitedException;
import com.cms.common.util.Hashing;
import com.cms.common.response.FieldError;
import com.cms.common.response.PageResponse;
import com.cms.common.web.Pagination;
import com.cms.config.properties.MediaProperties;
import com.cms.config.properties.RateLimitProperties;
import com.cms.media.domain.MediaAsset;
import com.cms.media.domain.MediaKind;
import com.cms.media.domain.MediaVisibility;
import com.cms.media.dto.MediaListQuery;
import com.cms.media.dto.MediaResponse;
import com.cms.media.mapper.MediaMapper;
import com.cms.media.repository.MediaAssetRepository;
import com.cms.media.repository.MediaSettingsRepository;
import com.cms.security.ratelimit.RateLimiter;
import com.cms.security.service.Authorities.CurrentUser;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Media use cases; filesystem writes are compensated around the database transaction. */
@Service
public class MediaService {

    private static final Logger log = LoggerFactory.getLogger(MediaService.class);
    private static final Map<String, String> SORT_FIELDS = Map.of(
            "name", "originalFilename",
            "originalFilename", "originalFilename",
            "createdAt", "createdAt",
            "updatedAt", "updatedAt",
            "sizeBytes", "sizeBytes",
            "type", "mediaType",
            "visibility", "visibility");
    private static final Set<String> PATCH_FIELDS =
            Set.of("alt", "caption", "description", "visibility");

    private final MediaAssetRepository assets;
    private final MediaSettingsRepository settings;
    private final MediaProperties properties;
    private final FileStorage storage;
    private final FileTypeDetector detector;
    private final MediaMapper mapper;
    private final MediaUrlBuilder urls;
    private final MediaUsagePort usage;
    private final MediaLockService locks;
    private final Events events;
    private final RateLimiter rateLimiter;
    private final RateLimitProperties rateLimits;

    public MediaService(MediaAssetRepository assets, MediaSettingsRepository settings,
                        MediaProperties properties, FileStorage storage,
                        FileTypeDetector detector, MediaMapper mapper,                         MediaUrlBuilder urls,
                        MediaUsagePort usage, MediaLockService locks,
                        Events events, RateLimiter rateLimiter, RateLimitProperties rateLimits) {
        this.assets = assets;
        this.settings = settings;
        this.properties = properties;
        this.storage = storage;
        this.detector = detector;
        this.mapper = mapper;
        this.urls = urls;
        this.usage = usage;
        this.locks = locks;
        this.events = events;
        this.rateLimiter = rateLimiter;
        this.rateLimits = rateLimits;
    }

    @Transactional(readOnly = true)
    public PageResponse<MediaResponse> list(MediaListQuery query) {
        if (query.createdFrom() != null && query.createdTo() != null
                && query.createdFrom().isAfter(query.createdTo())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "createdFrom must not be after createdTo.");
        }
        MediaKind type = query.type() == null || query.type().isBlank() ? null
                : MediaKind.fromWire(query.type()).orElseThrow(() -> new ApiException(
                        ErrorCode.VALIDATION_FAILED, "Unknown media type '" + query.type() + "'."));
        MediaVisibility visibility = query.visibility() == null || query.visibility().isBlank()
                ? null : MediaVisibility.fromWire(query.visibility()).orElseThrow(() ->
                new ApiException(ErrorCode.VALIDATION_FAILED,
                        "Unknown media visibility '" + query.visibility() + "'."));
        Pageable base = Pagination.pageable(query.page(), query.size(), query.sort(), SORT_FIELDS);
        Pageable pageable = PageRequest.of(base.getPageNumber(), base.getPageSize(),
                base.getSort().and(Sort.by(Sort.Order.asc("id"))));

        Specification<MediaAsset> specification = (root, criteriaQuery, cb) ->
                cb.isNull(root.get("deletedAt"));
        if (query.search() != null && !query.search().isBlank()) {
            String pattern = "%" + query.search().trim().toLowerCase(Locale.ROOT) + "%";
            specification = specification.and((root, criteriaQuery, cb) -> cb.or(
                    cb.like(cb.lower(root.get("originalFilename")), pattern),
                    cb.like(cb.lower(root.get("alt")), pattern),
                    cb.like(cb.lower(root.get("caption")), pattern)));
        }
        if (type != null) {
            specification = specification.and((root, criteriaQuery, cb) ->
                    cb.equal(root.get("mediaType"), type));
        }
        if (visibility != null) {
            specification = specification.and((root, criteriaQuery, cb) ->
                    cb.equal(root.get("visibility"), visibility));
        }
        if (query.createdFrom() != null) {
            specification = specification.and((root, criteriaQuery, cb) ->
                    cb.greaterThanOrEqualTo(root.get("createdAt"), query.createdFrom()));
        }
        if (query.createdTo() != null) {
            specification = specification.and((root, criteriaQuery, cb) ->
                    cb.lessThanOrEqualTo(root.get("createdAt"), query.createdTo()));
        }
        Page<MediaAsset> page = assets.findAll(specification, pageable);
        List<MediaResponse> data = new ArrayList<>(page.getNumberOfElements());
        for (MediaAsset asset : page.getContent()) {
            data.add(mapper.toResponse(asset, urls.url(asset)));
        }
        return PageResponse.of(data, pageable, page.getTotalElements());
    }

    @Transactional(readOnly = true)
    public MediaResponse get(UUID id) {
        MediaAsset asset = requireActive(id);
        return mapper.toResponse(asset, urls.url(asset));
    }

    @Transactional
    public MediaResponse create(MultipartFile file, String alt, String caption,
                                String description, String visibility, CurrentUser actor) {
        requireUploadQuota(actor);
        MediaVisibility parsedVisibility = visibility == null || visibility.isBlank()
                ? MediaVisibility.PRIVATE
                : MediaVisibility.fromWire(visibility).orElseThrow(() -> validation(
                        "visibility", "INVALID_VISIBILITY", "Unknown media visibility."));
        String safeAlt = text(alt, 500, "alt");
        String safeCaption = text(caption, 2000, "caption");
        String safeDescription = text(description, 4000, "description");
        String original = MediaFilenames.displayName(file == null ? null : file.getOriginalFilename());
        if (file == null || file.isEmpty()) {
            throw validation("file", "REQUIRED", "A non-empty file is required.");
        }
        long maxBytes = maxUploadBytes();
        if (file.getSize() > maxBytes) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE,
                    "The uploaded file exceeds the configured limit of " + maxBytes + " bytes.");
        }

        FileStorage.StagedFile staged = null;
        FileStorage.StoredFile stored = null;
        try (InputStream input = input(file)) {
            staged = storage.stage(input, maxBytes);
            if (staged.sizeBytes() == 0) {
                throw validation("file", "REQUIRED", "A non-empty file is required.");
            }
            DetectedFile detected = detector.detect(staged.path(), original,
                    file.getContentType());
            stored = storage.commit(staged, detected.extension(), parsedVisibility);
            MediaAsset asset = new MediaAsset(original, stored.storageFilename(),
                    stored.relativePath(), stored.sizeBytes(), detected.mimeType(),
                    detected.mediaKind(), parsedVisibility, stored.sha256(),
                    detected.width(), detected.height(),
                    actor == null ? null : actor.id());
            asset.describe(safeAlt, safeCaption, safeDescription);
            assets.saveAndFlush(asset);
            String relative = stored.relativePath();
            afterRollback(() -> deleteQuietly(relative));
            events.record("media.uploaded", "media", asset.getId(), "Media uploaded",
                    Map.of("type", asset.getMediaType().name(),
                            "visibility", asset.getVisibility().name()));
            return mapper.toResponse(asset, urls.url(asset));
        } catch (IOException ex) {
            deleteQuietly(stored);
            throw new ApiException(ErrorCode.INTERNAL_ERROR,
                    "The uploaded file could not be read.", null, ex);
        } catch (RuntimeException ex) {
            deleteQuietly(stored);
            throw ex;
        } finally {
            if (staged != null) {
                storage.deleteStaged(staged.path());
            }
        }
    }

    @Transactional
    public MediaResponse update(UUID id, JsonNode body, CurrentUser actor) {
        MediaAsset asset = assets.findActiveForUpdate(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Media asset was not found."));
        if (body != null) {
            if (!body.isObject()) {
                throw new ApiException(ErrorCode.MALFORMED_REQUEST,
                        "The metadata patch must be a JSON object.");
            }
            body.fieldNames().forEachRemaining(field -> {
                if (!PATCH_FIELDS.contains(field)) {
                    throw validation(field, "UNKNOWN_FIELD", "This field cannot be updated.");
                }
            });
        }
        String alt = patchText(body, "alt", asset.getAlt(), 500);
        String caption = patchText(body, "caption", asset.getCaption(), 2000);
        String description = patchText(body, "description", asset.getDescription(), 4000);
        MediaVisibility oldVisibility = asset.getVisibility();
        MediaVisibility newVisibility = oldVisibility;
        if (body != null && body.has("visibility")) {
            JsonNode value = body.get("visibility");
            if (value == null || !value.isTextual() || value.textValue().isBlank()) {
                throw validation("visibility", "INVALID_VISIBILITY",
                        "Visibility must be Private or Public.");
            }
            newVisibility = MediaVisibility.fromWire(value.textValue()).orElseThrow(() ->
                    validation("visibility", "INVALID_VISIBILITY",
                            "Visibility must be Private or Public."));
        }
        asset.describe(alt, caption, description);
        if (newVisibility != oldVisibility) {
            FileStorage.StoredFile moved = storage.relocate(asset.getRelativePath(), newVisibility);
            asset.changeVisibility(newVisibility, moved.relativePath());
            String newPath = moved.relativePath();
            afterRollback(() -> {
                try {
                    storage.relocate(newPath, oldVisibility);
                } catch (RuntimeException ex) {
                    log.error("media_visibility_rollback_failed assetId={} message={}",
                            asset.getId(), ex.getMessage());
                }
            });
        }
        assets.saveAndFlush(asset);
        return mapper.toResponse(asset, urls.url(asset));
    }

    @Transactional
    public MediaResponse replace(UUID id, MultipartFile file, CurrentUser actor) {
        requireUploadQuota(actor);
        MediaAsset asset = assets.findActiveForUpdate(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Media asset was not found."));
        if (file == null || file.isEmpty()) {
            throw validation("file", "REQUIRED", "A non-empty replacement file is required.");
        }
        long maxBytes = maxUploadBytes();
        if (file.getSize() > maxBytes) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE,
                    "The uploaded file exceeds the configured limit of " + maxBytes + " bytes.");
        }
        String original = MediaFilenames.displayName(file.getOriginalFilename());
        String oldPath = asset.getRelativePath();
        FileStorage.StagedFile staged = null;
        FileStorage.StoredFile stored = null;
        try (InputStream input = input(file)) {
            staged = storage.stage(input, maxBytes);
            if (staged.sizeBytes() == 0) {
                throw validation("file", "REQUIRED", "A non-empty replacement file is required.");
            }
            DetectedFile detected = detector.detect(staged.path(), original,
                    file.getContentType());
            stored = storage.commit(staged, detected.extension(), asset.getVisibility());
            asset.replaceFile(original, stored.storageFilename(), stored.relativePath(),
                    stored.sizeBytes(), detected.mimeType(), detected.mediaKind(),
                    stored.sha256(), detected.width(), detected.height());
            assets.saveAndFlush(asset);
            String newPath = stored.relativePath();
            afterRollback(() -> deleteQuietly(newPath));
            afterCommit(() -> deleteQuietly(oldPath));
            return mapper.toResponse(asset, urls.url(asset));
        } catch (IOException ex) {
            deleteQuietly(stored);
            throw new ApiException(ErrorCode.INTERNAL_ERROR,
                    "The uploaded file could not be read.", null, ex);
        } catch (RuntimeException ex) {
            deleteQuietly(stored);
            throw ex;
        } finally {
            if (staged != null) {
                storage.deleteStaged(staged.path());
            }
        }
    }

    @Transactional(readOnly = true)
    public MediaContent content(UUID id) {
        MediaAsset asset = requireActive(id);
        var path = storage.resolveExisting(asset.getRelativePath(), asset.getVisibility());
        try {
            long size = Files.size(path);
            return new MediaContent(path, asset.getMimeType(), asset.getOriginalFilename(),
                    size, asset.getVisibility());
        } catch (IOException ex) {
            throw new ApiException(ErrorCode.NOT_FOUND, "The media file is missing.", null, ex);
        }
    }

    public void stream(MediaContent content, long start, long length, java.io.OutputStream output) {
        storage.copyRange(content.path(), start, length, output);
    }

    @Transactional
    public void delete(UUID id, boolean force, CurrentUser actor) {
        locks.lock(id);
        MediaAsset asset = assets.findActiveForUpdate(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Media asset was not found."));
        List<MediaUsagePort.MediaUsage> usages = usage.findUsages(id);
        boolean published = usages.stream().anyMatch(MediaUsagePort.MediaUsage::published);
        if (published) {
            throw inUse(asset, usages, true);
        }
        if (!usages.isEmpty() && !force) {
            throw inUse(asset, usages, false);
        }
        if (force && (actor == null || !actor.permissions().contains("media:manage"))) {
            throw new ApiException(ErrorCode.ACCESS_DENIED,
                    "Forced media deletion requires media:manage.");
        }
        int cleaned = 0;
        if (force && !usages.isEmpty()) {
            cleaned = usage.removeDraftReferences(id);
            log.warn("media_forced_delete assetId={} actorId={} draftEntries={}",
                    id, actor == null ? null : actor.id(), cleaned);
        }
        asset.softDelete(Instant.now());
        assets.saveAndFlush(asset);
        String relative = asset.getRelativePath();
        afterCommit(() -> deleteQuietly(relative));
        events.record("media.deleted", "media", id, "Media deleted");
    }

    /** Per-user upload quota; media upload is the only bucket that needs the principal. */
    private void requireUploadQuota(CurrentUser actor) {
        if (actor == null || !rateLimits.enabled()) {
            return;
        }
        String key = Hashing.sha256Hex("cms-user:" + actor.id());
        if (!rateLimiter.tryAcquire("media-upload-user", key, rateLimits.mediaUploadPerUser(),
                rateLimits.mediaUploadWindow())) {
            throw new RateLimitedException("Too many uploads. Try again later.",
                    rateLimiter.retryAfterSeconds("media-upload-user", key,
                            rateLimits.mediaUploadWindow()));
        }
    }

    private ApiException inUse(MediaAsset asset, List<MediaUsagePort.MediaUsage> usages,
                               boolean published) {
        List<FieldError> fields = new ArrayList<>();
        Set<UUID> entryIds = new java.util.LinkedHashSet<>();
        for (MediaUsagePort.MediaUsage usage : usages) {
            entryIds.add(usage.entryId());
            fields.add(new FieldError("id", published ? "PUBLISHED_REFERENCE" : "DRAFT_REFERENCE",
                    "Referenced by entry " + usage.entryId()
                            + (usage.title() == null ? "" : " (" + usage.title() + ")")
                            + (usage.published() ? " [published]" : " [draft]") + "."));
        }
        String reason = published
                ? "The media asset is referenced by published content."
                : "The media asset is referenced by draft entries.";
        return new ApiException(ErrorCode.MEDIA_IN_USE,
                reason + " Referencing entries: " + entryIds + ".", fields);
    }

    private MediaAsset requireActive(UUID id) {
        return assets.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Media asset was not found."));
    }

    private long maxUploadBytes() {
        long megabytes = settings.maxUploadMb().orElse(properties.maxUploadMb());
        try {
            return Math.multiplyExact(megabytes, 1024L * 1024L);
        } catch (ArithmeticException ex) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR,
                    "The configured upload limit is invalid.");
        }
    }

    private InputStream input(MultipartFile file) {
        try {
            return file.getInputStream();
        } catch (IOException ex) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR,
                    "The uploaded file could not be read.", null, ex);
        }
    }

    private String patchText(JsonNode body, String field, String current, int max) {
        if (body == null || !body.has(field)) {
            return current;
        }
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw validation(field, "TEXT_REQUIRED", field + " must be a string or null.");
        }
        String text = value.textValue().trim();
        if (text.isBlank()) {
            return null;
        }
        if (text.length() > max) {
            throw validation(field, "MAX_LENGTH",
                    field + " must be at most " + max + " characters.");
        }
        return text;
    }

    private String text(String value, int max, String field) {
        if (value == null) {
            return null;
        }
        String text = value.trim();
        if (text.isBlank()) {
            return null;
        }
        if (text.length() > max) {
            throw validation(field, "MAX_LENGTH",
                    field + " must be at most " + max + " characters.");
        }
        return text;
    }

    private ApiException validation(String field, String code, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message,
                List.of(new FieldError(field, code, message)));
    }

    private void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    private void afterRollback(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != TransactionSynchronization.STATUS_COMMITTED) {
                    action.run();
                }
            }
        });
    }

    private void deleteQuietly(FileStorage.StoredFile stored) {
        if (stored != null) {
            deleteQuietly(stored.relativePath());
        }
    }

    private void deleteQuietly(String relativePath) {
        try {
            storage.delete(relativePath);
        } catch (RuntimeException ex) {
            log.error("media_file_compensation_failed message={}", ex.getMessage());
        }
    }
}
