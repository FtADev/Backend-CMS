package com.cms.locale.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Read-only reference count used by locale deletion; never mutates entry data. */
@Component
public class LocaleReferenceCounter {

    private final JdbcTemplate jdbc;

    public LocaleReferenceCounter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long count(String code) {
        Long value = jdbc.queryForObject("select count(*) from entries where locale = ?", Long.class, code);
        return value == null ? 0 : value;
    }
}
