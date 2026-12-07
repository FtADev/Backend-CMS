package com.cms.entry.service;

import com.cms.common.event.Events;
import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.common.response.FieldError;
import com.cms.common.response.PageResponse;
import com.cms.common.web.Pagination;
import com.cms.config.properties.EntryProperties;
import com.cms.contenttype.dto.EntryFieldSpec;
import com.cms.contenttype.dto.EntrySchemaSpec;
import com.cms.contenttype.service.EntrySchemaService;
import com.cms.entry.domain.Entry;
import com.cms.entry.domain.EntryStatus;
import com.cms.entry.domain.EntryVersion;
import com.cms.entry.domain.MediaReference;
import com.cms.entry.domain.RelationReference;
import com.cms.entry.dto.CreateEntryRequest;
import com.cms.entry.dto.CreateTranslationRequest;
import com.cms.entry.dto.EntryFilterClause;
import com.cms.entry.dto.EntryListQuery;
import com.cms.entry.dto.EntryReferenceResponse;
import com.cms.entry.dto.EntryRelationResponse;
import com.cms.entry.dto.EntryResponse;
import com.cms.entry.dto.EntryRevisionResponse;
import com.cms.entry.dto.EntryRevisionSummary;
import com.cms.entry.dto.UpdateEntryRequest;
import com.cms.entry.mapper.EntryMapper;
import com.cms.entry.repository.EntryQueryRepository;
import com.cms.entry.repository.EntryReferenceLookup;
import com.cms.entry.repository.EntryRelationRepository;
import com.cms.entry.repository.EntryRepository;
import com.cms.entry.repository.EntryVersionRepository;
import com.cms.entry.repository.LocaleRepository;
import com.cms.media.service.MediaReferencePort;
import com.cms.security.service.Authorities.CurrentUser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Entry writes are one transaction: the working JSONB document, its revision, relation
 * rows and media rows either all commit or all roll back. Writes take media advisory
 * locks first (in UUID order), then the entry row lock, so media deletion and forced
 * cleanup cannot race a new reference into a committed dangling state.
 */
@Service
public class EntryService {

    private static final Map<String, String> SORT_FIELDS = Map.of(
            "title", "title",
            "status", "status",
            "createdAt", "created_at",
            "updatedAt", "updated_at",
            "publishedAt", "published_at",
            "slug", "slug");
    private static final int RETENTION = 50;

    private final EntryRepository entries;
    private final EntryVersionRepository versions;
    private final EntryRelationRepository relationRows;
    private final EntryReferenceLookup referenceLookup;
    private final EntryQueryRepository queryRepository;
    private final LocaleRepository locales;
    private final EntrySchemaService schemas;
    private final FieldValueValidator validator;
    private final EntryFilterParser filterParser;
    private final EntryMapper mapper;
    private final ObjectMapper objectMapper;
    private final EntryProperties properties;
    private final MediaReferencePort mediaReferences;
    private final Events events;

