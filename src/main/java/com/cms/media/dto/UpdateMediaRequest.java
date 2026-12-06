package com.cms.media.dto;

import jakarta.validation.constraints.Size;

/** Only descriptive metadata and visibility are mutable; bytes use /replace. */
public record UpdateMediaRequest(
        @Size(max = 500) String alt,
        @Size(max = 2000) String caption,
        @Size(max = 4000) String description,
        String visibility) {
}
