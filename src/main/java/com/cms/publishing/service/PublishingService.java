package com.cms.publishing.service;

import com.cms.common.event.Events;
import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.common.response.FieldError;
import com.cms.common.response.PageResponse;
import com.cms.common.web.Pagination;
import com.cms.contenttype.dto.EntrySchemaSpec;
import com.cms.contenttype.service.EntrySchemaService;
import com.cms.entry.domain.EntryStatus;
import com.cms.entry.domain.MediaReference;
import com.cms.entry.service.FieldValueValidator;
import com.cms.media.service.MediaReferencePort;
import com.cms.publishing.dto.PublishingEntryView;
import com.cms.publishing.event.PublishingEvent;
import com.cms.publishing.repository.PublishingRepository;
import com.cms.security.service.Authorities.CurrentUser;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * The single publishing state machine. Every transition takes the entry row lock and
 * then applies a version-checked update, so a double click, a manual publish and a
 * scheduler tick cannot both apply the same transition.
 *
 * <p>Publication is the only operation that copies working data into
 * {@code published_data}; it appends one immutable published revision and points
 * {@code published_revision} at it in the same transaction.
 */
@Service
public class PublishingService {

    private static final int SCHEDULER_BATCH = 100;
    private static final int RETENTION = 50;

    private final PublishingRepository repository;
    private final EntrySchemaService schemas;
    private final FieldValueValidator validator;
    private final MediaReferencePort mediaReferences;
    private final ApplicationEventPublisher events;
    private final Events audit;

    public PublishingService(PublishingRepository repository,
                             EntrySchemaService schemas,
                             FieldValueValidator validator,
                             MediaReferencePort mediaReferences,
                             ApplicationEventPublisher events,
                             Events audit) {
        this.repository = repository;
        this.schemas = schemas;
        this.validator = validator;
        this.mediaReferences = mediaReferences;
        this.events = events;
        this.audit = audit;
    }

    @Transactional
    public PublishingEntryView submit(UUID id, CurrentUser actor) {
        PublishingRepository.Row row = lock(id);
        require(row, EntryStatus.IN_REVIEW, "submit");
        validate(row);
        updateOrConflict(row, EntryStatus.IN_REVIEW, null, null, actor);
        PublishingEntryView result = reload(id);
        publishEvent(PublishingEvent.SUBMITTED, row, actor, null);
        return result;
    }

    @Transactional
    public PublishingEntryView approve(UUID id, CurrentUser actor) {
        PublishingRepository.Row row = lock(id);
        require(row, EntryStatus.PUBLISHED, "approve");
        if (Objects.equals(row.authorId(), actor.id())
                && !actor.permissions().contains("publishing:approve")) {
            throw new ApiException(ErrorCode.ACCESS_DENIED,
                    "Self-approval requires publishing:approve.");
        }
        validate(row);
        publishInternal(row, actor);
        PublishingEntryView result = reload(id);
        publishEvent(PublishingEvent.APPROVED, row, actor, null);
        return result;
    }

