package com.cms.entry.service;

import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.common.response.FieldError;
import com.cms.contenttype.dto.EntryFieldSpec;
import com.cms.contenttype.dto.EntrySchemaSpec;
import com.cms.entry.domain.MediaReference;
import com.cms.entry.domain.RelationReference;
import com.cms.entry.repository.EntryReferenceLookup;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Schema-driven entry value validation. It never rewrites or drops values: unknown keys
 * (including the frontend's internal {@code __legacy*} keys) are preserved untouched, and
 * errors are reported per field so the editor can highlight the offending input.
 */
@Component
public class FieldValueValidator {

    private static final int MAX_DEPTH = 5;
    private static final int MAX_ERRORS = 25;
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]{2,}$");
    private static final Pattern COLOR = Pattern.compile("^#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6})$");
    private static final Pattern UID = Pattern.compile("^[\\p{L}\\p{N}]+(?:[-_][\\p{L}\\p{N}]+)*$");

    private final EntryReferenceLookup references;

    public FieldValueValidator(EntryReferenceLookup references) {
        this.references = references;
    }

    /**
     * Validates the document and returns the derived relation/media indexes. Throws
     * {@link ErrorCode#ENTRY_VALIDATION_FAILED} with all field errors when invalid.
     */
    public ValidationOutcome validate(EntrySchemaSpec schema, JsonNode data,
                                      Map<String, EntrySchemaSpec> componentSchemas) {
        Context context = new Context(componentSchemas);
        if (data == null || !data.isObject()) {
            context.error("data", "OBJECT_REQUIRED", "Entry data must be a JSON object.");
        } else {
            validateFields(schema.fields(), (ObjectNode) data, "data", context, 0);
        }
        validateRelationTargets(context);
        if (!context.errors.isEmpty()) {
            throw new ApiException(ErrorCode.ENTRY_VALIDATION_FAILED,
                    "Entry data is invalid.", context.errors);
        }
        return new ValidationOutcome(List.copyOf(context.relations), List.copyOf(context.mediaRefs));
    }

    private void validateFields(List<EntryFieldSpec> fields, ObjectNode values, String basePath,
                                Context context, int depth) {
        for (EntryFieldSpec field : fields) {
            if (context.errors.size() >= MAX_ERRORS) {
                return;
            }
            JsonNode value = values.get(field.key());
            String path = basePath + "." + field.key();
            if (isEmpty(value)) {
                if (field.required()) {
                    context.error(path, "REQUIRED", field.name() + " is required.");
                }
                continue;
            }
            validateField(field, value, path, context, depth);
        }
    }

    private void validateField(EntryFieldSpec field, JsonNode value, String path,
                               Context context, int depth) {
        switch (field.type()) {
            case "Text", "Textarea", "Rich Text" -> validateText(field, value, path, context);
            case "Email" -> {
                if (validateText(field, value, path, context) && !EMAIL.matcher(value.textValue()).matches()) {
                    context.error(path, "INVALID_EMAIL", field.name() + " must be a valid email address.");
                }
            }
            case "URL" -> {
                if (validateText(field, value, path, context) && !isHttpUrl(value.textValue())) {
                    context.error(path, "INVALID_URL", field.name() + " must be an absolute http(s) URL.");
                }
            }
            case "Color" -> {
                if (validateText(field, value, path, context) && !COLOR.matcher(value.textValue()).matches()) {
                    context.error(path, "INVALID_COLOR", field.name() + " must be a hex colour.");
                }
            }
            case "UID" -> validateUid(field, value, path, context);
            case "Number" -> validateNumber(field, value, path, context);
            case "Decimal" -> validateDecimal(field, value, path, context);
            case "Boolean" -> {
                if (!value.isBoolean()) {
                    context.error(path, "BOOLEAN_REQUIRED", field.name() + " must be true or false.");
                }
            }
            case "Date" -> {
                if (!value.isTextual()) {
                    context.error(path, "TEXT_REQUIRED", field.name() + " must be an ISO date string.");
                } else {
                    try {
                        LocalDate.parse(value.textValue());
                    } catch (DateTimeParseException ex) {
                        context.error(path, "INVALID_DATE", field.name() + " must be an ISO date (yyyy-MM-dd).");
                    }
                }
            }
            case "DateTime" -> {
                if (!value.isTextual()) {
                    context.error(path, "TEXT_REQUIRED", field.name() + " must be an ISO date-time string.");
                } else if (!isDateTime(value.textValue())) {
                    context.error(path, "INVALID_DATETIME", field.name() + " must be an ISO date-time with an offset.");
                }
            }
            case "Select", "Radio" -> validateChoice(field, value, path, context, false);
            case "Multi-select", "Checkbox" -> validateChoice(field, value, path, context, true);
            case "Media" -> validateMedia(field, value, path, context, false);
            case "Multiple Media" -> validateMedia(field, value, path, context, true);
            case "Relation" -> validateRelation(field, value, path, context);
            case "JSON" -> {
                // Any JSON value is valid, including arrays and objects; null is "empty".
            }
            case "Component" -> validateComponent(field, value, path, context, depth);
            case "Dynamic Zone" -> validateDynamicZone(field, value, path, context, depth);
            default -> context.error(path, "UNSUPPORTED_FIELD_TYPE",
                    "Field type '" + field.type() + "' is not supported.");
        }
    }

    private boolean validateText(EntryFieldSpec field, JsonNode value, String path, Context context) {
        if (!value.isTextual()) {
            context.error(path, "TEXT_REQUIRED", field.name() + " must be a string.");
            return false;
        }
        String text = value.textValue();
        int length = text.codePointCount(0, text.length());
        if (field.minLength() != null && length < field.minLength()) {
            context.error(path, "MIN_LENGTH",
                    field.name() + " must be at least " + field.minLength() + " characters.");
        }
        if (field.maxLength() != null && length > field.maxLength()) {
            context.error(path, "MAX_LENGTH",
                    field.name() + " must be at most " + field.maxLength() + " characters.");
        }
        return true;
    }

    private void validateUid(EntryFieldSpec field, JsonNode value, String path, Context context) {
        if (!validateText(field, value, path, context)) {
            return;
        }
        String text = value.textValue();
        if (text.codePointCount(0, text.length()) > 200) {
            context.error(path, "MAX_LENGTH", field.name() + " must be at most 200 characters.");
        } else if (!UID.matcher(text).matches()) {
            context.error(path, "INVALID_UID",
                    field.name() + " may contain letters, numbers, '-' and '_' only.");
        }
    }

    private void validateNumber(EntryFieldSpec field, JsonNode value, String path, Context context) {
        if (!value.isNumber()) {
            context.error(path, "NUMBER_REQUIRED", field.name() + " must be a number.");
            return;
        }
        BigDecimal number = value.decimalValue();
        if (number.stripTrailingZeros().scale() > 0) {
            context.error(path, "PRECISION", field.name() + " must be a whole number.");
        }
        checkBounds(field, number, path, context);
    }

    private void validateDecimal(EntryFieldSpec field, JsonNode value, String path, Context context) {
        if (!value.isNumber()) {
            context.error(path, "NUMBER_REQUIRED", field.name() + " must be a number.");
            return;
        }
        BigDecimal number = value.decimalValue();
        if (field.precision() != null && Math.max(0, number.stripTrailingZeros().scale()) > field.precision()) {
            context.error(path, "PRECISION",
                    field.name() + " allows at most " + field.precision() + " decimal places.");
        }
        checkBounds(field, number, path, context);
    }

    private void checkBounds(EntryFieldSpec field, BigDecimal number, String path, Context context) {
        if (field.min() != null && number.compareTo(field.min()) < 0) {
            context.error(path, "MIN_VALUE",
                    field.name() + " must be at least " + field.min().stripTrailingZeros().toPlainString() + ".");
        }
        if (field.max() != null && number.compareTo(field.max()) > 0) {
            context.error(path, "MAX_VALUE",
                    field.name() + " must be at most " + field.max().stripTrailingZeros().toPlainString() + ".");
        }
    }

    private void validateChoice(EntryFieldSpec field, JsonNode value, String path,
                                Context context, boolean many) {
        boolean expectsArray = many || field.multiple();
        if (expectsArray) {
            if (!value.isArray()) {
                context.error(path, "ARRAY_REQUIRED", field.name() + " must be an array of options.");
                return;
            }
            for (int i = 0; i < value.size(); i++) {
                validateOption(field, value.get(i), path + "[" + i + "]", context);
            }
        } else {
            validateOption(field, value, path, context);
        }
    }

    private void validateOption(EntryFieldSpec field, JsonNode value, String path, Context context) {
        if (!value.isTextual()) {
            context.error(path, "TEXT_REQUIRED", field.name() + " must be one of the configured options.");
            return;
        }
        if (!field.options().isEmpty() && !field.options().contains(value.textValue())) {
            context.error(path, "INVALID_OPTION",
                    field.name() + " must be one of: " + String.join(", ", field.options()) + ".");
        }
    }

    private void validateMedia(EntryFieldSpec field, JsonNode value, String path,
                               Context context, boolean many) {
        boolean expectsArray = many || field.multiple();
        if (expectsArray) {
            if (!value.isArray()) {
                context.error(path, "ARRAY_REQUIRED", field.name() + " must be an array of media references.");
                return;
            }
            for (int i = 0; i < value.size(); i++) {
                validateMediaRef(field, value.get(i), path + "[" + i + "]", context, i);
            }
        } else {
            validateMediaRef(field, value, path, context, 0);
        }
    }

    private void validateMediaRef(EntryFieldSpec field, JsonNode value, String path,
                                  Context context, int index) {
        if (!value.isObject()) {
            context.error(path, "INVALID_MEDIA_REFERENCE",
                    field.name() + " must be a media reference with an 'id'.");
            return;
        }
        JsonNode id = value.get("id");
        if (id == null || !id.isTextual() || parseUuid(id.textValue()) == null) {
            context.error(path + ".id", "INVALID_MEDIA_REFERENCE",
                    field.name() + " media id must be a UUID.");
            return;
        }
        JsonNode alt = value.get("alt");
        if (alt != null && !alt.isNull() && !alt.isTextual()) {
            context.error(path + ".alt", "TEXT_REQUIRED", "Media alt text must be a string.");
        }
        JsonNode mime = value.get("mimeType");
        if (mime != null && mime.isTextual() && !field.mediaTypes().isEmpty()
                && field.mediaTypes().stream().noneMatch(pattern -> mimeMatches(pattern, mime.textValue()))) {
            context.error(path + ".mimeType", "INVALID_MEDIA_TYPE",
                    field.name() + " does not accept media type " + mime.textValue() + ".");
        }
        context.mediaRefs.add(new MediaReference(field.key(), UUID.fromString(id.textValue()),
                index, jsonPointer(path), field.mediaTypes()));
    }

    private void validateRelation(EntryFieldSpec field, JsonNode value, String path, Context context) {
        boolean many = "many".equalsIgnoreCase(field.cardinality()) || field.multiple();
        if (many) {
            if (!value.isArray()) {
                context.error(path, "ARRAY_REQUIRED", field.name() + " must be an array of relations.");
                return;
            }
            for (int i = 0; i < value.size(); i++) {
                validateRelationRef(field, value.get(i), path + "[" + i + "]", context, i);
            }
        } else {
            validateRelationRef(field, value, path, context, 0);
        }
    }

    private void validateRelationRef(EntryFieldSpec field, JsonNode value, String path,
                                     Context context, int position) {
        if (!value.isObject()) {
            context.error(path, "INVALID_RELATION_REFERENCE",
                    field.name() + " must be an entry reference with an 'id'.");
            return;
        }
        JsonNode id = value.get("id");
        UUID targetId = id == null || !id.isTextual() ? null : parseUuid(id.textValue());
        if (targetId == null) {
            context.error(path + ".id", "INVALID_RELATION_REFERENCE",
                    field.name() + " relation id must be a UUID.");
            return;
        }
        JsonNode type = value.get("type");
        if (type != null && type.isTextual() && !type.textValue().equals(field.target())) {
            context.error(path + ".type", "RELATION_TARGET_TYPE",
                    field.name() + " must reference content type '" + field.target() + "'.");
            return;
        }
        context.relations.add(new RelationReference(field.key(), targetId, position, field.target()));
        context.pendingTargets.add(new PendingTarget(path + ".id", targetId, field.target()));
    }

    private void validateComponent(EntryFieldSpec field, JsonNode value, String path,
                                   Context context, int depth) {
        if (depth >= MAX_DEPTH) {
            context.error(path, "DEPTH_EXCEEDED",
                    "Component nesting deeper than " + MAX_DEPTH + " levels is not supported.");
            return;
        }
        if (!value.isObject()) {
            context.error(path, "OBJECT_REQUIRED", field.name() + " must be a component object.");
            return;
        }
        String componentUid = field.component();
        if (componentUid == null || componentUid.isBlank()) {
            context.error(path, "COMPONENT_REQUIRED", field.name() + " has no component configured.");
            return;
        }
        EntrySchemaSpec component = context.components.get(componentUid);
        if (component == null) {
            context.error(path, "COMPONENT_UNKNOWN",
                    "Component '" + componentUid + "' no longer exists.");
            return;
        }
        validateFields(component.fields(), (ObjectNode) value, path, context, depth + 1);
    }

    private void validateDynamicZone(EntryFieldSpec field, JsonNode value, String path,
                                     Context context, int depth) {
        if (depth >= MAX_DEPTH) {
            context.error(path, "DEPTH_EXCEEDED",
                    "Component nesting deeper than " + MAX_DEPTH + " levels is not supported.");
            return;
        }
        if (!value.isArray()) {
            context.error(path, "ARRAY_REQUIRED", field.name() + " must be an array of blocks.");
            return;
        }
        for (int i = 0; i < value.size(); i++) {
            JsonNode block = value.get(i);
            String blockPath = path + "[" + i + "]";
            if (!block.isObject()) {
                context.error(blockPath, "OBJECT_REQUIRED", "Each block must be an object.");
                continue;
            }
            JsonNode componentNode = block.get("component");
            if (componentNode == null || !componentNode.isTextual() || componentNode.textValue().isBlank()) {
                context.error(blockPath + ".component", "COMPONENT_REQUIRED",
                        "Each block must name a component.");
                continue;
            }
            String componentUid = componentNode.textValue();
            if (!field.components().contains(componentUid)) {
                context.error(blockPath + ".component", "COMPONENT_UNKNOWN",
                        "Component '" + componentUid + "' is not allowed in " + field.name() + ".");
                continue;
            }
            EntrySchemaSpec component = context.components.get(componentUid);
            if (component == null) {
                context.error(blockPath + ".component", "COMPONENT_UNKNOWN",
                        "Component '" + componentUid + "' no longer exists.");
                continue;
            }
            JsonNode fieldsNode = block.get("fields");
            if (fieldsNode == null || !fieldsNode.isObject()) {
                context.error(blockPath + ".fields", "OBJECT_REQUIRED",
                        "Each block must contain a 'fields' object.");
                continue;
            }
            JsonNode id = block.get("id");
            if (id != null && !id.isNull() && !id.isTextual()) {
                context.error(blockPath + ".id", "TEXT_REQUIRED", "Block id must be a string.");
            }
            validateFields(component.fields(), (ObjectNode) fieldsNode,
                    blockPath + ".fields", context, depth + 1);
        }
    }

    private void validateRelationTargets(Context context) {
        if (context.pendingTargets.isEmpty()) {
            return;
        }
        Set<UUID> ids = new LinkedHashSet<>();
        context.pendingTargets.forEach(target -> ids.add(target.id()));
        Map<UUID, String> types = references.findTypeUids(ids);
        for (int i = 0; i < context.pendingTargets.size() && context.errors.size() < MAX_ERRORS; i++) {
            PendingTarget target = context.pendingTargets.get(i);
            String actualType = types.get(target.id());
            if (actualType == null) {
                context.error(target.path(), "RELATION_TARGET_NOT_FOUND",
                        "Related entry " + target.id() + " was not found.");
            } else if (!actualType.equals(target.expectedType())) {
                context.error(target.path(), "RELATION_TARGET_TYPE",
                        "Related entry is of type '" + actualType + "', expected '"
                                + target.expectedType() + "'.");
            }
        }
        if (!context.errors.isEmpty()) {
            context.relations.clear();
        }
    }

    private String jsonPointer(String path) {
        String relative = path.startsWith("data") ? path.substring(4) : path;
        return relative.replaceAll("\\[(\\d+)]", "/$1").replace('.', '/');
    }

    private boolean isHttpUrl(String value) {
        try {
            URI uri = URI.create(value);
            return uri.isAbsolute() && ("http".equalsIgnoreCase(uri.getScheme())
                    || "https".equalsIgnoreCase(uri.getScheme())) && uri.getHost() != null;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private boolean isDateTime(String value) {
        try {
            Instant.parse(value);
            return true;
        } catch (DateTimeParseException ignored) {
            try {
                OffsetDateTime.parse(value);
                return true;
            } catch (DateTimeParseException ex) {
                return false;
            }
        }
    }

    private boolean mimeMatches(String pattern, String mimeType) {
        if (pattern == null || pattern.isBlank()) {
            return true;
        }
        String normalized = pattern.toLowerCase(Locale.ROOT).trim();
        String actual = mimeType.toLowerCase(Locale.ROOT).trim();
        if (normalized.endsWith("/*")) {
            return actual.startsWith(normalized.substring(0, normalized.length() - 1));
        }
        return normalized.equals(actual);
    }

    private static UUID parseUuid(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    static boolean isEmpty(JsonNode value) {
        if (value == null || value.isNull()) {
            return true;
        }
        if (value.isTextual()) {
            return value.textValue().isBlank();
        }
        if (value.isArray() || value.isObject()) {
            return value.isEmpty();
        }
        return false;
    }

    private static final class Context {
        private final Map<String, EntrySchemaSpec> components;
        private final List<FieldError> errors = new ArrayList<>();
        private final List<RelationReference> relations = new ArrayList<>();
        private final List<PendingTarget> pendingTargets = new ArrayList<>();
        private final List<MediaReference> mediaRefs = new ArrayList<>();

        private Context(Map<String, EntrySchemaSpec> components) {
            this.components = components;
        }

        private void error(String path, String code, String message) {
            if (errors.size() < MAX_ERRORS) {
                errors.add(new FieldError(path, code, message));
            }
        }
    }

    private record PendingTarget(String path, UUID id, String expectedType) {
    }

    public record ValidationOutcome(List<RelationReference> relations,
                                    List<MediaReference> mediaRefs) {
    }
}
