package com.cms.security.apiclient;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Security-owned contract for API-client bearer tokens. The {@code apiclient} module
 * implements it; the security filter depends only on this interface, so neither module
 * imports the other's services.
 */
public interface ApiClientAuthenticator {

    /**
     * @param rawToken the complete {@code fca_…} token from the Authorization header
     * @return the authenticated client, or empty for any invalid/expired/inactive/revoked
     *         credential (never throws for a bad token)
     */
    Optional<AuthenticatedClient> authenticate(String rawToken);

    /** Longest token accepted; anything longer is rejected before hashing. */
    int maxTokenLength();

    record AuthenticatedClient(UUID id, String publicId, String name, Set<String> scopes) {
    }
}
