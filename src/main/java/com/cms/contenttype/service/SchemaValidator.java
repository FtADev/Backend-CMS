package com.cms.contenttype.service;

import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.common.response.FieldError;
import com.cms.contenttype.domain.ContentTypeKind;
import com.cms.contenttype.domain.FieldCatalog;
import com.cms.contenttype.dto.FieldRequest;
import com.cms.contenttype.repository.ContentTypeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Validates field configuration against the frontend field catalog. Unsupported or
 * malformed configuration is rejected with {@code 422 SCHEMA_INVALID}; duplicate keys are
 * a request validation failure ({@code 400 VALIDATION_FAILED}).
 */
@Service
public class SchemaValidator {

    private static final Pattern ID_PATTERN = Pattern.compile("^[a-z][a-z0-9-]{1,63}$");
    private static final Pattern KEY_PATTERN = Pattern.compile("^[a-z][a-z0-9_]{0,63}$");

    /** Public delivery route segments and reserved admin routes. */
    private static final Set<String> RESERVED_API_IDS = Set.of(
            "admin", "api", "auth", "components", "content-types", "entries", "health",
            "locales", "media", "menus", "permissions", "roles", "settings", "users");

    private final ContentTypeRepository contentTypes;
    private final ComponentGraphService componentGraph;

    public SchemaValidator(ContentTypeRepository contentTypes, ComponentGraphService componentGraph) {
        this.contentTypes = contentTypes;
        this.componentGraph = componentGraph;
    }

    public void validateDefinition(String uid, String apiId, Map<String, String> legacy) {
        if (uid == null || !ID_PATTERN.matcher(uid).matches()) {
            throw invalid("uid", "uid must be 2-64 characters of lowercase letters, digits and hyphens.");
        }
        if (apiId == null || !ID_PATTERN.matcher(apiId).matches()) {
            throw invalid("apiId", "apiId must be 2-64 characters of lowercase letters, digits and hyphens.");
        }
        if (RESERVED_API_IDS.contains(apiId.toLowerCase(Locale.ROOT))) {
            throw invalid("apiId", "apiId '" + apiId + "' is reserved.");
        }
        validateLegacy(legacy, "legacy");
    }

