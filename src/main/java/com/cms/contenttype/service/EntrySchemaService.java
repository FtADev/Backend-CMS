package com.cms.contenttype.service;

import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.contenttype.domain.ContentType;
import com.cms.contenttype.domain.ContentTypeField;
import com.cms.contenttype.domain.ContentTypeKind;
import com.cms.contenttype.dto.EntryFieldSpec;
import com.cms.contenttype.dto.EntrySchemaSpec;
import com.cms.contenttype.repository.ContentTypeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Read-only bridge from the content-type module to the entries module. Entry code reads
 * schema definitions here instead of duplicating field configuration or touching
 * content-type repositories.
 */
@Service
public class EntrySchemaService {

    private final ContentTypeRepository contentTypes;

    public EntrySchemaService(ContentTypeRepository contentTypes) {
        this.contentTypes = contentTypes;
    }

    @Transactional(readOnly = true)
    public EntrySchemaSpec requireEntrySchema(String uid) {
        ContentType type = contentTypes.findByUid(uid)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND,
                        "Content type '" + uid + "' was not found."));
        if (type.getKind() == ContentTypeKind.COMPONENT) {
            throw new ApiException(ErrorCode.NOT_FOUND,
                    "Content type '" + uid + "' was not found.");
        }
        return toSpec(type);
    }

    @Transactional(readOnly = true)
    public EntrySchemaSpec requireEntrySchema(UUID contentTypeId) {
        ContentType type = contentTypes.findById(contentTypeId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND,
                        "Content type was not found."));
        if (type.getKind() == ContentTypeKind.COMPONENT) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Content type was not found.");
        }
        return toSpec(type);
    }

    @Transactional(readOnly = true)
    public Map<String, EntrySchemaSpec> componentSchemas() {
        List<ContentType> components = contentTypes.findAllWithFieldsByKindIn(
                Set.of(ContentTypeKind.COMPONENT));
        return components.stream().collect(Collectors.toUnmodifiableMap(
                ContentType::getUid, this::toSpec, (left, right) -> left));
    }

    private EntrySchemaSpec toSpec(ContentType type) {
        List<EntryFieldSpec> fields = type.getFields().stream()
                .map(EntrySchemaService::toSpec)
                .toList();
        return new EntrySchemaSpec(type.getId(), type.getUid(), type.getKind(),
                type.getVersion(), type.getTitleField(), fields);
    }

    private static EntryFieldSpec toSpec(ContentTypeField field) {
        return new EntryFieldSpec(
                field.getKey(),
                field.getName(),
                field.getType(),
                field.isRequired(),
                field.isLocalized(),
                field.getOptions() == null ? List.of() : List.copyOf(field.getOptions()),
                field.getTargetUid(),
                field.getCardinality(),
                field.getMinValue(),
                field.getMaxValue(),
                field.getMinLength(),
                field.getMaxLength(),
                field.getPrecision(),
                field.isMultiple(),
                field.getComponentUid(),
                field.getComponentUids() == null ? List.of() : List.copyOf(field.getComponentUids()),
                field.getMediaTypes() == null ? List.of() : List.copyOf(field.getMediaTypes()));
    }
}
