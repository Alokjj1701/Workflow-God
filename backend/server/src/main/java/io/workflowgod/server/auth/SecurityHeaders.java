package io.workflowgod.server.auth;

import io.workflowgod.server.WgProperties;
import io.workflowgod.server.web.Screens;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Headers that tell browsers to be strict with everything the server sends: no framing (stops
 * click-jacking), no guessing file types, no referrer leaks, no camera or microphone, and HTTPS only
 * when the server runs behind HTTPS. API answers and uploaded files may not run scripts at all, so a
 * file someone uploads can't act as a page on this site. API answers are never cached.
 *
 * <p>There are no CORS headers on purpose: only pages from the server's own address can call the API.
 */
@Component
@Order(0)
public class SecurityHeaders extends OncePerRequestFilter {

    private final boolean https;
    private final Screens screens;

    public SecurityHeaders(WgProperties props, Screens screens) {
        this.https = props.secure();
        this.screens = screens;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        res.setHeader("X-Content-Type-Options", "nosniff");
        res.setHeader("X-Frame-Options", "DENY");
        res.setHeader("Referrer-Policy", "same-origin");
        res.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=(), payment=()");
        res.setHeader("Cross-Origin-Opener-Policy", "same-origin");
        if (https) {
            res.setHeader("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
        }
        String path = req.getRequestURI().substring(req.getContextPath().length());
        if (path.startsWith("/api/") || path.equals("/mcp")) {
            res.setHeader("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'; sandbox");
            res.setHeader("Cache-Control", "no-store");
        } else if (screens.pagePolicy() != null) {
            res.setHeader("Content-Security-Policy", screens.pagePolicy());
        }
        chain.doFilter(req, res);
    }
}
