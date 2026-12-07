package com.cms.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.access.prepost.PreAuthorize;

import java.util.List;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI cmsOpenApi(@Value("${cms.api-version:v1}") String apiVersion) {
        return new OpenAPI().info(new Info()
                .title("Forma CMS API")
                .version(apiVersion)
                .description("""
                        Schema-driven CMS backend.

                        Two surfaces share one application:
                        * `/api/v1/admin/**` — authenticated administration, permission-gated per module.
                        * `/api/v1/public/**` — anonymous read-only delivery of published snapshots.

                        Admin operations use the `forma_at` access cookie (plus `XSRF-TOKEN` for writes).
                        Public reads are anonymous; an optional `Authorization: Bearer fca_…` API client
                        raises the rate limit and must carry the route scope (menus:read, settings:read,
                        otherwise content:read). API-client tokens never authenticate admin routes.
                        """)
                .license(new License().name("Proprietary")))
                .components(new Components()
                        .addSecuritySchemes("cookieAuth", new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.COOKIE)
                                .name("forma_at")
                                .description("Admin session access cookie issued by /api/v1/auth/login."))
                        .addSecuritySchemes("apiClientBearer", new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("fca_<publicId>_<secret>")
                                .description("Optional scoped API client for /api/v1/public/** only.")));
    }

    /**
     * Publishes the actual authorization rule next to each operation: the {@code @PreAuthorize}
     * expression for admin handlers, and an explicit anonymous marker for public/auth routes.
     * This keeps the exported document generated from the code rather than hand-maintained.
     */
    @Bean
    public OperationCustomizer permissionDescriptions() {
        return (operation, handlerMethod) -> {
            PreAuthorize preAuthorize = AnnotatedElementUtils.findMergedAnnotation(
                    handlerMethod.getMethod(), PreAuthorize.class);
            if (preAuthorize != null) {
                operation.setDescription(append(operation.getDescription(),
                        "**Required permission:** `" + preAuthorize.value() + "`"));
                operation.setSecurity(List.of(
                        new SecurityRequirement().addList("cookieAuth")));
            } else {
                operation.setDescription(append(operation.getDescription(),
                        "Anonymous endpoint; `/api/v1/public/**` also accepts an optional "
                                + "`apiClientBearer` credential."));
                operation.setSecurity(List.of());
            }
            return operation;
        };
    }

    private static String append(String description, String note) {
        return description == null || description.isBlank() ? note : description + "\n\n" + note;
    }
}
