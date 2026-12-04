package com.cms.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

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
                        """)
                .license(new License().name("Proprietary")));
    }
}
