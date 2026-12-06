package com.cms.contenttype.service;

import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.contenttype.domain.ContentType;
import com.cms.contenttype.domain.ContentTypeField;
import com.cms.contenttype.domain.ContentTypeKind;
import com.cms.contenttype.domain.ContentTypeVersion;
import com.cms.contenttype.dto.ComponentUsageResponse;
import com.cms.contenttype.dto.ContentTypeResponse;
import com.cms.contenttype.dto.CreateContentTypeRequest;
import com.cms.contenttype.dto.FieldRequest;
import com.cms.contenttype.dto.FieldResponse;
import com.cms.contenttype.dto.SchemaVersionResponse;
import com.cms.contenttype.dto.SchemaVersionSummary;
import com.cms.contenttype.dto.UpdateContentTypeRequest;
import com.cms.contenttype.repository.ContentTypeRepository;
import com.cms.contenttype.repository.ContentTypeVersionRepository;
import com.cms.contenttype.repository.SchemaUsageRepository;
import com.cms.security.service.Authorities.CurrentUser;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Content-type/schema administration: CRUD, field replacement, schema version snapshots
 * and the deletion guards. Every mutating method first takes the schema-graph advisory
 * lock, then a pessimistic row lock, so concurrent schema writes cannot interleave
 * version numbers, validate stale component graphs or race a deletion guard.
 *
 * <p>Versioning policy: the initial create writes version 1. A change is structural when
 * it alters the field list, a field's configuration (type, flags, validation bounds,
 * options, relation/component targets, media types, publicRead), the field order, the api
 * id or the title field. Structural changes bump {@code version} and append a snapshot.
 * Label-only and metadata-only edits (schema name, description, icon, legacy metadata,
 * a field's display name, help or legacy metadata) never bump the version.
 */
@Service
public class ContentTypeService {

    private final ContentTypeRepository contentTypes;
    private final ContentTypeVersionRepository versions;
    private final SchemaUsageRepository usage;
    private final SchemaValidator validator;
    private final FieldMapper fieldMapper;
    private final EntryUsagePort entryUsage;
    private final SchemaGraphLock graphLock;
    private final ObjectMapper objectMapper;

    public ContentTypeService(ContentTypeRepository contentTypes,
                              ContentTypeVersionRepository versions,
                              SchemaUsageRepository usage,
                              SchemaValidator validator,
                              FieldMapper fieldMapper,
                              EntryUsagePort entryUsage,
                              SchemaGraphLock graphLock,
                              ObjectMapper objectMapper) {
        this.contentTypes = contentTypes;
        this.versions = versions;
        this.usage = usage;
        this.validator = validator;
        this.fieldMapper = fieldMapper;
        this.entryUsage = entryUsage;
        this.graphLock = graphLock;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public ContentTypeResponse create(ContentTypeKind kind, CreateContentTypeRequest request, CurrentUser actor) {
        graphLock.acquire();
        String uid = request.uid().trim();
        String apiId = request.apiId().trim();
        validator.validateDefinition(uid, apiId, request.legacy());
        if (contentTypes.existsByUid(uid)) {
            throw new ApiException(ErrorCode.DUPLICATE_KEY, "Content type uid '" + uid + "' is already in use.");
        }
        if (contentTypes.existsByApiId(apiId)) {
            throw new ApiException(ErrorCode.DUPLICATE_KEY, "Content type apiId '" + apiId + "' is already in use.");
        }

        List<FieldRequest> fields = request.fields() == null ? List.of() : request.fields();
        String titleField = trimToNull(request.titleField());
        validator.validateFields(kind, uid, titleField, fields);

        ContentType type = new ContentType(UUID.randomUUID(), uid, apiId, request.name().trim(), kind,
                trimToNull(request.icon()), trimToNull(request.description()), titleField,
                request.legacy());
        mergeFields(type, fields);
        contentTypes.saveAndFlush(type);
        snapshot(type, actor);
        return toResponse(type);
    }

    @Transactional(readOnly = true)
    public List<ContentTypeResponse> list(Set<ContentTypeKind> kinds, String search) {
        String needle = search == null ? null : search.trim().toLowerCase(Locale.ROOT);
        return contentTypes.findAllWithFieldsByKindIn(kinds).stream()
                .filter(type -> matches(type, needle))
                .sorted((left, right) -> left.getName().compareToIgnoreCase(right.getName()))
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public ContentTypeResponse get(String uid, Set<ContentTypeKind> kinds) {
        return toResponse(require(uid, kinds));
    }

    @Transactional
    public ContentTypeResponse update(String uid,
                                      UpdateContentTypeRequest request,
                                      Set<ContentTypeKind> kinds,
                                      CurrentUser actor) {
        graphLock.acquire();
        ContentType type = requireForUpdate(uid, kinds);
        String apiId = request.apiId() == null ? type.getApiId() : request.apiId().trim();
        validator.validateDefinition(type.getUid(), apiId, request.legacy());
        if (!apiId.equals(type.getApiId()) && contentTypes.existsByApiIdAndIdNot(apiId, type.getId())) {
            throw new ApiException(ErrorCode.DUPLICATE_KEY, "Content type apiId '" + apiId + "' is already in use.");
        }

        String titleField = trimToNull(request.titleField());
        validator.validateFields(type.getKind(), type.getUid(), titleField, request.fields());

        boolean entriesExist = entryUsage.hasEntries(type.getId());
        boolean structural = applyFields(type, request.fields(), entriesExist);
        boolean apiChanged = !apiId.equals(type.getApiId());
        boolean titleChanged = !Objects.equals(titleField, type.getTitleField());
        structural = structural || apiChanged || titleChanged;

        type.describe(request.name().trim(), trimToNull(request.description()), trimToNull(request.icon()));
        type.changeApiId(apiId);
        type.changeTitleField(titleField);
        type.changeLegacy(request.legacy());
        if (structural) {
            type.bumpVersion();
        }
        contentTypes.saveAndFlush(type);
        if (structural) {
            snapshot(type, actor);
        }
        return toResponse(type);
    }

    @Transactional
    public ContentTypeResponse replaceFields(String uid,
                                             List<FieldRequest> fields,
                                             Set<ContentTypeKind> kinds,
                                             CurrentUser actor) {
        graphLock.acquire();
        ContentType type = requireForUpdate(uid, kinds);
        validator.validateFields(type.getKind(), type.getUid(), type.getTitleField(), fields);
        return persistFieldChange(type, fields, actor);
    }

    @Transactional
    public ContentTypeResponse addField(String uid,
                                        FieldRequest field,
                                        Set<ContentTypeKind> kinds,
                                        CurrentUser actor) {
        graphLock.acquire();
        ContentType type = requireForUpdate(uid, kinds);
        List<FieldRequest> next = currentRequests(type);
        next.add(field);
        validator.validateFields(type.getKind(), type.getUid(), type.getTitleField(), next);
        return persistFieldChange(type, next, actor);
    }

    @Transactional
    public ContentTypeResponse updateField(String uid,
                                           String key,
                                           FieldRequest field,
                                           Set<ContentTypeKind> kinds,
                                           CurrentUser actor) {
        if (!key.equals(field.key())) {
            throw new ApiException(ErrorCode.FIELD_KEY_IMMUTABLE,
                    "Field key '" + key + "' cannot be changed; rename the label instead.");
        }
        graphLock.acquire();
        ContentType type = requireForUpdate(uid, kinds);
        List<FieldRequest> next = currentRequests(type);
        int index = indexOf(next, key);
        if (index < 0) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Field '" + key + "' was not found.");
        }
        next.set(index, field);
        validator.validateFields(type.getKind(), type.getUid(), type.getTitleField(), next);
        return persistFieldChange(type, next, actor);
    }

    @Transactional
    public ContentTypeResponse removeField(String uid,
                                           String key,
                                           Set<ContentTypeKind> kinds,
                                           CurrentUser actor) {
        graphLock.acquire();
        ContentType type = requireForUpdate(uid, kinds);
        List<FieldRequest> next = currentRequests(type);
        int index = indexOf(next, key);
        if (index < 0) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Field '" + key + "' was not found.");
        }
        if (entryUsage.hasEntries(type.getId())) {
            throw new ApiException(ErrorCode.FIELD_REMOVAL_FORBIDDEN,
                    "Fields cannot be removed once entries exist.");
        }
        if (Objects.equals(type.getTitleField(), key)) {
            throw new ApiException(ErrorCode.SCHEMA_INVALID,
                    "The title field cannot be removed; choose a new titleField first.");
        }
        next.remove(index);
        validator.validateFields(type.getKind(), type.getUid(), type.getTitleField(), next);
        return persistFieldChange(type, next, actor);
    }

    @Transactional
    public void delete(String uid, Set<ContentTypeKind> kinds) {
        graphLock.acquire();
        ContentType type = requireForUpdate(uid, kinds);
        if (type.getKind() == ContentTypeKind.COMPONENT) {
            if (usage.isComponentReferenced(uid) || entryUsage.componentValuesExist(uid)) {
                throw new ApiException(ErrorCode.CONFLICT,
                        "Component '" + uid + "' is still referenced by a schema field or entry data.");
            }
        } else if (usage.isRelationTarget(uid)) {
            throw new ApiException(ErrorCode.CONFLICT,
                    "Content type '" + uid + "' is still the target of a relation field.");
        }
        if (entryUsage.hasEntries(type.getId())) {
            throw new ApiException(ErrorCode.CONFLICT,
                    "Content type '" + uid + "' cannot be deleted while entries exist.");
        }
        contentTypes.delete(type);
        contentTypes.flush();
    }

    @Transactional(readOnly = true)
    public List<SchemaVersionSummary> history(String uid, Set<ContentTypeKind> kinds) {
        ContentType type = require(uid, kinds);
        return versions.findSummaries(type.getId());
    }

    @Transactional(readOnly = true)
    public SchemaVersionResponse version(String uid, int version, Set<ContentTypeKind> kinds) {
        ContentType type = require(uid, kinds);
        ContentTypeVersion row = versions.findByContentTypeIdAndVersion(type.getId(), version)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND,
                        "Schema version " + version + " was not found."));
        return new SchemaVersionResponse(row.getVersion(), row.getSnapshot(), row.getCreatedAt());
    }

    @Transactional(readOnly = true)
    public ComponentUsageResponse componentUsage(String uid) {
        ContentType type = require(uid, Set.of(ContentTypeKind.COMPONENT));
        List<ComponentUsageResponse.Usage> usages = usage.findComponentUsages(type.getUid()).stream()
                .map(row -> new ComponentUsageResponse.Usage(
                        row.contentTypeUid(),
                        row.contentTypeName(),
                        ContentTypeKind.valueOf(row.kind()).wire(),
                        row.fieldKey(),
                        row.fieldName(),
                        row.mode()))
                .toList();
        return new ComponentUsageResponse(type.getUid(), usages);
    }

    public ContentTypeResponse toResponse(ContentType type) {
        return new ContentTypeResponse(
                type.getUid(),
                type.getName(),
                type.getApiId(),
                type.getKind().wire(),
                type.getIcon(),
                type.getDescription(),
                type.getVersion(),
                type.getTitleField(),
                type.getFields().stream().map(fieldMapper::toResponse).toList(),
                type.getCreatedAt(),
                type.getUpdatedAt(),
                type.getLegacy() == null ? null : new LinkedHashMap<>(type.getLegacy()));
    }

    private ContentTypeResponse persistFieldChange(ContentType type, List<FieldRequest> fields, CurrentUser actor) {
        boolean entriesExist = entryUsage.hasEntries(type.getId());
        boolean structural = applyFields(type, fields, entriesExist);
        if (structural) {
            type.bumpVersion();
        }
        contentTypes.saveAndFlush(type);
        if (structural) {
            snapshot(type, actor);
        }
        return toResponse(type);
    }

    /**
     * Validates nothing here: callers validate first. Applies the incoming field list
     * (add/remove/reorder/update by key) and reports whether it is a structural change.
     */
    private boolean applyFields(ContentType type, List<FieldRequest> fields, boolean entriesExist) {
        List<FieldResponse> current = type.getFields().stream().map(fieldMapper::toResponse).toList();
        List<FieldResponse> incoming = fields.stream().map(fieldMapper::toResponse).toList();
        if (entriesExist) {
            requireNonDestructive(current, incoming);
        }
        boolean structural = !structuralView(current).equals(structuralView(incoming));
        mergeFields(type, fields);
        return structural;
    }

    private void requireNonDestructive(List<FieldResponse> current, List<FieldResponse> incoming) {
        Map<String, FieldResponse> existing = new LinkedHashMap<>();
        current.forEach(field -> existing.put(field.key(), field));
        Map<String, FieldResponse> next = new LinkedHashMap<>();
        incoming.forEach(field -> next.put(field.key(), field));

        for (FieldResponse field : incoming) {
            FieldResponse old = existing.get(field.key());
            if (old != null && !old.type().equals(field.type())) {
                throw new ApiException(ErrorCode.FIELD_TYPE_IMMUTABLE,
                        "Field '" + field.key() + "' cannot change type once entries exist.");
            }
        }
        for (FieldResponse field : current) {
            if (!next.containsKey(field.key())) {
                throw new ApiException(ErrorCode.FIELD_REMOVAL_FORBIDDEN,
                        "Field '" + field.key() + "' cannot be removed once entries exist.");
            }
        }
    }

    private void mergeFields(ContentType type, List<FieldRequest> fields) {
        Map<String, ContentTypeField> remaining = new LinkedHashMap<>();
        type.getFields().forEach(field -> remaining.put(field.getKey(), field));

        List<ContentTypeField> ordered = new ArrayList<>();
        for (int index = 0; index < fields.size(); index++) {
            FieldRequest request = fields.get(index);
            ContentTypeField field = remaining.remove(request.key());
            if (field == null) {
                field = new ContentTypeField(type);
            }
            fieldMapper.apply(field, request);
            field.setPosition(index);
            ordered.add(field);
        }
        type.getFields().clear();
        type.getFields().addAll(ordered);
    }

    private void snapshot(ContentType type, CurrentUser actor) {
        UUID actorId = actor == null ? null : actor.id();
        versions.save(new ContentTypeVersion(type.getId(), type.getVersion(),
                objectMapper.valueToTree(toResponse(type)), actorId));
        versions.flush();
    }

    private ContentType require(String uid, Set<ContentTypeKind> kinds) {
        ContentType type = contentTypes.findByUid(uid)
                .orElseThrow(() -> notFound(uid));
        if (!kinds.contains(type.getKind())) {
            throw notFound(uid);
        }
        return type;
    }

    private ContentType requireForUpdate(String uid, Set<ContentTypeKind> kinds) {
        ContentType type = contentTypes.findForUpdate(uid)
                .orElseThrow(() -> notFound(uid));
        if (!kinds.contains(type.getKind())) {
            throw notFound(uid);
        }
        return type;
    }

    private ApiException notFound(String uid) {
        return new ApiException(ErrorCode.NOT_FOUND, "Content type '" + uid + "' was not found.");
    }

    private List<FieldRequest> currentRequests(ContentType type) {
        return new ArrayList<>(type.getFields().stream().map(fieldMapper::toRequest).toList());
    }

    private static int indexOf(List<FieldRequest> fields, String key) {
        for (int index = 0; index < fields.size(); index++) {
            if (fields.get(index).key().equals(key)) {
                return index;
            }
        }
        return -1;
    }

    private List<FieldResponse> structuralView(List<FieldResponse> fields) {
        return fields.stream().map(fieldMapper::structuralView).toList();
    }

    private static boolean matches(ContentType type, String needle) {
        if (needle == null || needle.isEmpty()) {
            return true;
        }
        return type.getName().toLowerCase(Locale.ROOT).contains(needle)
                || type.getUid().contains(needle)
                || type.getApiId().contains(needle);
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
