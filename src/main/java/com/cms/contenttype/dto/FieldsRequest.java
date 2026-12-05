package com.cms.contenttype.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/** Full replacement/reorder of a schema's field list. */
public record FieldsRequest(@NotNull @Valid List<FieldRequest> fields) {
}
