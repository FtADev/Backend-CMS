package com.cms.support;

import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Session helpers for the Phase 8 suites. */
public abstract class AbstractPhase8IT extends AbstractAuthIT {

    protected org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder as(
            MockHttpServletRequestBuilder builder, Session session) {
        return authenticated(builder, session)
                .header(HttpHeaders.ORIGIN, ORIGIN)
                .header("X-XSRF-TOKEN", session.csrfToken());
    }

    protected Session superAdmin() throws Exception {
        return sessionFor("super-admin");
    }

    protected Session sessionFor(String roleCode) throws Exception {
        String email = uniqueEmail("phase8-" + roleCode);
        createUser(email, PASSWORD, roleCode);
        return login(email, PASSWORD);
    }
}
