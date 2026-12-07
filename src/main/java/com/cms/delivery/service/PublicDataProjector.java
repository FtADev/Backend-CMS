package com.cms.delivery.service;

import com.cms.config.properties.MediaStorageProperties;
import com.cms.delivery.repository.DeliveryRepository;
import com.cms.delivery.repository.DeliveryRepository.MediaRow;
import com.cms.delivery.repository.DeliveryRepository.PublicField;
import com.cms.delivery.repository.DeliveryRepository.PublicType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Builds the public representation from a published JSON snapshot. Only fields declared
 * with {@code public_read = true} survive, unknown/internal keys are dropped, rich text
 * is sanitized, and media URLs are emitted only for public, non-deleted assets.
 */
@Component
public class PublicDataProjector {

    private static final int MAX_DEPTH = 5;
    private static final int MAX_RELATIONS = 25;
    private static final int MAX_BLOCKS = 50;
    private static final int MAX_MEDIA = 25;

    private final RichTextSanitizer sanitizer;
    private final DeliveryRepository delivery;
    private final ObjectMapper objectMapper;
    private final String mediaBaseUrl;

    public PublicDataProjector(RichTextSanitizer sanitizer, DeliveryRepository delivery,
                               ObjectMapper objectMapper, MediaStorageProperties storage) {
        this.sanitizer = sanitizer;
        this.delivery = delivery;
        this.objectMapper = objectMapper;
        String base = storage.publicBaseUrl() == null ? "/media" : storage.publicBaseUrl().trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        this.mediaBaseUrl = base.isBlank() ? "/media" : base;
    }

    public JsonNode project(PublicType type, JsonNode data, Set<String> requested,
                            Set<String> populate, Map<String, PublicType> catalog, String locale) {
        Context context = new Context();
        return projectObject(type, data, requested, populate, catalog, locale, context, 0);
    }

    private JsonNode projectObject(PublicType type, JsonNode value, Set<String> requested,
                                   Set<String> populate, Map<String, PublicType> catalog,
                                   String locale, Context context, int depth) {
        if (value == null || !value.isObject() || depth > MAX_DEPTH) {
            return objectMapper.createObjectNode();
        }
        ObjectNode out = objectMapper.createObjectNode();
        for (PublicField field : type.fields()) {
            if (!field.publicRead()) {
                continue;
            }
            if (!requested.isEmpty() && !requested.contains(field.key())) {
                continue;
            }
            JsonNode fieldValue = value.get(field.key());
            if (fieldValue == null || fieldValue.isNull()) {
                continue;
            }
            JsonNode projected = projectField(field, fieldValue, populate.contains(field.key()),
                    catalog, locale, context, depth);
            if (projected != null) {
                out.set(field.key(), projected);
            }
        }
        return out;
    }

    private JsonNode projectField(PublicField field, JsonNode value, boolean populate,
                                  Map<String, PublicType> catalog, String locale,
                                  Context context, int depth) {
        return switch (field.type()) {
            case "Rich Text" -> sanitize(value);
            case "Media" -> media(value, context);
            case "Multiple Media" -> media(value, context);
            case "Relation" -> relations(value, populate, catalog, locale, context, depth);
            case "Component" -> {
                PublicType component = catalog.get(field.component());
                yield component == null ? null
                        : projectObject(component, value, Set.of(), Set.of(), catalog, locale,
                        context, depth + 1);
            }
            case "Dynamic Zone" -> dynamicZone(value, field, catalog, locale, context, depth);
            default -> value.deepCopy();
        };
    }

    private JsonNode sanitize(JsonNode value) {
        if (value.isTextual()) {
            return objectMapper.getNodeFactory().textNode(sanitizer.clean(value.textValue()));
        }
        if (value.isArray()) {
            ArrayNode array = objectMapper.createArrayNode();
            value.forEach(item -> array.add(sanitize(item)));
            return array;
        }
        if (value.isObject()) {
            ObjectNode object = objectMapper.createObjectNode();
            value.fields().forEachRemaining(entry -> object.set(entry.getKey(), sanitize(entry.getValue())));
            return object;
        }
        return value.deepCopy();
    }

    private JsonNode media(JsonNode value, Context context) {
        if (value.isArray()) {
            ArrayNode array = objectMapper.createArrayNode();
            int count = 0;
            for (JsonNode item : value) {
                if (count++ >= MAX_MEDIA) {
                    break;
                }
                array.add(mediaObject(item, context));
            }
            return array;
        }
        return mediaObject(value, context);
    }