    public EntryService(EntryRepository entries,
                        EntryVersionRepository versions,
                        EntryRelationRepository relationRows,
                        EntryReferenceLookup referenceLookup,
                        EntryQueryRepository queryRepository,
                        LocaleRepository locales,
                        EntrySchemaService schemas,
                        FieldValueValidator validator,
                        EntryFilterParser filterParser,
                        EntryMapper mapper,
                        ObjectMapper objectMapper,
                        EntryProperties properties,
                        MediaReferencePort mediaReferences,
                        Events events) {
        this.entries = entries;
        this.versions = versions;
        this.relationRows = relationRows;
        this.referenceLookup = referenceLookup;
        this.queryRepository = queryRepository;
        this.locales = locales;
        this.schemas = schemas;
        this.validator = validator;
        this.filterParser = filterParser;
        this.mapper = mapper;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.mediaReferences = mediaReferences;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public EntryResponse get(UUID id) {
        Entry entry = entries.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Entry was not found."));
        EntrySchemaSpec schema = schemas.requireEntrySchema(entry.getContentTypeId());
        return mapper.toResponse(entry, schema.uid());
    }

    @Transactional(readOnly = true)
    public PageResponse<EntryResponse> list(String type, String locale, String status,
                                            UUID authorId, String slug, String search,
                                            int page, int size, String sort,
                                            MultiValueMap<String, String> params) {
        EntryStatus parsedStatus = parseStatus(status);
        if (locale != null && !locale.isBlank()) {
            requireLocale(locale);
        }
        EntrySchemaSpec schema = null;
        List<EntryFilterClause> filters;
        if (type != null && !type.isBlank()) {
            schema = schemas.requireEntrySchema(type);
            filters = filterParser.parse(params, fieldKeys(schema));
        } else {
            if (params.keySet().stream().anyMatch(key -> key.startsWith("filter["))) {
                throw new ApiException(ErrorCode.INVALID_FILTER,
                        "The 'type' parameter is required when filtering.");
            }
            filters = List.of();
        }

        Pageable pageable = Pagination.pageable(page, size, sort, SORT_FIELDS);
        EntryListQuery query = new EntryListQuery(
                type,
                locale,
                parsedStatus == null ? null : parsedStatus.name(),
                authorId,
                slug,
                search,
                page,
                size,
                sort,
                filters);
        EntryQueryRepository.EntryPage found = queryRepository.find(query, pageable);
        List<UUID> ids = found.rows().stream().map(EntryQueryRepository.EntryRow::id).toList();
        Map<UUID, Entry> loaded = entries.findAllById(ids).stream()
                .collect(Collectors.toMap(Entry::getId, Function.identity()));
        List<EntryResponse> data = new ArrayList<>(ids.size());
        for (EntryQueryRepository.EntryRow row : found.rows()) {
            Entry entry = loaded.get(row.id());
            if (entry != null) {
                data.add(mapper.toResponse(entry, row.typeUid()));
            }
        }
        return PageResponse.of(data, pageable, found.totalElements());
    }

    @Transactional
    public EntryResponse create(CreateEntryRequest request, CurrentUser actor) {
        EntrySchemaSpec schema = schemas.requireEntrySchema(request.type());
        requireLocaleForWrite(request.locale());
        requireDraftStatus(request.status());
        JsonNode data = normalizeData(request.data());
        checkSize(data);
        FieldValueValidator.ValidationOutcome outcome = validate(schema, data);
        lockAndValidateMedia(outcome.mediaRefs());

        UUID groupId = request.translationGroupId() == null
                ? UUID.randomUUID() : request.translationGroupId();
        if (request.translationGroupId() != null) {
            entries.findFirstByTranslationGroupId(groupId).ifPresent(existing -> {
                if (!existing.getContentTypeId().equals(schema.id())) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED,
                            "The translation group belongs to a different content type.");
                }
            });
        }
        if (entries.existsByTranslationGroupIdAndLocale(groupId, request.locale())) {
            throw new ApiException(ErrorCode.DUPLICATE_KEY,
                    "A translation for locale '" + request.locale() + "' already exists.");
        }

