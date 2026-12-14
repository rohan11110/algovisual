package com.dsaviz.api.account;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Cross-site request forgery guard for the cookie-authenticated endpoints: requests that change
 * something must carry an X-AlgoTrack header. Another site's page cannot add a custom header
 * without a CORS preflight, which this server does not grant, so only our own page can.
 */
@Component
public class CsrfHeaderFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-AlgoTrack";
    private static final Set<String> SAFE = Set.of("GET", "HEAD", "OPTIONS");

    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) {
        String path = req.getRequestURI();
        return SAFE.contains(req.getMethod()) || !(path.startsWith("/api/v1/auth/") || path.startsWith("/api/v1/me"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        if (req.getHeader(HEADER) == null) {
            res.setStatus(403);
            res.setContentType("application/json");
            res.getWriter().write("{\"error\":\"forbidden\",\"message\":\"missing " + HEADER + " header\"}");
            return;
        }
        chain.doFilter(req, res);
    }
}
