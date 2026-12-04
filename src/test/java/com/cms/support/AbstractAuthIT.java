package com.cms.support;

import com.cms.common.util.Hashing;
import com.cms.integration.AbstractIntegrationTest;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Shared fixtures and session helpers for authentication integration tests. */
public abstract class AbstractAuthIT extends AbstractIntegrationTest {

    protected static final String ORIGIN = "http://localhost:3000";
    protected static final String PASSWORD = "CorrectHorseBattery1";
    protected static final String NEW_PASSWORD = "CorrectHorseBattery2";

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    @Autowired
    protected PasswordEncoder passwordEncoder;

    @Autowired
    protected ObjectMapper objectMapper;

    protected UUID createUser(String email, String rawPassword, String roleCode) {
        return createUser(email, rawPassword, roleCode, true);
    }

    protected UUID createUser(String email, String rawPassword, String roleCode, boolean active) {
        UUID roleId = jdbcTemplate.queryForObject(
                "select id from roles where code = ?", UUID.class, roleCode);
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                        insert into users (id, email, password_hash, name, role_id, active)
                        values (?, ?, ?, ?, ?, ?)
                        """,
                id, email.toLowerCase(), passwordEncoder.encode(rawPassword), "Test User", roleId, active);
        return id;
    }

    /** Creates a user whose email is unique to the caller, avoiding lockout state sharing. */
    protected String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test";
    }

    protected MvcResult loginRequest(String email, String password) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andReturn();
    }

    protected Session login(String email, String password) throws Exception {
        MvcResult result = loginRequest(email, password);
        if (result.getResponse().getStatus() != 200) {
            throw new IllegalStateException("Login failed with status " + result.getResponse().getStatus()
                    + ": " + result.getResponse().getContentAsString());
        }
        Session session = sessionFrom(result);
        return new Session(session.accessToken(), session.refreshToken(), csrfToken());
    }

    protected Session sessionFrom(MvcResult result) {
        MockHttpServletResponse response = result.getResponse();
        return new Session(
                cookieValue(response, "forma_at"),
                cookieValue(response, "forma_rt"),
                cookieValue(response, "XSRF-TOKEN"));
    }

    protected String csrfToken() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/auth/csrf").header(HttpHeaders.ORIGIN, ORIGIN))
                .andExpect(status().isOk())
                .andReturn();
        return cookieValue(result.getResponse(), "XSRF-TOKEN");
    }

    /** Adds every cookie of the session to the request. */
    protected MockHttpServletRequestBuilder authenticated(MockHttpServletRequestBuilder builder, Session session) {
        List<Cookie> cookies = new ArrayList<>();
        if (session.accessToken() != null) {
            cookies.add(new Cookie("forma_at", session.accessToken()));
        }
        if (session.refreshToken() != null) {
            cookies.add(new Cookie("forma_rt", session.refreshToken()));
        }
        if (session.csrfToken() != null) {
            cookies.add(new Cookie("XSRF-TOKEN", session.csrfToken()));
        }
        return builder.cookie(cookies.toArray(Cookie[]::new));
    }

    protected org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder refresh(Session session) {
        return authenticated(post("/api/v1/auth/refresh"), session).header(HttpHeaders.ORIGIN, ORIGIN);
    }

    protected static String hash(String raw) {
        return Hashing.sha256Hex(raw);
    }

    private static String cookieValue(MockHttpServletResponse response, String name) {
        Cookie cookie = response.getCookie(name);
        return cookie == null ? null : cookie.getValue();
    }

    public record Session(String accessToken, String refreshToken, String csrfToken) {
    }
}
