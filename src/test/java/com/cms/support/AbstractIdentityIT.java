package com.cms.support;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Fixtures for the users/roles/permissions tests. Everyone shares one PostgreSQL
 * container, so every row created through the API is tracked and removed afterwards;
 * preset role grants and the seeded catalog are never mutated, except where a test
 * restores the exact previous state itself.
 */
public abstract class AbstractIdentityIT extends AbstractAuthIT {

    private final List<UUID> createdUserIds = new ArrayList<>();
    private final List<String> createdRoleCodes = new ArrayList<>();

    protected Session superAdmin() throws Exception {
        String email = uniqueEmail("super");
        trackUser(createUser(email, PASSWORD, "super-admin"));
        return login(email, PASSWORD);
    }

    protected UUID trackUser(UUID id) {
        createdUserIds.add(id);
        return id;
    }

    protected String trackRole(String code) {
        createdRoleCodes.add(code);
        return code;
    }

    protected MockHttpServletRequestBuilder authed(MockHttpServletRequestBuilder builder, Session session) {
        return authenticated(builder, session);
    }

    /** Cookie-authenticated write without a body (DELETE). */
    protected MockHttpServletRequestBuilder authedWrite(MockHttpServletRequestBuilder builder, Session session) {
        return authenticated(builder, session)
                .header(HttpHeaders.ORIGIN, ORIGIN)
                .header("X-XSRF-TOKEN", session.csrfToken());
    }

    /** Cookie-authenticated write with the CSRF header the double-submit check expects. */
    protected MockHttpServletRequestBuilder authedWrite(MockHttpServletRequestBuilder builder,
                                                         Session session,
                                                         Object body) throws Exception {
        return authenticated(builder, session)
                .header(HttpHeaders.ORIGIN, ORIGIN)
                .header("X-XSRF-TOKEN", session.csrfToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body));
    }

    protected JsonNode body(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    protected String createRole(Session admin, String name, Map<String, List<String>> permissions) throws Exception {
        return createRole(admin, name, null, permissions);
    }

    protected String createRole(Session admin, String name, String code,
                                Map<String, List<String>> permissions) throws Exception {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("name", name);
        if (code != null) {
            request.put("code", code);
        }
        request.put("permissions", permissions);
        MvcResult result = mockMvc.perform(authedWrite(post("/api/v1/admin/roles"), admin, request))
                .andExpect(status().isCreated())
                .andReturn();
        return trackRole(body(result).path("data").path("id").asText());
    }

    protected MvcResult createUserRequest(Session admin, String name, String email, String password, String roleCode)
            throws Exception {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("name", name);
        request.put("email", email);
        if (password != null) {
            request.put("password", password);
        }
        request.put("roleId", roleCode);
        return mockMvc.perform(authedWrite(post("/api/v1/admin/users"), admin, request))
                .andExpect(status().isCreated())
                .andReturn();
    }

    protected UUID createUserViaApi(Session admin, String name, String email, String password, String roleCode)
            throws Exception {
        MvcResult result = createUserRequest(admin, name, email, password, roleCode);
        return trackUser(UUID.fromString(body(result).path("data").path("id").asText()));
    }

    @AfterEach
    void removeIdentityFixtures() {
        for (UUID id : createdUserIds) {
            jdbcTemplate.update("delete from users where id = ?", id);
        }
        for (String code : createdRoleCodes) {
            jdbcTemplate.update("delete from roles where code = ? and system = false", code);
        }
        createdUserIds.clear();
        createdRoleCodes.clear();
    }
}
