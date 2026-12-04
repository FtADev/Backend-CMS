package com.cms.integration;

import com.cms.auth.service.BootstrapAdminInitializer;
import com.cms.auth.service.PasswordPolicy;
import com.cms.support.AbstractAuthIT;
import com.cms.user.service.UserAccountService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class BootstrapAdminIT extends AbstractAuthIT {

    @Autowired
    private UserAccountService userAccounts;

    @Autowired
    private PasswordPolicy passwordPolicy;

    @Test
    void createsASuperAdminOnlyWhenTheUserTableIsEmpty() throws Exception {
        jdbcTemplate.update("delete from users");

        String email = "root-" + java.util.UUID.randomUUID() + "@example.test";
        BootstrapAdminInitializer initializer = new BootstrapAdminInitializer(
                userAccounts, passwordEncoder, passwordPolicy, email, "BootstrapPassword1");

        initializer.run(null);

        Map<String, Object> row = jdbcTemplate.queryForMap("""
                select u.email, u.password_hash, r.code
                  from users u join roles r on r.id = u.role_id
                 where u.email = ?
                """, email);

        assertThat(row.get("code")).isEqualTo("super-admin");
        String hash = (String) row.get("password_hash");
        assertThat(hash).isNotEqualTo("BootstrapPassword1").startsWith("$2").contains("$12$");

        // A second run must not create anything.
        new BootstrapAdminInitializer(userAccounts, passwordEncoder, passwordPolicy,
                "second-" + email, "BootstrapPassword1").run(null);
        assertThat(jdbcTemplate.queryForObject("select count(*) from users", Integer.class)).isEqualTo(1);

        assertThat(loginRequest(email, "BootstrapPassword1").getResponse().getStatus()).isEqualTo(200);
    }
}