    @Transactional
    public PublishingEntryView reject(UUID id, String reason, CurrentUser actor) {
        PublishingRepository.Row row = lock(id);
        require(row, EntryStatus.DRAFT, "reject");
        String cleanReason = trimToNull(reason);
        if (cleanReason != null && cleanReason.length() > 500) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "The rejection reason may contain at most 500 characters.");
        }
        updateOrConflict(row, EntryStatus.DRAFT, null, cleanReason, actor);
        PublishingEntryView result = reload(id);
        publishEvent(PublishingEvent.REJECTED, row, actor, cleanReason);
        return result;
    }

    @Transactional
    public PublishingEntryView publish(UUID id, CurrentUser actor) {
        PublishingRepository.Row row = lock(id);
        if (row.status() == EntryStatus.ARCHIVED) {
            throw invalid(row.status(), EntryStatus.PUBLISHED, "publish");
        }
        if (row.status() == EntryStatus.PUBLISHED
                && Objects.equals(row.data(), row.publishedData())) {
            return repository.view(row);
        }
        validate(row);
        publishInternal(row, actor);
        return reload(id);
    }

    @Transactional
    public PublishingEntryView unpublish(UUID id, CurrentUser actor) {
        PublishingRepository.Row row = lock(id);
        if (row.status() == EntryStatus.DRAFT && row.publishedData() != null) {
            return repository.view(row);
        }
        require(row, EntryStatus.DRAFT, "unpublish");
        // published_data, published_at and published_revision are intentionally retained.
        updateOrConflict(row, EntryStatus.DRAFT, null, row.reviewReason(), actor);
        PublishingEntryView result = reload(id);
        publishEvent(PublishingEvent.UNPUBLISHED, row, actor, null);
        return result;
    }

    @Transactional
    public PublishingEntryView archive(UUID id, CurrentUser actor) {
        PublishingRepository.Row row = lock(id);
        if (row.status() == EntryStatus.ARCHIVED) {
            return repository.view(row);
        }
        updateOrConflict(row, EntryStatus.ARCHIVED, null, row.reviewReason(), actor);
        PublishingEntryView result = reload(id);
        publishEvent(PublishingEvent.ARCHIVED, row, actor, null);
        return result;
    }

    @Transactional
    public PublishingEntryView schedule(UUID id, Instant scheduledAt, CurrentUser actor) {
        if (scheduledAt == null || !scheduledAt.isAfter(Instant.now())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "scheduledAt must be in the future.");
        }
        PublishingRepository.Row row = lock(id);
        boolean reschedule = row.status() == EntryStatus.SCHEDULED;
        require(row, EntryStatus.SCHEDULED, "schedule");
        validate(row);
        updateOrConflict(row, EntryStatus.SCHEDULED, scheduledAt, null, actor);
        PublishingEntryView result = reload(id);
        publishEvent(reschedule ? PublishingEvent.SCHEDULE_CHANGED
                : PublishingEvent.SCHEDULED, row, actor, null);
        return result;
    }

    @Transactional
    public PublishingEntryView cancelSchedule(UUID id, CurrentUser actor) {
        PublishingRepository.Row row = lock(id);
        require(row, EntryStatus.DRAFT, "cancel schedule");
        updateOrConflict(row, EntryStatus.DRAFT, null, row.reviewReason(), actor);
        PublishingEntryView result = reload(id);
        publishEvent(PublishingEvent.SCHEDULE_CANCELLED, row, actor, null);
        return result;
    }

    @Transactional(readOnly = true)
    public PageResponse<PublishingEntryView> reviewQueue(int page, int size) {
        return page(EntryStatus.IN_REVIEW, page, size);
    }

    @Transactional(readOnly = true)
    public PageResponse<PublishingEntryView> scheduled(int page, int size) {
        return page(EntryStatus.SCHEDULED, page, size);
    }

    @Transactional(readOnly = true)
    public List<UUID> dueEntryIds() {
        return repository.dueIds(Instant.now(), SCHEDULER_BATCH);
    }

    /**
     * Publishes one due row in its own transaction. The row lock re-checks status and
     * scheduled_at after any competing tick committed, so execution is exactly once.
     */
    @Transactional
    public boolean publishDue(UUID id) {
        PublishingRepository.Row row = lock(id);
        if (row.status() != EntryStatus.SCHEDULED || row.scheduledAt() == null
                || row.scheduledAt().isAfter(Instant.now())) {
            return false;
        }
        validate(row);
        publishInternal(row, null);
        return true;
    }

    private void publishInternal(PublishingRepository.Row row, CurrentUser actor) {
        UUID actorId = actor == null ? null : actor.id();
        int revision = repository.appendRevision(row.id(), row.schemaVersion(), row.data(),
                actorId, "Published");
        int updated = repository.updatePublished(row.id(), row.data(), Instant.now(), revision,
                actorId, row.version());
        if (updated != 1) {
            throw new ApiException(ErrorCode.CONCURRENT_MODIFICATION,
                    "The entry was modified concurrently; reload and retry.");
        }
        repository.pruneDraftRevisions(row.id(), revision - RETENTION);
        publishEvent(PublishingEvent.PUBLISHED, row, actor, null);
    }

    private void updateOrConflict(PublishingRepository.Row row, EntryStatus target,
                                  Instant scheduledAt, String reviewReason, CurrentUser actor) {
        int updated = repository.updateState(row.id(), target, scheduledAt, reviewReason,
                actor == null ? null : actor.id(), row.version());
        if (updated != 1) {
            throw new ApiException(ErrorCode.CONCURRENT_MODIFICATION,
                    "The entry was modified concurrently; reload and retry.");
        }
    }

    private void validate(PublishingRepository.Row row) {
        EntrySchemaSpec schema = schemas.requireEntrySchema(row.contentTypeId());
        FieldValueValidator.ValidationOutcome outcome = validator.validate(schema,
                row.data(), schemas.componentSchemas());
        if (outcome.mediaRefs().isEmpty()) {
            return;
        }
        List<MediaReferencePort.AssetReference> references = outcome.mediaRefs().stream()
                .map(reference -> new MediaReferencePort.AssetReference(
                        reference.assetId(), reference.fieldKey(), reference.jsonPath(),
                        reference.allowedKinds()))
                .toList();
        List<MediaReferencePort.InvalidReference> invalid =
                mediaReferences.lockAndValidate(references);
        if (!invalid.isEmpty()) {
            List<FieldError> fields = invalid.stream()
                    .map(rejected -> new FieldError(
                            rejected.reference().jsonPath() == null
                                    ? "data." + rejected.reference().fieldKey()
                                    : "data" + rejected.reference().jsonPath(),
                            rejected.errorCode(),
                            "A referenced media asset is missing or not allowed for this field."))
                    .toList();
            throw new ApiException(ErrorCode.ENTRY_VALIDATION_FAILED,
                    "Entry data is invalid.", fields);
        }
    }

    private PageResponse<PublishingEntryView> page(EntryStatus status, int page, int size) {
        Pageable pageable = Pagination.pageable(page, size, null, Map.of());
        long total = repository.count(status.name());
        List<PublishingEntryView> data = repository.page(status.name(),
                        (int) pageable.getOffset(), pageable.getPageSize())
                .stream().map(repository::view).toList();
        return PageResponse.of(data, pageable, total);
    }

    private PublishingRepository.Row lock(UUID id) {
        return repository.findForUpdate(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Entry was not found."));
    }

    private PublishingEntryView reload(UUID id) {
        return repository.findById(id)
                .map(repository::view)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Entry was not found."));
    }

    private void require(PublishingRepository.Row row, EntryStatus target, String action) {
        boolean allowed = switch (action) {
            case "submit", "approve", "reject" -> switch (action) {
                case "submit" -> row.status() == EntryStatus.DRAFT;
                case "approve", "reject" -> row.status() == EntryStatus.IN_REVIEW;
                default -> false;
            };
            case "unpublish" -> row.status() == EntryStatus.PUBLISHED;
            case "schedule" -> row.status() == EntryStatus.DRAFT
                    || row.status() == EntryStatus.IN_REVIEW
                    || row.status() == EntryStatus.SCHEDULED;
            case "cancel schedule" -> row.status() == EntryStatus.SCHEDULED;
            default -> false;
        };
        if (!allowed) {
            throw invalid(row.status(), target, action);
        }
    }

    private ApiException invalid(EntryStatus from, EntryStatus to, String action) {
        return new ApiException(ErrorCode.INVALID_STATUS_TRANSITION,
                "Cannot " + action + " an entry in status '" + from.wireValue() + "'.",
                List.of(), Map.of("from", from.wireValue(), "to", to.wireValue()));
    }

    private void publishEvent(String type, PublishingRepository.Row row, CurrentUser actor,
                              String reason) {
        EntryStatus eventStatus = switch (type) {
            case PublishingEvent.SUBMITTED -> EntryStatus.IN_REVIEW;
            case PublishingEvent.SCHEDULED, PublishingEvent.SCHEDULE_CHANGED -> EntryStatus.SCHEDULED;
            case PublishingEvent.REJECTED, PublishingEvent.SCHEDULE_CANCELLED -> EntryStatus.DRAFT;
            case PublishingEvent.UNPUBLISHED -> EntryStatus.DRAFT;
            case PublishingEvent.ARCHIVED -> EntryStatus.ARCHIVED;
            default -> EntryStatus.PUBLISHED;
        };
        events.publishEvent(new PublishingEvent(type, row.id(), row.typeUid(), row.slug(),
                row.locale(), eventStatus.wireValue(), reason,
                actor == null ? null : actor.id(), Instant.now()));
        audit.record(type, "entry", row.id(), "Entry " + type, Map.of(
                "type", row.typeUid(),
                "locale", row.locale(),
                "status", eventStatus.wireValue()));
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
