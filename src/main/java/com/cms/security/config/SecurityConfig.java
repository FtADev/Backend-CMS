package com.cms.security.config;

import com.cms.config.properties.CorsProperties;
import com.cms.config.properties.RateLimitProperties;
import com.cms.security.SecurityProperties;
import com.cms.security.apiclient.ApiClientAuthenticator;
import com.cms.security.filter.AuthRateLimitFilter;
import com.cms.security.filter.PublicApiFilter;
import com.cms.security.filter.CsrfOriginFilter;
import com.cms.security.filter.JwtAuthenticationFilter;
import com.cms.security.handler.RestAccessDeniedHandler;
import com.cms.security.handler.RestAuthenticationEntryPoint;
import com.cms.security.jwt.JwtService;
import com.cms.security.ratelimit.RateLimiter;
import com.cms.security.service.CmsUserDetailsService;
import com.cms.security.service.SecurityLogger;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.web.filter.CorsFilter;

/**
 * Stateless cookie-JWT security: deny by default, double-submit CSRF with an independent
 * Origin check, JSON 401/403 envelopes, and method-level permission checks.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   RestAuthenticationEntryPoint authenticationEntryPoint,
                                                   RestAccessDeniedHandler accessDeniedHandler,
                                                   JwtService jwtService,
                                                   CmsUserDetailsService userDetails,
                                                   RateLimiter rateLimiter,
                                                   SecurityProperties securityProperties,
                                                   RateLimitProperties rateLimitProperties,
                                                   ApiClientAuthenticator apiClientAuthenticator,
                                                   CorsProperties corsProperties,
                                                   SecurityLogger securityLogger,
                                                   ObjectMapper objectMapper) throws Exception {

        JwtAuthenticationFilter jwtFilter = new JwtAuthenticationFilter(jwtService, userDetails, securityLogger);
        AuthRateLimitFilter rateLimitFilter = new AuthRateLimitFilter(rateLimiter, securityProperties, objectMapper);
        CsrfOriginFilter csrfOriginFilter = new CsrfOriginFilter(corsProperties, objectMapper, securityLogger);
        PublicApiFilter publicApiFilter = new PublicApiFilter(apiClientAuthenticator, rateLimiter,
                rateLimitProperties, objectMapper);

        http
                .csrf(csrf -> csrf
                        .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
                        .ignoringRequestMatchers(
                                "/api/v1/auth/login",
                                "/api/v1/auth/refresh",
                                "/api/v1/auth/forgot-password",
                                "/api/v1/auth/reset-password"))
                .cors(Customizer.withDefaults())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST,
                                "/api/v1/auth/login",
                                "/api/v1/auth/refresh",
                                "/api/v1/auth/logout",
                                "/api/v1/auth/forgot-password",
                                "/api/v1/auth/reset-password").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/csrf").permitAll()
                        // Public media is served from the public subtree only; private files
                        // have no static mapping and remain behind media:read.
                        .requestMatchers(HttpMethod.GET, "/media/**").permitAll()
                        // Public delivery is anonymous and read-only. Every query in the
                        // delivery module is restricted to published snapshots.
                        .requestMatchers(HttpMethod.GET, "/api/v1/public/**").permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .anyRequest().authenticated())
                .addFilterBefore(rateLimitFilter, CsrfFilter.class)
                // Optional API-client bearer auth and the public rate-limit buckets. It only
                // acts on /api/v1/public/**, so it can never authenticate an admin route and
                // never touches cookie CSRF handling.
                .addFilterBefore(publicApiFilter, CsrfFilter.class)
                // Before the CORS filter, so a foreign Origin gets the documented CSRF
                // envelope instead of CORS's empty 403 response.
                .addFilterBefore(csrfOriginFilter, CorsFilter.class)
                .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class)
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler));
        return http.build();
    }
}