        Entry entry = new Entry(UUID.randomUUID(), schema.id(), groupId, request.locale(),
                title(schema, data, request.title()), slug(schema, data, request.slug()),
                data, actor.id(), actor.id());
        save(entry);
        snapshot(entry, schema, actor, request.note(), 1);
        relationRows.replaceRelations(entry.getId(), outcome.relations());
        relationRows.replaceMediaRefs(entry.getId(), outcome.mediaRefs());
        events.record("entry.created", "entry", entry.getId(), "Entry created",
                Map.of("type", schema.uid(), "locale", entry.getLocale()));
        return mapper.toResponse(entry, schema.uid());
    }

    @Transactional
    public EntryResponse update(UUID id, UpdateEntryRequest request, String ifMatch,
                                CurrentUser actor) {
        // Read the schema without managing the entry, then take media advisory locks
        // before the entry row lock. Media deletion uses the same order.
        UUID contentTypeId = entries.findContentTypeIdById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Entry was not found."));
        EntrySchemaSpec schema = schemas.requireEntrySchema(contentTypeId);
        requireDraftStatus(request.status());

        JsonNode data = normalizeData(request.data());
        checkSize(data);
        FieldValueValidator.ValidationOutcome outcome = validate(schema, data);
        lockAndValidateMedia(outcome.mediaRefs());

        Entry entry = entries.findForUpdate(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Entry was not found."));
        requireMatchingVersion(entry, request.version(), ifMatch);

        entry.replaceContent(title(schema, data, request.title()),
                slug(schema, data, null), data, actor.id());
        save(entry);
        snapshot(entry, schema, actor, request.note(), versions.maxVersion(entry.getId()) + 1);
        relationRows.replaceRelations(entry.getId(), outcome.relations());
        relationRows.replaceMediaRefs(entry.getId(), outcome.mediaRefs());
        events.record("entry.updated", "entry", entry.getId(), "Entry updated",
                Map.of("type", schema.uid(), "locale", entry.getLocale(),
                        "version", entry.getVersion()));
        return mapper.toResponse(entry, schema.uid());
    }

    @Transactional
    public void delete(UUID id) {
        Entry entry = entries.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Entry was not found."));
        long references = referenceLookup.countReferences(id);
        if (references > 0) {
            throw new ApiException(ErrorCode.CONFLICT,
                    "Entry is referenced by " + references
                            + " relation(s). Remove those relations before deleting it.");
        }
        events.record("entry.deleted", "entry", entry.getId(), "Entry deleted",
                Map.of("locale", entry.getLocale()));
        entries.delete(entry);
        entries.flush();
    }

    @Transactional(readOnly = true)
    public List<EntryRevisionSummary> revisions(UUID id) {
        requireEntry(id);
        return versions.findByEntryIdOrderByVersionDesc(id).stream()
                .map(mapper::toSummary)
                .toList();
    }

    @Transactional(readOnly = true)
    public EntryRevisionResponse revision(UUID id, int version) {
        requireEntry(id);
        EntryVersion revision = versions.findByEntryIdAndVersion(id, version)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND,
                        "Revision " + version + " was not found."));
        return mapper.toRevision(revision);
    }

    @Transactional(readOnly = true)
    public List<EntryRelationResponse> relations(UUID id) {
        requireEntry(id);
        return referenceLookup.listRelations(id);
    }

    @Transactional(readOnly = true)
    public PageResponse<EntryReferenceResponse> references(UUID id, int page, int size) {
        requireEntry(id);
        Pageable pageable = Pagination.pageable(page, size, "updatedAt,desc",
                Map.of("updatedAt", "updated_at"));
        long total = referenceLookup.countReferences(id);
        List<EntryReferenceResponse> data = referenceLookup.pageReferences(
                id, pageable.getPageSize(), pageable.getOffset());
        return PageResponse.of(data, pageable, total);
    }

    @Transactional(readOnly = true)
    public List<EntryResponse> translations(UUID id) {
        Entry entry = requireEntry(id);
        EntrySchemaSpec schema = schemas.requireEntrySchema(entry.getContentTypeId());
        return entries.findByTranslationGroupIdOrderByLocaleAsc(entry.getTranslationGroupId())
                .stream()
                .map(item -> mapper.toResponse(item, schema.uid()))
                .toList();
    }

    @Transactional
    public EntryResponse createTranslation(UUID id, CreateTranslationRequest request,
                                           CurrentUser actor) {
        Entry parent = requireEntry(id);
        EntrySchemaSpec schema = schemas.requireEntrySchema(parent.getContentTypeId());
        requireLocaleForWrite(request.locale());
        requireDraftStatus(request.status());
        if (parent.getLocale().equals(request.locale())) {
            throw new ApiException(ErrorCode.CONFLICT,
                    "This entry is already in locale '" + request.locale() + "'.");
        }
        if (entries.existsByTranslationGroupIdAndLocale(parent.getTranslationGroupId(),
                request.locale())) {
            throw new ApiException(ErrorCode.DUPLICATE_KEY,
                    "A translation for locale '" + request.locale() + "' already exists.");
        }

        JsonNode data = normalizeData(request.data());
        checkSize(data);
        FieldValueValidator.ValidationOutcome outcome = validate(schema, data);
        lockAndValidateMedia(outcome.mediaRefs());
        Entry translation = new Entry(UUID.randomUUID(), schema.id(),
                parent.getTranslationGroupId(), request.locale(),
                title(schema, data, request.title()), slug(schema, data, request.slug()),
                data, actor.id(), actor.id());
        save(translation);
        snapshot(translation, schema, actor, request.note(), 1);
        relationRows.replaceRelations(translation.getId(), outcome.relations());
        relationRows.replaceMediaRefs(translation.getId(), outcome.mediaRefs());
        return mapper.toResponse(translation, schema.uid());
    }

    private void save(Entry entry) {
        try {
            entries.saveAndFlush(entry);
        } catch (DataIntegrityViolationException ex) {
            String cause = String.valueOf(ex.getMostSpecificCause().getMessage());
            if (cause.contains("uq_entries_slug")) {
                throw new ApiException(ErrorCode.DUPLICATE_KEY,
                        "An entry with this slug already exists for this type and locale.");
            }
            if (cause.contains("uq_entries_translation")) {
                throw new ApiException(ErrorCode.DUPLICATE_KEY,
                        "A translation for this locale already exists.");
            }
            throw ex;
        }
    }

    private void snapshot(Entry entry, EntrySchemaSpec schema, CurrentUser actor,
                          String note, int version) {
        versions.saveAndFlush(new EntryVersion(entry.getId(), version, schema.version(),
                entry.getData(), entry.getStatus(), actor.id(), trimToNull(note)));
        if (version > RETENTION) {
            versions.prune(entry.getId(), version - RETENTION);
        }
    }

    private FieldValueValidator.ValidationOutcome validate(EntrySchemaSpec schema, JsonNode data) {
        return validator.validate(schema, data, schemas.componentSchemas());
    }

    private String mediaFieldPath(MediaReferencePort.AssetReference reference) {
        String path = reference.jsonPath();
        if (path == null || path.isBlank()) {
            return "data." + reference.fieldKey() + ".id";
        }
        StringBuilder builder = new StringBuilder("data");
        for (String segment : path.split("/")) {
            if (segment.isBlank()) {
                continue;
            }
            String decoded = segment.replace("~1", "/").replace("~0", "~");
            if (decoded.matches("\\d+")) {
                builder.append('[').append(decoded).append(']');
            } else {
                builder.append('.').append(decoded);
            }
        }
        return builder.append(".id").toString();
    }

    private void lockAndValidateMedia(List<MediaReference> references) {
        if (references.isEmpty()) {
            return;
        }
        List<MediaReferencePort.AssetReference> assets = references.stream()
                .map(reference -> new MediaReferencePort.AssetReference(
                        reference.assetId(), reference.fieldKey(), reference.jsonPath(),
                        reference.allowedKinds()))
                .toList();
        List<MediaReferencePort.InvalidReference> invalid =
                mediaReferences.lockAndValidate(assets);
        if (!invalid.isEmpty()) {
            List<FieldError> errors = invalid.stream()
                    .map(rejected -> new FieldError(mediaFieldPath(rejected.reference()),
                            rejected.errorCode(),
                            "MEDIA_TYPE_NOT_ALLOWED".equals(rejected.errorCode())
                                    ? "Media asset " + rejected.reference().assetId()
                                    + " is not an allowed media type for this field."
                                    : "Media asset " + rejected.reference().assetId() + " was not found."))
                    .toList();
            throw new ApiException(ErrorCode.ENTRY_VALIDATION_FAILED,
                    "Entry data is invalid.", errors);
        }
    }

    private void checkSize(JsonNode data) {
        try {
            long bytes = objectMapper.writeValueAsBytes(data).length;
            if (bytes > properties.maxDataBytes().toBytes()) {
                throw new ApiException(ErrorCode.ENTRY_TOO_LARGE,
                        "Entry data is " + bytes + " bytes; the limit is "
                                + properties.maxDataBytes().toBytes() + " bytes.",
                        List.of(new FieldError("data", "TOO_LARGE",
                                "Entry data exceeds the configured size limit.")));
            }
        } catch (JsonProcessingException ex) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "Entry data could not be serialized.", null, ex);
        }
    }

    private void requireMatchingVersion(Entry entry, long requested, String ifMatch) {
        if (ifMatch != null && !ifMatch.isBlank()) {
            String normalized = ifMatch.trim().replaceFirst("^W/", "").replace("\"", "");
            try {
                long headerVersion = Long.parseLong(normalized);
                if (headerVersion != requested) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED,
                            "If-Match and the request body version must agree.");
                }
            } catch (NumberFormatException ex) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED,
                        "If-Match must contain a numeric version.");
            }
        }
        if (entry.getVersion() != requested) {
            throw new ApiException(ErrorCode.CONCURRENT_MODIFICATION,
                    "The entry was modified by someone else. Reload and retry.");
        }
    }

    private void requireDraftStatus(String status) {
        if (status == null || status.isBlank()) {
            return;
        }
        EntryStatus parsed = EntryStatus.fromWire(status)
                .orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED,
                        "Unknown entry status '" + status + "'."));
        if (parsed != EntryStatus.DRAFT) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "Status transitions belong to the publishing phase; save as Draft.");
        }
    }

    private EntryStatus parseStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        return EntryStatus.fromWire(status)
                .orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED,
                        "Unknown entry status '" + status + "'."));
    }

    private void requireLocale(String code) {
        if (locales.findByCode(code).isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "Entry data is invalid.",
                    List.of(new FieldError("locale", "UNKNOWN_LOCALE",
                            "Locale '" + code + "' is not configured.")));
        }
    }

    private void requireLocaleForWrite(String code) {
        var locale = locales.findByCodeForShare(code)
                .orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED,
                        "Entry data is invalid.",
                        List.of(new FieldError("locale", "UNKNOWN_LOCALE",
                                "Locale '" + code + "' is not configured."))));
        if (!locale.enabled()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "Entry data is invalid.",
                    List.of(new FieldError("locale", "LOCALE_DISABLED",
                            "Locale '" + code + "' is disabled.")));
        }
    }

    private Entry requireEntry(UUID id) {
        return entries.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Entry was not found."));
    }

    private JsonNode normalizeData(JsonNode data) {
        return data == null || data.isNull() ? objectMapper.createObjectNode() : data;
    }

    private String title(EntrySchemaSpec schema, JsonNode data, String fallback) {
        if (schema.titleField() != null && data.isObject()) {
            JsonNode value = data.get(schema.titleField());
            if (value != null && value.isTextual() && !value.textValue().isBlank()) {
                return truncate(value.textValue().trim(), 300);
            }
        }
        if (StringUtils.hasText(fallback)) {
            return truncate(fallback.trim(), 300);
        }
        return "Untitled";
    }

    private String slug(EntrySchemaSpec schema, JsonNode data, String fallback) {
        String uidKey = schema.fields().stream()
                .filter(field -> "UID".equals(field.type()))
                .map(EntryFieldSpec::key)
                .findFirst()
                .orElse(null);
        if (uidKey != null && data.isObject()) {
            JsonNode value = data.get(uidKey);
            if (value != null && value.isTextual() && !value.textValue().isBlank()) {
                return value.textValue();
            }
        }
        return trimToNull(fallback);
    }

    private Set<String> fieldKeys(EntrySchemaSpec schema) {
        return schema.fields().stream()
                .map(EntryFieldSpec::key)
                .collect(Collectors.toCollection(java.util.LinkedHashSet::new));
    }

    private String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    private String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
