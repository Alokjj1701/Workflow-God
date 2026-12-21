package io.workflowgod.server.api;

import io.workflowgod.core.engine.EngineException;
import io.workflowgod.server.WgProperties;
import io.workflowgod.server.auth.Accounts;
import io.workflowgod.server.auth.AuthFilter;
import io.workflowgod.server.auth.Directory;
import io.workflowgod.server.auth.LoginLimiter;
import io.workflowgod.server.auth.SsoGate;
import io.workflowgod.server.auth.Sessions;
import io.workflowgod.server.cases.CaseService;
import io.workflowgod.server.cases.Views;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/** Signing in and out, and changing your own password. */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    public record LoginRequest(String login, String password) {
    }

    /** {@code token} is for scripts (send it as "Authorization: Bearer ..."); browsers use the cookie. */
    public record LoginReply(Views.Me me, String token) {
    }

    public record PasswordRequest(String current, String password) {
    }

    private final Accounts accounts;
    private final Sessions sessions;
    private final CaseService cases;
    private final Directory directory;
    private final WgProperties props;
    private final LoginLimiter limiter;
    private final SsoGate sso;
    private final io.workflowgod.server.auth.Oidc oidc;
    private final io.workflowgod.server.auth.OidcProperties oidcProps;
    private final String clientUrl;
    @org.springframework.beans.factory.annotation.Autowired
    private io.workflowgod.server.setup.Workspace workspace;

    public AuthController(Accounts accounts, Sessions sessions, CaseService cases, Directory directory, WgProperties props, LoginLimiter limiter,
                          SsoGate sso, io.workflowgod.server.auth.Oidc oidc, io.workflowgod.server.auth.OidcProperties oidcProps,
                          @org.springframework.beans.factory.annotation.Value("${workflow-god.client-url:/}") String clientUrl) {
        this.oidc = oidc;
        this.oidcProps = oidcProps;
        this.sso = sso;
        this.clientUrl = clientUrl;
        this.limiter = limiter;
        this.accounts = accounts;
        this.sessions = sessions;
        this.cases = cases;
        this.directory = directory;
        this.props = props;
    }

    @PostMapping("/login")
    public ResponseEntity<LoginReply> login(@RequestBody LoginRequest req, HttpServletRequest http) {
        if (req == null || req.login() == null || req.password() == null) {
            throw new EngineException(EngineException.Kind.INVALID, "Enter your user id and password");
        }
        if (!sso.passwordLogin()) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "Sign in with your company account");
        }
        String address = http.getRemoteAddr();
        limiter.check(address);
        Accounts.SignedIn s;
        try {
            s = accounts.login(req.login(), req.password(), http.getHeader(HttpHeaders.USER_AGENT));
        } catch (EngineException e) {
            limiter.failed(address);
            throw e;
        }
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie(s.token(), Duration.ofDays(30)).toString())
                .body(new LoginReply(cases.me(s.person()), s.token()));
    }

    public record Options(boolean sso, boolean passwordLogin, boolean oidc, String oidcLabel, String workspace) {
    }

    /** What the sign-in page offers. */
    @org.springframework.web.bind.annotation.GetMapping("/options")
    public Options options() {
        return new Options(sso.enabled(), sso.passwordLogin(), oidc.enabled(), oidc.enabled() ? oidc.label() : null, workspace.name());
    }

    /** Company sign-in with OpenID Connect: sends the browser to the identity provider. */
    @org.springframework.web.bind.annotation.GetMapping("/oidc/start")
    public ResponseEntity<Void> oidcStart() {
        try {
            io.workflowgod.server.auth.Oidc.Start st = oidc.start();
            return ResponseEntity.status(302).header(HttpHeaders.LOCATION, st.redirect())
                    .header(HttpHeaders.SET_COOKIE, flowCookie(st.cookie(), Duration.ofMinutes(10)).toString()).build();
        } catch (EngineException e) {
            return backToScreens(e.getMessage());
        }
    }

    /** The identity provider sends the browser back here. Signs the person in and goes to the screens. */
    @org.springframework.web.bind.annotation.GetMapping("/oidc/callback")
    public ResponseEntity<Void> oidcCallback(@org.springframework.web.bind.annotation.RequestParam(required = false) String code,
                                             @org.springframework.web.bind.annotation.RequestParam(required = false) String state,
                                             @org.springframework.web.bind.annotation.RequestParam(required = false) String error,
                                             HttpServletRequest http) {
        String flow = null;
        if (http.getCookies() != null) {
            for (jakarta.servlet.http.Cookie c : http.getCookies()) {
                if (io.workflowgod.server.auth.Oidc.COOKIE.equals(c.getName())) {
                    flow = c.getValue();
                }
            }
        }
        try {
            io.workflowgod.server.auth.Oidc.Identity who = oidc.finish(code, state, error, flow);
            Accounts.SignedIn s = accounts.ssoLogin(who.login(), who.name(), oidcProps.autoCreateOrDefault(), http.getHeader(HttpHeaders.USER_AGENT));
            return ResponseEntity.status(302).header(HttpHeaders.LOCATION, screens())
                    .header(HttpHeaders.SET_COOKIE, cookie(s.token(), Duration.ofDays(30)).toString())
                    .header(HttpHeaders.SET_COOKIE, flowCookie("", Duration.ZERO).toString()).build();
        } catch (EngineException e) {
            return ResponseEntity.status(302).header(HttpHeaders.LOCATION, screens() + (screens().contains("?") ? "&" : "?") + "sso_error="
                            + java.net.URLEncoder.encode(e.getMessage(), java.nio.charset.StandardCharsets.UTF_8))
                    .header(HttpHeaders.SET_COOKIE, flowCookie("", Duration.ZERO).toString()).build();
        }
    }

    private ResponseEntity<Void> backToScreens(String message) {
        return ResponseEntity.status(302).header(HttpHeaders.LOCATION, screens() + (screens().contains("?") ? "&" : "?") + "sso_error="
                + java.net.URLEncoder.encode(message, java.nio.charset.StandardCharsets.UTF_8)).build();
    }

    private String screens() {
        return clientUrl == null || clientUrl.isBlank() ? "/" : clientUrl;
    }

    private ResponseCookie flowCookie(String value, Duration maxAge) {
        return ResponseCookie.from(io.workflowgod.server.auth.Oidc.COOKIE, value).httpOnly(true).secure(props.secure()).sameSite("Lax")
                .path("/api/auth/oidc").maxAge(maxAge).build();
    }

    /**
     * Company sign-in: the sign-in proxy sends the browser here with the person's identity in a
     * header. Starts a session and goes to the screens.
     */
    @org.springframework.web.bind.annotation.GetMapping("/sso")
    public ResponseEntity<Void> sso(HttpServletRequest http) {
        String who = sso.identity(http.getRemoteAddr(), http::getHeader);
        Accounts.SignedIn s = accounts.ssoLogin(who, sso.name(http::getHeader), sso.autoCreate(), http.getHeader(HttpHeaders.USER_AGENT));
        return ResponseEntity.status(302).header(HttpHeaders.SET_COOKIE, cookie(s.token(), Duration.ofDays(30)).toString())
                .header(HttpHeaders.LOCATION, clientUrl == null || clientUrl.isBlank() ? "/" : clientUrl).build();
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest http) {
        sessions.end((String) http.getAttribute(AuthFilter.TOKEN_ATTRIBUTE));
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString()).build();
    }

    /** Signs you out on every device, this one included (for a lost phone or a shared computer). */
    @PostMapping("/logout-all")
    public ResponseEntity<Void> logoutAll(Directory.Person me) {
        sessions.endAll(me.id(), null);
        directory.log(me.id(), "sessions.ended", me.id(), "Signed out everywhere");
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString()).build();
    }

    @PostMapping("/password")
    public Views.Me password(Directory.Person me, @RequestBody PasswordRequest req, HttpServletRequest http) {
        accounts.changePassword(me, req.current(), req.password(), (String) http.getAttribute(AuthFilter.TOKEN_ATTRIBUTE));
        return cases.me(directory.find(me.id()).orElseThrow());
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(Sessions.COOKIE, value).httpOnly(true).secure(props.secure()).sameSite("Lax").path("/").maxAge(maxAge).build();
    }
}
