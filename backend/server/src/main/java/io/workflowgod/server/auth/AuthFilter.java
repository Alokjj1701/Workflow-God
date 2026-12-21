package io.workflowgod.server.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.workflowgod.core.engine.User;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Every call under /api needs a signed-in person, except signing in itself. The session comes
 * from the {@code wg_session} cookie (browsers) or an {@code Authorization: Bearer wgs_...}
 * header (scripts). The person must still be active.
 *
 * <p>Browsers also send a fixed {@code X-WG-Request} header on every change: a page on another
 * site can make the browser send the cookie, but it can't add that header, so it can't act for
 * the person (cross-site request forgery).
 *
 * <p>Someone who must change their password can only do that, see who they are, or sign out.
 */
@Component
@Order(1)
public class AuthFilter extends OncePerRequestFilter {

    public static final String ATTRIBUTE = "wg.person";
    public static final String TOKEN_ATTRIBUTE = "wg.token";
    public static final String CSRF_HEADER = "X-WG-Request";
    private static final Set<String> PUBLIC = Set.of("/api/auth/login", "/api/auth/options", "/api/auth/sso", "/api/health");
    private static final Set<String> WHILE_CHANGING_PASSWORD = Set.of("/api/auth/password", "/api/auth/logout", "/api/me", "/api/auth/me");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final Sessions sessions;
    private final Directory directory;

    public AuthFilter(Sessions sessions, Directory directory) {
        this.sessions = sessions;
        this.directory = directory;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !path.startsWith("/api/") || PUBLIC.contains(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        String path = req.getRequestURI().substring(req.getContextPath().length());
        String bearer = bearer(req);
        String token = bearer != null ? bearer : cookie(req);
        Optional<Directory.Person> person = sessions.userFor(token).flatMap(directory::find).filter(Directory.Person::active);
        if (person.isEmpty()) {
            deny(res, 401, "Please sign in", "SIGN_IN");
            return;
        }
        boolean changes = !Set.of("GET", "HEAD", "OPTIONS").contains(req.getMethod());
        if (bearer == null && changes && req.getHeader(CSRF_HEADER) == null) {
            deny(res, 403, "This request didn't come from the Workflow God screens", "CSRF");
            return;
        }
        if (person.get().mustChangePassword() && !WHILE_CHANGING_PASSWORD.contains(path)) {
            deny(res, 403, "Please choose a new password first", "PASSWORD_CHANGE_REQUIRED");
            return;
        }
        req.setAttribute(ATTRIBUTE, person.get());
        req.setAttribute(TOKEN_ATTRIBUTE, token);
        chain.doFilter(req, res);
    }

    static String bearer(HttpServletRequest req) {
        String h = req.getHeader("Authorization");
        if (h != null && h.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String t = h.substring(7).strip();
            return t.startsWith("wgs_") ? t : null;
        }
        return null;
    }

    static String cookie(HttpServletRequest req) {
        if (req.getCookies() == null) {
            return null;
        }
        for (Cookie c : req.getCookies()) {
            if (Sessions.COOKIE.equals(c.getName())) {
                return c.getValue();
            }
        }
        return null;
    }

    private static void deny(HttpServletResponse res, int status, String message, String code) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("message", message);
        body.put("code", code);
        body.put("fieldErrors", Map.of());
        JSON.writeValue(res.getOutputStream(), body);
    }

    /** The engine's view of the signed-in person. */
    public static User user(HttpServletRequest req) {
        Directory.Person p = (Directory.Person) req.getAttribute(ATTRIBUTE);
        return p == null ? null : p.asUser();
    }
}
