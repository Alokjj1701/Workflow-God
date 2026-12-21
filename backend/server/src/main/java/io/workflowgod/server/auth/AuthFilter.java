package io.workflowgod.server.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.workflowgod.core.engine.User;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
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
 *
 * <p>Other systems send {@code Authorization: Bearer wgt_...}, an access token an admin made. It acts
 * as one person and only for the calls its scopes allow ({@link ApiTokens#allows}).
 */
@Component
@Order(1)
public class AuthFilter extends OncePerRequestFilter {

    public static final String ATTRIBUTE = "wg.person";
    public static final String TOKEN_ATTRIBUTE = "wg.token";
    public static final String CSRF_HEADER = "X-WG-Request";
    private static final Set<String> PUBLIC = Set.of("/api/auth/login", "/api/auth/options", "/api/auth/sso", "/api/auth/oidc/start",
            "/api/auth/oidc/callback", "/api/health");
    private static final Set<String> WHILE_CHANGING_PASSWORD = Set.of("/api/auth/password", "/api/auth/logout", "/api/me", "/api/auth/me");
    private static final ObjectMapper JSON = new ObjectMapper();
    /** Addresses only admins may use. Each handler checks too; this is a second lock on the same door. */
    static final List<String> ADMIN_ONLY = List.of("/api/admin/", "/api/design", "/api/connect/", "/api/assistant/");

    public static final String API_TOKEN_ATTRIBUTE = "wg.apiToken";

    private final Sessions sessions;
    private final Directory directory;
    private final ApiTokens apiTokens;

    private final String clientUrl;

    public AuthFilter(Sessions sessions, Directory directory, ApiTokens apiTokens,
                      @Value("${workflow-god.client-url:}") String clientUrl) {
        this.sessions = sessions;
        this.directory = directory;
        this.apiTokens = apiTokens;
        this.clientUrl = clientUrl;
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
        if (bearer != null && bearer.startsWith(ApiTokens.PREFIX)) {
            viaApiToken(bearer, path, req, res, chain);
            return;
        }
        String token = bearer != null ? bearer : cookie(req);
        Optional<Directory.Person> person = sessions.userFor(token).flatMap(directory::find).filter(Directory.Person::active);
        if (person.isEmpty()) {
            deny(res, 401, "Please sign in", "SIGN_IN");
            return;
        }
        boolean changes = !Set.of("GET", "HEAD", "OPTIONS").contains(req.getMethod());
        if (bearer == null && changes && (req.getHeader(CSRF_HEADER) == null || !sameSite(req))) {
            deny(res, 403, "This request didn't come from the Workflow God screens", "CSRF");
            return;
        }
        if (adminOnly(path) && person.get().role() != Directory.Role.admin) {
            deny(res, 403, "Only admins can do that", "NOT_ALLOWED");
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

    private void viaApiToken(String token, String path, HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws IOException, ServletException {
        Optional<ApiTokens.Grant> grant = apiTokens.grantFor(token);
        Optional<Directory.Person> person = grant.flatMap(g -> directory.find(g.userId())).filter(Directory.Person::active);
        if (person.isEmpty()) {
            deny(res, 401, "This access token isn't valid: it may have ended or been revoked", "SIGN_IN");
            return;
        }
        if (!ApiTokens.allows(grant.get().scopes(), req.getMethod(), path, person.get().role() == Directory.Role.admin)
                || adminOnly(path) && person.get().role() != Directory.Role.admin) {
            deny(res, 403, "This access token isn't allowed to do that", "SCOPE");
            return;
        }
        req.setAttribute(ATTRIBUTE, person.get());
        req.setAttribute(API_TOKEN_ATTRIBUTE, grant.get());
        chain.doFilter(req, res);
    }

    static boolean adminOnly(String path) {
        for (String p : ADMIN_ONLY) {
            if (path.startsWith(p)) {
                return true;
            }
        }
        return false;
    }

    /**
     * A browser names the page a change came from in {@code Origin}. When it does, it must be this server
     * or the screens' own address ({@code workflow-god.client-url}). No Origin (scripts, older browsers)
     * is left to the {@code X-WG-Request} check.
     */
    boolean sameSite(HttpServletRequest req) {
        String origin = req.getHeader("Origin");
        if (origin == null || origin.isBlank()) {
            return true;
        }
        if ("null".equals(origin)) {
            return false;
        }
        String o = origin.toLowerCase().replaceAll("/+$", "");
        String host = req.getHeader("Host");
        if (host != null && (o.equals("http://" + host.toLowerCase()) || o.equals("https://" + host.toLowerCase()))) {
            return true;
        }
        return clientUrl != null && !clientUrl.isBlank() && o.equals(clientUrl.toLowerCase().replaceAll("/+$", ""))
                || clientUrl != null && clientUrl.toLowerCase().startsWith(o + "/");
    }

    static String bearer(HttpServletRequest req) {
        String h = req.getHeader("Authorization");
        if (h != null && h.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String t = h.substring(7).strip();
            return t.startsWith("wgs_") || t.startsWith(ApiTokens.PREFIX) ? t : null;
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
