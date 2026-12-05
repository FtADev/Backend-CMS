package com.cms.contenttype.service;

import com.cms.contenttype.domain.ContentTypeField;
import com.cms.contenttype.dto.FieldRequest;
import com.cms.contenttype.dto.FieldResponse;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Maps between the persisted field entity, the request and the response document. */
@Component
public class FieldMapper {

    public FieldResponse toResponse(ContentTypeField field) {
        return new FieldResponse(
                field.getKey(),
                field.getName(),
                field.getType(),
                field.isRequired(),
                field.isLocalized(),
                field.getHelp(),
                copy(field.getOptions()),
                field.getTargetUid(),
                field.getCardinality(),
                field.getMinValue(),
                field.getMaxValue(),
                field.getMinLength(),
                field.getMaxLength(),
                field.getPrecision(),
                field.isMultiple(),
                field.getComponentUid(),
                copy(field.getComponentUids()),
                copy(field.getMediaTypes()),
                field.isPublicRead(),
                copy(field.getLegacy()));
    }

    /** Build the response shape straight from a request, used for structural diffing. */
    public FieldResponse toResponse(FieldRequest request) {
        return new FieldResponse(
                request.key(),
                request.name(),
                request.type(),
                Boolean.TRUE.equals(request.required()),
                Boolean.TRUE.equals(request.localized()),
                request.help(),
                copy(request.options()),
                request.target(),
                request.cardinality(),
                request.min(),
                request.max(),
                request.minLength(),
                request.maxLength(),
                request.precision(),
                Boolean.TRUE.equals(request.multiple()),
                request.component(),
                copy(request.components()),
                copy(request.mediaTypes()),
                request.publicRead() == null || request.publicRead(),
                copy(request.legacy()));
    }

    public FieldRequest toRequest(ContentTypeField field) {
        return new FieldRequest(
                field.getKey(),
                field.getName(),
                field.getType(),
                field.isRequired(),
                field.isLocalized(),
                field.getHelp(),
                copy(field.getOptions()),
                field.getTargetUid(),
                field.getCardinality(),
                field.getMinValue(),
                field.getMaxValue(),
                field.getMinLength(),
                field.getMaxLength(),
                field.getPrecision(),
                field.isMultiple(),
                field.getComponentUid(),
                copy(field.getComponentUids()),
                copy(field.getMediaTypes()),
                field.isPublicRead(),
                copy(field.getLegacy()));
    }

    public void apply(ContentTypeField field, FieldRequest request) {
        field.setKey(request.key());
        field.configure(
                request.name().trim(),
                request.type().trim(),
                Boolean.TRUE.equals(request.required()),
                Boolean.TRUE.equals(request.localized()),
                blankToNull(request.help()),
                copy(request.options()),
                blankToNull(request.target()),
                blankToNull(request.cardinality()),
                request.min(),
                request.max(),
                request.minLength(),
                request.maxLength(),
                request.precision(),
                Boolean.TRUE.equals(request.multiple()),
                blankToNull(request.component()),
                copy(request.components()),
                copy(request.mediaTypes()),
                request.publicRead() == null || request.publicRead(),
                copy(request.legacy()));
    }

    /**
     * All response properties that matter for versioning. Labels, help and legacy metadata
     * are excluded: they never change the schema's structural identity.
     */
    public FieldResponse structuralView(FieldResponse field) {
        return new FieldResponse(
                field.key(), null, field.type(), field.required(), field.localized(), null,
                field.options(), field.target(), field.cardinality(), field.min(), field.max(),
                field.minLength(), field.maxLength(), field.precision(), field.multiple(),
                field.component(), field.components(), field.mediaTypes(), field.publicRead(), null);
    }

    private static List<String> copy(List<String> values) {
        return values == null ? null : new ArrayList<>(values);
    }

    private static Map<String, String> copy(Map<String, String> values) {
        return values == null ? null : new LinkedHashMap<>(values);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