    private JsonNode mediaObject(JsonNode value, Context context) {
        if (!value.isObject()) {
            return value.deepCopy();
        }
        ObjectNode out = objectMapper.createObjectNode();
        UUID id = uuid(value.path("id").asText(null));
        if (id == null) {
            return out;
        }
        out.put("id", id.toString());
        JsonNode alt = value.get("alt");
        if (alt != null && alt.isTextual()) {
            out.put("alt", alt.textValue());
        }
        Optional<MediaRow> asset = context.media.computeIfAbsent(id, delivery::publicMedia);
        asset.ifPresent(row -> {
            out.put("url", mediaUrl(row.relativePath()));
            if (row.width() != null) {
                out.put("width", row.width());
            }
            if (row.height() != null) {
                out.put("height", row.height());
            }
            if (!out.has("alt") && row.alt() != null) {
                out.put("alt", row.alt());
            }
        });
        return out;
    }

    private JsonNode relations(JsonNode value, boolean populate,
                               Map<String, PublicType> catalog, String locale,
                               Context context, int depth) {
        if (value.isArray()) {
            ArrayNode array = objectMapper.createArrayNode();
            int count = 0;
            for (JsonNode item : value) {
                if (count++ >= MAX_RELATIONS) {
                    break;
                }
                array.add(relationObject(item, populate, catalog, locale, context, depth));
            }
            return array;
        }
        return relationObject(value, populate, catalog, locale, context, depth);
    }

    private JsonNode relationObject(JsonNode value, boolean populate,
                                    Map<String, PublicType> catalog, String locale,
                                    Context context, int depth) {
        if (!value.isObject()) {
            return objectMapper.createObjectNode();
        }
        ObjectNode out = objectMapper.createObjectNode();
        UUID id = uuid(value.path("id").asText(null));
        if (id == null) {
            return out;
        }
        out.put("id", id.toString());
        String type = value.path("type").asText(null);
        if (type != null && !type.isBlank()) {
            out.put("type", type);
        }
        if (populate && depth < MAX_DEPTH) {
            Optional<DeliveryRepository.PublishedRow> target =
                    context.relations.computeIfAbsent(id, key -> delivery.findPublishedById(key, locale));
            target.ifPresent(row -> {
                PublicType targetType = catalog.get(row.typeUid());
                if (targetType == null || !targetType.publicApiEnabled()) {
                    return;
                }
                out.put("type", row.typeUid());
                if (row.slug() != null) {
                    out.put("slug", row.slug());
                }
                out.put("locale", row.locale());
                try {
                    JsonNode parsed = objectMapper.readTree(row.publishedJson());
                    out.set("data", projectObject(targetType, parsed, Set.of(), Set.of(), catalog,
                            row.locale(), context, depth + 1));
                } catch (Exception ignored) {
                    // A malformed stored snapshot must not be exposed partially.
                }
            });
        }
        return out;
    }

    private JsonNode dynamicZone(JsonNode value, PublicField field,
                                 Map<String, PublicType> catalog, String locale,
                                 Context context, int depth) {
        if (!value.isArray()) {
            return objectMapper.createArrayNode();
        }
        ArrayNode out = objectMapper.createArrayNode();
        int count = 0;
        for (JsonNode block : value) {
            if (count++ >= MAX_BLOCKS || !block.isObject()) {
                break;
            }
            String componentUid = block.path("component").asText(null);
            PublicType component = catalog.get(componentUid);
            if (component == null || (!field.components().isEmpty()
                    && !field.components().contains(componentUid))) {
                continue;
            }
            ObjectNode projected = objectMapper.createObjectNode();
            if (block.has("id")) {
                projected.set("id", block.get("id"));
            }
            projected.put("component", componentUid);
            projected.set("fields", projectObject(component, block.path("fields"), Set.of(),
                    Set.of(), catalog, locale, context, depth + 1));
            out.add(projected);
        }
        return out;
    }

    private String mediaUrl(String relativePath) {
        if (relativePath == null || !relativePath.startsWith("public/")) {
            return null;
        }
        return mediaBaseUrl + "/" + relativePath.substring("public/".length());
    }

    private static UUID uuid(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static final class Context {
        private final Map<UUID, Optional<MediaRow>> media = new HashMap<>();
        private final Map<UUID, Optional<DeliveryRepository.PublishedRow>> relations = new HashMap<>();
    }
}
