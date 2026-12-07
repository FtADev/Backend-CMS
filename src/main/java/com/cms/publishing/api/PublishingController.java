package com.cms.publishing.api;

import com.cms.common.response.ApiResponse;
import com.cms.common.response.PageResponse;
import com.cms.publishing.dto.PublishingEntryView;
import com.cms.publishing.dto.RejectRequest;
import com.cms.publishing.dto.ScheduleRequest;
import com.cms.publishing.dto.SchedulerResult;
import com.cms.publishing.service.ManualScheduler;
import com.cms.publishing.service.PublishingService;
import com.cms.security.service.Authorities.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Review workflow, publication lifecycle and scheduled publication operations. */
@RestController
@RequestMapping("/api/v1/admin/publishing")
@Tag(name = "Publishing", description = "Review, publication lifecycle and scheduling")
public class PublishingController {

    private final PublishingService publishing;
    private final ManualScheduler manualScheduler;

    public PublishingController(PublishingService publishing, ManualScheduler manualScheduler) {
        this.publishing = publishing;
        this.manualScheduler = manualScheduler;
    }

    @PostMapping("/entries/{id}/submit")
    @PreAuthorize("hasAuthority('content:update')")
    @Operation(summary = "Submit a draft for review")
    public ApiResponse<PublishingEntryView> submit(@PathVariable UUID id,
                                                   @AuthenticationPrincipal CurrentUser caller) {
        return ApiResponse.of(publishing.submit(id, caller));
    }

    @PostMapping("/entries/{id}/approve")
    @PreAuthorize("hasAnyAuthority('content:approve', 'publishing:approve')")
    @Operation(summary = "Approve a review and publish the approved snapshot")
    public ApiResponse<PublishingEntryView> approve(@PathVariable UUID id,
                                                    @AuthenticationPrincipal CurrentUser caller) {
        return ApiResponse.of(publishing.approve(id, caller));
    }

    @PostMapping("/entries/{id}/reject")
    @PreAuthorize("hasAuthority('publishing:approve')")
    @Operation(summary = "Reject a review and return the entry to draft")
    public ApiResponse<PublishingEntryView> reject(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) RejectRequest request,
            @AuthenticationPrincipal CurrentUser caller) {
        return ApiResponse.of(publishing.reject(id, request == null ? null : request.reason(), caller));
    }

    @PostMapping("/entries/{id}/publish")
    @PreAuthorize("hasAnyAuthority('content:publish', 'publishing:publish')")
    @Operation(summary = "Publish the current working data immediately")
    public ApiResponse<PublishingEntryView> publish(@PathVariable UUID id,
                                                    @AuthenticationPrincipal CurrentUser caller) {
        return ApiResponse.of(publishing.publish(id, caller));
    }

    @PostMapping("/entries/{id}/unpublish")
    @PreAuthorize("hasAuthority('content:publish')")
    @Operation(summary = "Unpublish while retaining the publication snapshot")
    public ApiResponse<PublishingEntryView> unpublish(@PathVariable UUID id,
                                                      @AuthenticationPrincipal CurrentUser caller) {
        return ApiResponse.of(publishing.unpublish(id, caller));
    }

    @PostMapping("/entries/{id}/archive")
    @PreAuthorize("hasAuthority('content:update')")
    @Operation(summary = "Archive an entry and remove it from public delivery")
    public ApiResponse<PublishingEntryView> archive(@PathVariable UUID id,
                                                    @AuthenticationPrincipal CurrentUser caller) {
        return ApiResponse.of(publishing.archive(id, caller));
    }

    @PostMapping("/entries/{id}/schedule")
    @PreAuthorize("hasAuthority('content:publish')")
    @Operation(summary = "Schedule publication at a future instant")
    public ApiResponse<PublishingEntryView> schedule(
            @PathVariable UUID id,
            @Valid @RequestBody ScheduleRequest request,
            @AuthenticationPrincipal CurrentUser caller) {
        return ApiResponse.of(publishing.schedule(id, request.scheduledAt(), caller));
    }

    @DeleteMapping("/entries/{id}/schedule")
    @PreAuthorize("hasAuthority('content:publish')")
    @Operation(summary = "Cancel a scheduled publication")
    public ApiResponse<PublishingEntryView> cancelSchedule(
            @PathVariable UUID id,
            @AuthenticationPrincipal CurrentUser caller) {
        return ApiResponse.of(publishing.cancelSchedule(id, caller));
    }

    @GetMapping("/review-queue")
    @PreAuthorize("hasAuthority('publishing:read')")
    @Operation(summary = "List entries awaiting review")
    public PageResponse<PublishingEntryView> reviewQueue(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "25") int size) {
        return publishing.reviewQueue(page, size);
    }

    @GetMapping("/scheduled")
    @PreAuthorize("hasAuthority('publishing:read')")
    @Operation(summary = "List scheduled entries in due order")
    public PageResponse<PublishingEntryView> scheduled(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "25") int size) {
        return publishing.scheduled(page, size);
    }

    @PostMapping("/run-scheduler")
    @PreAuthorize("hasAuthority('publishing:manage')")
    @Operation(summary = "Run one scheduler tick manually")
    public ApiResponse<SchedulerResult> runScheduler() {
        return ApiResponse.of(manualScheduler.run());
    }
}
