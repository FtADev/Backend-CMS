package com.cms.entry.dto;

import java.util.List;
import java.util.UUID;

public record EntryListQuery(
        String type,
        String locale,
        String status,
        UUID authorId,
        String slug,
        String search,
        int page,
        int size,
        String sort,
        List<EntryFilterClause> filters) {

    public EntryListQuery {
        filters = filters == null ? List.of() : List.copyOf(filters);
    }
}
