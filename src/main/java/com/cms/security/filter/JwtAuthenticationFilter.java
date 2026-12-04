package com.cms.security.filter;

import com.cms.common.exception.ErrorCode;
import com.cms.security.cookie.CookieFactory;
import com.cms.security.jwt.JwtClaims;
import com.cms.security.jwt.JwtService;
import com.cms.security.jwt.JwtValidationException;
import com.cms.security.service.Authorities.CurrentUser;
import com.cms.security.service.CmsUserDetailsService;
import com.cms.security.service.SecurityLogger;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Reads the access cookie, validates it, reloads the user and its grants, and populates
 * the security context. A rejected token never authenticates; the entry point produces
 * 401 for protected routes.
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final CmsUserDetailsService userDetails;
    private final SecurityLogger securityLogger;

    public JwtAuthenticationFilter(JwtService jwtService,
                                   CmsUserDetailsService userDetails,
                                   SecurityLogger securityLogger) {
        this.jwtService = jwtService;
        this.userDetails = userDetails;
        this.securityLogger = securityLogger;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (SecurityContextHolder.getContext().getAuthentication() == null) {
            String token = CookieFactory.read(request, CookieFactory.ACCESS_COOKIE);
            if (token != null) {
                authenticate(request, token);
            }
        }
        chain.doFilter(request, response);
    }

    private void authenticate(HttpServletRequest request, String token) {
        try {
            JwtClaims claims = jwtService.parse(token);
            userDetails.loadById(claims.userId())
                    .filter(CurrentUser::active)
                    .ifPresent(user -> {
                        if (user.tokenVersion() != claims.tokenVersion()) {
                            request.setAttribute(AuthFailure.ATTRIBUTE, ErrorCode.TOKEN_STALE);
                            securityLogger.tokenStale(user.id());
                            return;
                        }
                        UsernamePasswordAuthenticationToken authentication =
                                new UsernamePasswordAuthenticationToken(user, null, user.authorities());
                        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                        SecurityContextHolder.getContext().setAuthentication(authentication);
                    });
        } catch (JwtValidationException ex) {
            securityLogger.tokenRejected(ex.getReason().name());
        }
    }
}
