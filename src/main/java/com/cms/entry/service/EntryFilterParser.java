package com.cms.entry.service;

import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.entry.dto.EntryFilterClause;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses {@code filter[fieldKey][op]=value}. The field must be declared on the content
 * type, the operator must be in the fixed set, and operands are type-checked before any
 * SQL is built. At most 10 clauses are accepted.
 */
@Component
public class EntryFilterParser {

    private static final Pattern FILTER_KEY =
            Pattern.compile("^filter\\[([A-Za-z0-9_]+)]\\[([a-z]+)]$");
    private static final int MAX_CLAUSES = 10;
    private static final int MAX_IN_VALUES = 50;

    public List<EntryFilterClause> parse(MultiValueMap<String, String> params,
                                         Set<String> allowedFields) {
        List<EntryFilterClause> filters = new ArrayList<>();
        for (var entry : params.entrySet()) {
            Matcher matcher = FILTER_KEY.matcher(entry.getKey());
            if (!matcher.matches()) {
                if (entry.getKey().startsWith("filter[")) {
                    throw invalid("Malformed filter key '" + entry.getKey()
                            + "'. Use filter[field][op].");
                }
                continue;
            }
            if (filters.size() >= MAX_CLAUSES) {
                throw invalid("At most " + MAX_CLAUSES + " filters are allowed.");
            }
            String fieldKey = matcher.group(1);
            if (!allowedFields.contains(fieldKey)) {
                throw invalid("Field '" + fieldKey + "' is not declared on this content type.");
            }
            EntryFilterClause.Operator operator;
            try {
                operator = EntryFilterClause.Operator.fromWire(matcher.group(2));
            } catch (IllegalArgumentException ex) {
                throw invalid("Unsupported filter operator '" + matcher.group(2) + "'.");
            }
            String raw = entry.getValue().stream()
                    .filter(value -> value != null && !value.isBlank())
                    .findFirst()
                    .orElseThrow(() -> invalid("Filter '" + fieldKey + "' requires a value."));
            List<String> values = operand(operator, raw, fieldKey);
            filters.add(new EntryFilterClause(fieldKey, operator, values));
        }
        return List.copyOf(filters);
    }

    private List<String> operand(EntryFilterClause.Operator operator, String raw, String fieldKey) {
        if (raw.length() > 500) {
            throw invalid("Filter value for '" + fieldKey + "' is too long.");
        }
        return switch (operator) {
            case IN -> {
                List<String> values = new ArrayList<>();
                for (String part : raw.split(",", -1)) {
                    String trimmed = part.trim();
                    if (trimmed.isEmpty()) {
                        throw invalid("Filter 'in' values for '" + fieldKey + "' cannot be empty.");
                    }
                    values.add(trimmed);
                }
                if (values.size() > MAX_IN_VALUES) {
                    throw invalid("Filter 'in' accepts at most " + MAX_IN_VALUES + " values.");
                }
                yield List.copyOf(values);
            }
            case GT, GTE, LT, LTE -> {
                try {
                    new BigDecimal(raw);
                } catch (NumberFormatException ex) {
                    throw invalid("Filter '" + fieldKey + "' requires a numeric value.");
                }
                yield List.of(raw);
            }
            case EXISTS -> {
                if (!"true".equalsIgnoreCase(raw) && !"false".equalsIgnoreCase(raw)) {
                    throw invalid("Filter 'exists' requires true or false.");
                }
                yield List.of(raw.toLowerCase());
            }
            default -> List.of(raw);
        };
    }

    private ApiException invalid(String message) {
        return new ApiException(ErrorCode.INVALID_FILTER, message);
    }
}
