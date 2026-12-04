package com.cms.auth.service;

import com.cms.user.service.UserAccountService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Creates the first super-admin only when the users table is empty. Credentials come
 * from the environment, are never logged, and must satisfy the password policy.
 */
@Component
public class BootstrapAdminInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BootstrapAdminInitializer.class);

    private final UserAccountService userAccounts;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;
    private final String email;
    private final String password;

    public BootstrapAdminInitializer(UserAccountService userAccounts,
                                     PasswordEncoder passwordEncoder,
                                     PasswordPolicy passwordPolicy,
                                     @Value("${CMS_BOOTSTRAP_ADMIN_EMAIL:}") String email,
                                     @Value("${CMS_BOOTSTRAP_ADMIN_PASSWORD:}") String password) {
        this.userAccounts = userAccounts;
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicy = passwordPolicy;
        this.email = email;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (userAccounts.count() > 0) {
            return;
        }
        if (email.isBlank() || password.isBlank()) {
            log.info("Bootstrap super-admin skipped: CMS_BOOTSTRAP_ADMIN_EMAIL / CMS_BOOTSTRAP_ADMIN_PASSWORD not set");
            return;
        }
        passwordPolicy.validate(password, email, "CMS_BOOTSTRAP_ADMIN_PASSWORD");
        String hash = passwordEncoder.encode(password);
        userAccounts.createBootstrapAdmin(email, "Administrator", hash);
        log.info("Bootstrap super-admin created for {}", email.trim().toLowerCase());
    }
}
