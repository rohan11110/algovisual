package com.dsaviz.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Rejects oversized bodies before they are read. Bodies must declare their length; the largest
 * legal request (50 KB of code plus 64 KB of stdin, JSON-escaped) fits well inside the cap.
 */
@Component
public class RequestSizeFilter extends OncePerRequestFilter {

    static final long MAX_BODY_BYTES = 512 * 1024;

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        long length = req.getContentLengthLong();
        // Every method can carry a body. One without a length says so in Transfer-Encoding (chunked);
        // a request with neither header has no body.
        if (length < 0 && ("POST".equals(req.getMethod()) || req.getHeader("Transfer-Encoding") != null)) {
            reject(res, 411, "length_required", "send a Content-Length header");
            return;
        }
        if (length > MAX_BODY_BYTES) {
            reject(res, 413, "body_too_large", "request body is limited to " + MAX_BODY_BYTES / 1024 + " KB");
            return;
        }
        chain.doFilter(req, res);
    }

    private static void reject(HttpServletResponse res, int status, String code, String message) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json");
        res.getWriter().write("{\"error\":\"" + code + "\",\"message\":\"" + message + "\"}");
    }
}