    @Transactional(readOnly = true)
    public void validateFields(ContentTypeKind kind, String selfUid, String titleField, List<FieldRequest> fields) {
        if (fields == null) {
            throw invalid("fields", "fields is required.");
        }
        Set<String> keys = new LinkedHashSet<>();
        for (int i = 0; i < fields.size(); i++) {
            FieldRequest field = fields.get(i);
            if (field == null) {
                throw invalid("fields[" + i + "]", "Field definition must not be null.");
            }
            if (field.key() == null || !KEY_PATTERN.matcher(field.key()).matches()) {
                throw invalid("fields[" + i + "].key",
                        "Field key must be 1-64 characters of lowercase letters, digits and underscores.");
            }
            if (!keys.add(field.key())) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Duplicate field key.",
                        List.of(new FieldError("fields[" + i + "].key", "Duplicate",
                                "Field key '" + field.key() + "' is already used in this schema.")));
            }
        }
        if (titleField != null && !keys.contains(titleField)) {
            throw invalid("titleField", "titleField must reference one of the schema's fields.");
        }

        Set<String> components = new LinkedHashSet<>(contentTypes.findUidsByKind(ContentTypeKind.COMPONENT));
        Set<String> relationTargets = new LinkedHashSet<>(
                contentTypes.findUidsByKindIn(EnumSet.of(ContentTypeKind.COLLECTION, ContentTypeKind.SINGLE)));

        Set<String> outgoing = new LinkedHashSet<>();
        for (int i = 0; i < fields.size(); i++) {
            validateField(fields.get(i), i, selfUid, components, relationTargets, outgoing);
        }

        if (kind == ContentTypeKind.COMPONENT) {
            componentGraph.requireValidGraph(selfUid, outgoing);
        } else {
            for (String componentUid : outgoing) {
                componentGraph.requireDepthWithinLimit(componentUid);
            }
        }
    }

    private void validateField(FieldRequest field,
                               int index,
                               String selfUid,
                               Set<String> components,
                               Set<String> relationTargets,
                               Set<String> outgoing) {
        String path = "fields[" + index + "]";
        String type = field.type() == null ? "" : field.type();
        if (!FieldCatalog.TYPE_SET.contains(type)) {
            throw invalid(path + ".type", "Unsupported field type '" + type + "'.");
        }

        if (field.options() != null) {
            if (!FieldCatalog.OPTION_TYPES.contains(type)) {
                throw invalid(path + ".options", "options are only supported for Select, Multi-select, Radio and Checkbox.");
            }
            if (field.options().isEmpty()) {
                throw invalid(path + ".options", "options must contain at least one value.");
            }
            if (field.options().stream().anyMatch(value -> value == null || value.isBlank())) {
                throw invalid(path + ".options", "options must not contain blank values.");
            }
            if (new HashSet<>(field.options()).size() != field.options().size()) {
                throw invalid(path + ".options", "options must be unique.");
            }
        } else if (FieldCatalog.OPTION_TYPES.contains(type)) {
            throw invalid(path + ".options", "options are required for " + type + " fields.");
        }

        if (field.target() != null) {
            if (!FieldCatalog.RELATION.equals(type)) {
                throw invalid(path + ".target", "target is only supported for Relation fields.");
            }
            if (field.target().isBlank() || !relationTargets.contains(field.target())) {
                throw invalid(path + ".target", "Relation target '" + field.target() + "' is not a content type.");
            }
        } else if (FieldCatalog.RELATION.equals(type)) {
            throw invalid(path + ".target", "Relation fields require a target content type.");
        }

        if (field.cardinality() != null) {
            if (!FieldCatalog.RELATION.equals(type)) {
                throw invalid(path + ".cardinality", "cardinality is only supported for Relation fields.");
            }
            if (!"one".equals(field.cardinality()) && !"many".equals(field.cardinality())) {
                throw invalid(path + ".cardinality", "cardinality must be 'one' or 'many'.");
            }
        }

        if (field.min() != null || field.max() != null) {
            if (!FieldCatalog.NUMERIC_TYPES.contains(type)) {
                throw invalid(path + ".min", "min/max are only supported for Number and Decimal fields.");
            }
            requireScale(field.min(), path + ".min");
            requireScale(field.max(), path + ".max");
            if (field.min() != null && field.max() != null && field.min().compareTo(field.max()) > 0) {
                throw invalid(path + ".min", "min must be less than or equal to max.");
            }
        }

        if (field.minLength() != null || field.maxLength() != null) {
            if (!FieldCatalog.TEXT_LIMIT_TYPES.contains(type)) {
                throw invalid(path + ".minLength",
                        "minLength/maxLength are only supported for text, Email, URL, Color and UID fields.");
            }
            if (field.minLength() != null && field.minLength() < 0) {
                throw invalid(path + ".minLength", "minLength must not be negative.");
            }
            if (field.maxLength() != null && field.maxLength() < 1) {
                throw invalid(path + ".maxLength", "maxLength must be at least 1.");
            }
            if (field.minLength() != null && field.maxLength() != null
                    && field.minLength() > field.maxLength()) {
                throw invalid(path + ".minLength", "minLength must be less than or equal to maxLength.");
            }
        }

        if (field.precision() != null) {
            if (!FieldCatalog.DECIMAL.equals(type)) {
                throw invalid(path + ".precision", "precision is only supported for Decimal fields.");
            }
            if (field.precision() < 0 || field.precision() > 12) {
                throw invalid(path + ".precision", "precision must be between 0 and 12.");
            }
        }

        if (Boolean.TRUE.equals(field.multiple()) && !FieldCatalog.MEDIA_TYPES.contains(type)) {
            throw invalid(path + ".multiple", "multiple is only supported for Media fields.");
        }

        if (field.component() != null) {
            if (!FieldCatalog.COMPONENT.equals(type)) {
                throw invalid(path + ".component", "component is only supported for Component fields.");
            }
            if (field.component().isBlank() || !components.contains(field.component())) {
                throw invalid(path + ".component", "Component '" + field.component() + "' does not exist.");
            }
            if (field.component().equals(selfUid)) {
                throw new ApiException(ErrorCode.COMPONENT_CYCLE,
                        "A component cannot reference itself.");
            }
            outgoing.add(field.component());
        } else if (FieldCatalog.COMPONENT.equals(type)) {
            throw invalid(path + ".component", "Component fields require a component.");
        }

        if (field.components() != null) {
            if (!FieldCatalog.DYNAMIC_ZONE.equals(type)) {
                throw invalid(path + ".components", "components is only supported for Dynamic Zone fields.");
            }
            if (field.components().isEmpty()) {
                throw invalid(path + ".components", "components must contain at least one component.");
            }
            if (new HashSet<>(field.components()).size() != field.components().size()) {
                throw invalid(path + ".components", "components must be unique.");
            }
            for (String componentUid : field.components()) {
                if (componentUid == null || componentUid.isBlank() || !components.contains(componentUid)) {
                    throw invalid(path + ".components", "Component '" + componentUid + "' does not exist.");
                }
                if (componentUid.equals(selfUid)) {
                    throw new ApiException(ErrorCode.COMPONENT_CYCLE,
                            "A component cannot reference itself.");
                }
                outgoing.add(componentUid);
            }
        } else if (FieldCatalog.DYNAMIC_ZONE.equals(type)) {
            throw invalid(path + ".components", "Dynamic Zone fields require at least one component.");
        }

        validateLegacy(field.legacy(), path + ".legacy");

        if (field.mediaTypes() != null) {
            if (!FieldCatalog.MEDIA_TYPES.contains(type)) {
                throw invalid(path + ".mediaTypes", "mediaTypes is only supported for Media fields.");
            }
            if (field.mediaTypes().isEmpty()) {
                throw invalid(path + ".mediaTypes", "mediaTypes must contain at least one value.");
            }
            if (!FieldCatalog.MEDIA_KINDS.containsAll(field.mediaTypes())) {
                throw invalid(path + ".mediaTypes", "mediaTypes must be Image, Document, Video or Audio.");
            }
        }
    }

    private void validateLegacy(Map<String, String> legacy, String path) {
        if (legacy == null) {
            return;
        }
        if (legacy.size() > 50) {
            throw invalid(path, "legacy supports at most 50 entries.");
        }
        for (Map.Entry<String, String> entry : legacy.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isBlank() || entry.getKey().length() > 64) {
                throw invalid(path, "legacy keys must be 1-64 non-blank characters.");
            }
            if (entry.getValue() == null || entry.getValue().length() > 2000) {
                throw invalid(path, "legacy values must be strings of at most 2000 characters.");
            }
        }
    }

    private void requireScale(BigDecimal value, String path) {
        if (value == null) {
            return;
        }
        if (value.stripTrailingZeros().scale() > 6) {
            throw invalid(path, "Numeric bounds support at most 6 decimal places.");
        }
    }

    private ApiException invalid(String path, String message) {
        return new ApiException(ErrorCode.SCHEMA_INVALID, "Invalid schema configuration.",
                List.of(new FieldError(path, "Invalid", message)));
    }
}
