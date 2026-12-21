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
    private final String clientUrl;

    public AuthController(Accounts accounts, Sessions sessions, CaseService cases, Directory directory, WgProperties props, LoginLimiter limiter,
                          SsoGate sso, @org.springframework.beans.factory.annotation.Value("${workflow-god.client-url:/}") String clientUrl) {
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

    public record Options(boolean sso, boolean passwordLogin) {
    }

    /** What the sign-in page offers. */
    @org.springframework.web.bind.annotation.GetMapping("/options")
    public Options options() {
        return new Options(sso.enabled(), sso.passwordLogin());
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
