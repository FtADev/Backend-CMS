package com.cms.delivery.service;

import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.common.response.FieldError;
import com.cms.common.response.PageResponse;
import com.cms.common.web.Pagination;
import com.cms.delivery.dto.DeliveryDocument;
import com.cms.delivery.dto.DeliveryPage;
import com.cms.delivery.dto.PublicContentTypeResponse;
import com.cms.delivery.dto.PublicDocumentResponse;
import com.cms.delivery.dto.PublicFieldResponse;
import com.cms.delivery.repository.DeliveryRepository;
import com.cms.delivery.repository.DeliveryRepository.PublicField;
import com.cms.delivery.repository.DeliveryRepository.PublicType;
import com.cms.entry.dto.EntryFilterClause;
import com.cms.entry.service.EntryFilterParser;
import com.cms.locale.service.LocaleService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Anonymous delivery. The only entry source is {@link DeliveryRepository}, whose entry
 * queries select published_data and require status = PUBLISHED. A requested field or
 * populate parameter can narrow the public allowlist but can never widen it.
 */
@Service
public class DeliveryService {

    private static final Map<String, String> SORT_FIELDS = Map.of(
            "title", "title",
            "slug", "slug",
            "publishedAt", "publishedAt");
    private static final int MAX_FIELDS = 50;
    private static final int MAX_POPULATE = 5;

    private final DeliveryRepository delivery;
    private final LocaleService locales;
    private final EntryFilterParser filterParser;
    private final PublicDataProjector projector;
    private final ObjectMapper objectMapper;

    public DeliveryService(DeliveryRepository delivery, LocaleService locales,
                           EntryFilterParser filterParser, PublicDataProjector projector,
                           ObjectMapper objectMapper) {
        this.delivery = delivery;
        this.locales = locales;
        this.filterParser = filterParser;
        this.projector = projector;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public List<PublicContentTypeResponse> contentTypes() {
        return catalog().values().stream()
                .filter(this::isPublicType)
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public PublicContentTypeResponse contentType(String apiId) {
        return toResponse(requirePublicType(apiId));
    }

    @Transactional(readOnly = true)
    public DeliveryPage collection(String apiId, String locale, int page, int size,
                                   String sort, String fields, String populate,
                                   MultiValueMap<String, String> params) {
        PublicType type = requirePublicType(apiId);
        Map<String, PublicType> catalog = catalog();
        Set<String> requested = requestedFields(type, fields);
        Set<String> populated = requestedPopulate(type, populate);
        String actualLocale = locales.publicCollectionLocale(locale);
        List<EntryFilterClause> filters = filterParser.parse(params,
                type.fields().stream().filter(PublicField::publicRead)
                        .map(PublicField::key).collect(java.util.stream.Collectors.toSet()));
        Pageable pageable = Pagination.pageable(page, size, sort, SORT_FIELDS);
        long total = delivery.count(type.id(), actualLocale, filters);
        List<PublicDocumentResponse> data = delivery.page(type.id(), actualLocale, filters, pageable)
                .stream()
                .map(row -> document(type, row, catalog, requested, populated, actualLocale))
                .toList();
        PageResponse<PublicDocumentResponse> body = PageResponse.of(data, pageable, total);
        return new DeliveryPage(body, listEtag(type, actualLocale, pageable, total, data), actualLocale);
    }

    @Transactional(readOnly = true)
    public DeliveryDocument document(String apiId, String slug, String locale,
                                     String fields, String populate) {
        PublicType type = requirePublicType(apiId);
        Map<String, PublicType> catalog = catalog();
        Set<String> requested = requestedFields(type, fields);
        Set<String> populated = requestedPopulate(type, populate);
        for (String candidate : locales.publicFallbackChain(locale)) {
            var found = type.kind().equals("SINGLE")
                    ? delivery.findSingle(type.id(), candidate)
                    : delivery.findBySlug(type.id(), candidate, slug);
            if (found.isPresent()) {
                DeliveryRepository.PublishedRow row = found.get();
                PublicDocumentResponse response = document(type, row, catalog, requested, populated,
                        candidate);
                return new DeliveryDocument(response, documentEtag(row), candidate);
            }
        }
        throw new ApiException(ErrorCode.NOT_FOUND,
                "The requested document was not found.");
    }

    private PublicDocumentResponse document(PublicType type, DeliveryRepository.PublishedRow row,
                                            Map<String, PublicType> catalog, Set<String> requested,
                                            Set<String> populated, String locale) {
        JsonNode data = parse(row.publishedJson());
        JsonNode projected = projector.project(type, data, requested, populated, catalog, locale);
        return new PublicDocumentResponse(row.id(), type.uid(), row.slug(),
                row.locale(), row.publishedAt(), projected);
    }

    private PublicType requirePublicType(String apiId) {
        PublicType type = catalog().values().stream()
                .filter(candidate -> candidate.apiId().equals(apiId))
                .findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND,
                        "The requested content type was not found."));
        if (!isPublicType(type)) {
            throw new ApiException(ErrorCode.NOT_FOUND,
                    "The requested content type was not found.");
        }
        return type;
    }

