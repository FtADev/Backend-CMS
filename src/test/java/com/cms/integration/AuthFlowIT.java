package com.cms.integration;

import com.cms.support.AbstractAuthIT;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuthFlowIT extends AbstractAuthIT {

    @Test
    void loginSetsHttpOnlyCookiesAndReturnsTheUser() throws Exception {
        String email = uniqueEmail("login");
        createUser(email, PASSWORD, "editor");

        MvcResult result = loginRequest(email, PASSWORD);

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        List<String> setCookies = result.getResponse().getHeaders(HttpHeaders.SET_COOKIE);
        assertThat(setCookies).anyMatch(cookie -> cookie.startsWith("forma_at=")
                && cookie.contains("HttpOnly")
                && cookie.contains("Path=/")
                && cookie.contains("SameSite=Lax")
                && cookie.contains("Max-Age=600"));
        assertThat(setCookies).anyMatch(cookie -> cookie.startsWith("forma_rt=")
                && cookie.contains("HttpOnly")
                && cookie.contains("Path=/api/v1/auth")
                && cookie.contains("Max-Age=1209600"));

        String body = result.getResponse().getContentAsString();
        assertThat(body).contains(email)
                .contains("\"roleId\":\"editor\"")
                .doesNotContain("passwordHash")
                .doesNotContain(sessionFrom(result).refreshToken())
                .doesNotContain("forma_at");
    }

    @Test
    void unknownEmailAndWrongPasswordProduceIdenticalFailures() throws Exception {
        String email = uniqueEmail("identical");
        createUser(email, PASSWORD, "author");

        MvcResult unknown = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", uniqueEmail("missing"), "password", PASSWORD))))
                .andExpect(status().isUnauthorized())
                .andReturn();

        MvcResult wrongPassword = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email, "password", "WrongPassword123"))))
                .andExpect(status().isUnauthorized())
                .andReturn();

        // The trace id legitimately differs per request; everything else must be identical.
        String unknownBody = unknown.getResponse().getContentAsString()
                .replaceAll("\"traceId\":\"[^\"]+\"", "\"traceId\":\"X\"");
        String wrongPasswordBody = wrongPassword.getResponse().getContentAsString()
                .replaceAll("\"traceId\":\"[^\"]+\"", "\"traceId\":\"X\"");

        assertThat(unknownBody)
                .isEqualTo(wrongPasswordBody)
                .contains("INVALID_CREDENTIALS")
                .contains("Invalid email or password.");
    }

    @Test
    void inactiveUserIsRejectedWithTheGenericFailure() throws Exception {
        String email = uniqueEmail("inactive");
        createUser(email, PASSWORD, "editor", false);

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void meReturnsRoleAndEffectivePermissions() throws Exception {
        String email = uniqueEmail("me");
        createUser(email, PASSWORD, "editor");
        Session session = login(email, PASSWORD);

        mockMvc.perform(authenticated(get("/api/v1/auth/me"), session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value(email))
                .andExpect(jsonPath("$.data.role.id").value("editor"))
                .andExpect(jsonPath("$.data.permissions['content']").isArray())
                .andExpect(jsonPath("$.data.permissions['content']").value(
                        org.hamcrest.Matchers.hasItems("read", "create", "update", "delete", "publish", "approve")))
                .andExpect(jsonPath("$.data.permissions['settings']").value(
                        org.hamcrest.Matchers.hasItem("read")));
    }

    @Test
    void refreshRotatesBothTokensAndTheNewAccessTokenWorks() throws Exception {
        String email = uniqueEmail("refresh");
        createUser(email, PASSWORD, "author");
        Session session = login(email, PASSWORD);

        MvcResult refreshed = mockMvc.perform(refresh(session))
                .andExpect(status().isNoContent())
                .andReturn();

        Session rotated = sessionFrom(refreshed);
        assertThat(rotated.refreshToken()).isNotEqualTo(session.refreshToken());
        assertThat(rotated.accessToken()).isNotEqualTo(session.accessToken());

        mockMvc.perform(authenticated(get("/api/v1/auth/me"), rotated))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value(email));
    }

    @Test
    void refreshWithoutTokenIsUnauthorized() throws Exception {
        mockMvc.perform(post("/api/v1/auth/refresh").header(HttpHeaders.ORIGIN, ORIGIN))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_REFRESH_TOKEN"));
    }

    @Test
    void logoutClearsCookiesAndRevokesTheFamily() throws Exception {
        String email = uniqueEmail("logout");
        createUser(email, PASSWORD, "author");
        Session session = login(email, PASSWORD);

        mockMvc.perform(authenticated(post("/api/v1/auth/logout"), session)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .header("X-XSRF-TOKEN", session.csrfToken()))
                .andExpect(status().isNoContent())
                .andExpect(header().string(HttpHeaders.SET_COOKIE,
                        org.hamcrest.Matchers.containsString("Max-Age=0")));

        mockMvc.perform(refresh(session))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void csrfEndpointIssuesAReadableCookie() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andExpect(jsonPath("$.data.headerName").value("X-XSRF-TOKEN"))
                .andReturn();

        assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
                .anyMatch(cookie -> cookie.startsWith("XSRF-TOKEN=") && cookie.contains("Path=/"));
        assertThat(result.getResponse().getCookie("XSRF-TOKEN")).isNotNull();
    }
}
