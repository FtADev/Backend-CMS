package com.cms.permission.service;

import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.security.service.Authorities;
import com.cms.security.service.Authorities.CurrentUser;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Set;

/**
 * Prevents permission laundering (SECURITY.md §5.2): a caller may grant or assign only
 * permissions it already holds. {@code roles:manage} is the explicit escape hatch for
 * super-admins, and is itself required to grant {@code roles:manage}.
 */
@Component
public class GrantGuard {

    private static final String ROLES_MANAGE = "roles:manage";

    public void requireGrantable(CurrentUser caller, Collection<String> grantedKeys) {
        if (caller == null) {
            throw new ApiException(ErrorCode.ACCESS_DENIED, "Access is denied.");
        }
        Set<String> callerEffective = Authorities.expand(caller.permissions());
        if (callerEffective.contains(ROLES_MANAGE)) {
            return;
        }
        Set<String> requestedEffective = Authorities.expand(grantedKeys);
        if (!callerEffective.containsAll(requestedEffective)) {
            throw new ApiException(ErrorCode.ACCESS_DENIED,
                    "You cannot grant a permission you do not hold.");
        }
    }
}
