package com.cms.publishing.dto;

import jakarta.validation.constraints.Size;

/** Rejection body; the reason is optional but is persisted and included in the event. */
public record RejectRequest(@Size(max = 500) String reason) {
}
