package com.cms.common.web;

import com.cms.common.util.Hashing;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Assigns every request a correlation id (reusing an inbound {@code X-Request-ID} when it
 * is well-formed), exposes it to logs and the error envelope, and echoes it back.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    private static final Pattern SAFE_REQUEST_ID = Pattern.compile("[A-Za-z0-9._:-]{8,64}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String incoming = request.getHeader(RequestContext.REQUEST_ID_HEADER);
        String requestId = incoming != null && SAFE_REQUEST_ID.matcher(incoming).matches()
                ? incoming
                : UUID.randomUUID().toString();

        String ipHash = Hashing.sha256Hex("cms-ip:" + request.getRemoteAddr());

        request.setAttribute(RequestContext.REQUEST_ID_ATTRIBUTE, requestId);
        request.setAttribute(RequestContext.IP_HASH_ATTRIBUTE, ipHash);
        response.setHeader(RequestContext.REQUEST_ID_HEADER, requestId);
        RequestContext.setRequestId(requestId);
        RequestContext.setIpHash(ipHash);
        try {
            chain.doFilter(request, response);
        } finally {
            RequestContext.clear();
        }
    }
}
