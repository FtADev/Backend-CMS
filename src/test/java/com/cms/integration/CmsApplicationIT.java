package com.cms.integration;

import com.cms.CmsApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;

class CmsApplicationIT extends AbstractIntegrationTest {

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void contextLoads() {
        assertThat(applicationContext.getBean(CmsApplication.class)).isNotNull();
    }

    @Test
    void databaseIsReachableThroughConfiguredDataSource() {
        Integer one = jdbcTemplate.queryForObject("select 1", Integer.class);
        assertThat(one).isEqualTo(1);
        assertThat(dataSource).isNotNull();
    }

    @Test
    void usesPostgresSixteen() {
        String version = jdbcTemplate.queryForObject("show server_version", String.class);
        assertThat(version).startsWith("16.");
    }
}