    private boolean isPublicType(PublicType type) {
        return type.publicApiEnabled() && !"COMPONENT".equals(type.kind());
    }

    private Map<String, PublicType> catalog() {
        Map<String, PublicType> result = new java.util.LinkedHashMap<>();
        for (PublicType type : delivery.types()) {
            result.putIfAbsent(type.uid(), type);
        }
        return result;
    }

    private Set<String> requestedFields(PublicType type, String fields) {
        Set<String> allowed = type.fields().stream().filter(PublicField::publicRead)
                .map(PublicField::key).collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        if (!StringUtils.hasText(fields)) {
            return Set.of();
        }
        List<String> names = new ArrayList<>();
        for (String part : fields.split(",")) {
            String name = part.trim();
            if (name.isEmpty()) {
                continue;
            }
            if (!allowed.contains(name)) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED,
                        "Field '" + name + "' is not publicly readable.",
                        List.of(new FieldError("fields", "UNKNOWN_FIELD",
                                "The field is not part of the public allowlist.")));
            }
            names.add(name);
        }
        if (names.size() > MAX_FIELDS) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "At most " + MAX_FIELDS + " fields may be selected.");
        }
        return Set.copyOf(names);
    }

    private Set<String> requestedPopulate(PublicType type, String populate) {
        if (!StringUtils.hasText(populate)) {
            return Set.of();
        }
        Set<String> relationFields = type.fields().stream()
                .filter(PublicField::publicRead)
                .filter(field -> "Relation".equals(field.type()))
                .map(PublicField::key)
                .collect(java.util.stream.Collectors.toSet());
        Set<String> result = new LinkedHashSet<>();
        for (String part : populate.split(",")) {
            String name = part.trim();
            if (name.isEmpty()) {
                continue;
            }
            if (!relationFields.contains(name)) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED,
                        "Field '" + name + "' is not a publicly readable relation.",
                        List.of(new FieldError("populate", "UNKNOWN_FIELD",
                                "The field is not part of the public allowlist.")));
            }
            result.add(name);
        }
        if (result.size() > MAX_POPULATE) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "At most " + MAX_POPULATE + " relations may be populated.");
        }
        return Set.copyOf(result);
    }

    private PublicContentTypeResponse toResponse(PublicType type) {
        List<PublicFieldResponse> fields = type.fields().stream()
                .filter(PublicField::publicRead)
                .map(field -> new PublicFieldResponse(field.key(), field.name(), field.type(),
                        field.required(), field.localized(), field.help(), field.options(),
                        field.target(), field.cardinality(), field.min(), field.max(),
                        field.minLength(), field.maxLength(), field.precision(), field.multiple(),
                        field.component(), field.components(), field.mediaTypes()))
                .toList();
        return new PublicContentTypeResponse(type.uid(), type.apiId(), type.name(),
                type.description(), wireKind(type.kind()), fields);
    }

    private String wireKind(String kind) {
        return switch (kind) {
            case "COLLECTION" -> "Collection Type";
            case "SINGLE" -> "Single Type";
            default -> kind;
        };
    }

    private JsonNode parse(String json) {
        try {
            return json == null ? objectMapper.createObjectNode() : objectMapper.readTree(json);
        } catch (Exception ex) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR,
                    "A published snapshot could not be read.");
        }
    }

    private String documentEtag(DeliveryRepository.PublishedRow row) {
        return "rev-" + (row.publishedRevision() == null ? 0 : row.publishedRevision())
                + "-" + (row.publishedAt() == null ? 0 : row.publishedAt().toEpochMilli());
    }

    private String listEtag(PublicType type, String locale, Pageable pageable, long total,
                            List<PublicDocumentResponse> data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String prefix = type.uid() + "|" + locale + "|" + pageable.getPageNumber() + "|"
                    + pageable.getPageSize() + "|" + pageable.getSort() + "|" + total;
            digest.update(prefix.getBytes(StandardCharsets.UTF_8));
            for (PublicDocumentResponse item : data) {
                digest.update((item.id() + ":" + item.publishedAt() + ":" + item.locale())
                        .getBytes(StandardCharsets.UTF_8));
            }
            StringBuilder hex = new StringBuilder("list-");
            for (byte value : digest.digest()) {
                hex.append(String.format("%02x", value));
            }
            return hex.toString();
        } catch (Exception ex) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "Could not build the public ETag.");
        }
    }
}
