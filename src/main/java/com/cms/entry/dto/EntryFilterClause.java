package com.cms.entry.dto;

import java.util.List;

/** One validated JSONB filter clause. Identifiers were checked against the type schema. */
public record EntryFilterClause(String fieldKey, Operator operator, List<String> values) {

    public enum Operator {
        EQ, NE, IN, GT, GTE, LT, LTE, CONTAINS, EXISTS;

        public static Operator fromWire(String value) {
            return switch (value) {
                case "eq" -> EQ;
                case "ne" -> NE;
                case "in" -> IN;
                case "gt" -> GT;
                case "gte" -> GTE;
                case "lt" -> LT;
                case "lte" -> LTE;
                case "contains" -> CONTAINS;
                case "exists" -> EXISTS;
                default -> throw new IllegalArgumentException("Unsupported filter operator: " + value);
            };
        }
    }
}
