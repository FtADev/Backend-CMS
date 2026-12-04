package com.cms.auth.service;

import com.cms.security.SecurityProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Development-only visibility for reset tokens (there is no SMTP in v1). Disabled unless
 * {@code cms.security.reset.log-tokens=true}; never enabled in prod.
 */
@Component
public class PasswordResetTokenLogger {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetTokenLogger.class);

    private final SecurityProperties properties;

    public PasswordResetTokenLogger(SecurityProperties properties) {
        this.properties = properties;
    }

    @EventListener
    public void onResetRequested(PasswordResetRequestedEvent event) {
        if (!properties.reset().logTokens()) {
            return;
        }
        log.warn("event=auth.password.reset_token_issued email={} expiresAt={} token={}",
                event.email(), event.expiresAt(), event.rawToken());
    }
}
