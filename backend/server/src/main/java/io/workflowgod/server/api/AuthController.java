package io.workflowgod.server.api;

import io.workflowgod.core.engine.EngineException;
import io.workflowgod.server.WgProperties;
import io.workflowgod.server.auth.Accounts;
import io.workflowgod.server.auth.AuthFilter;
import io.workflowgod.server.auth.Directory;
import io.workflowgod.server.auth.LoginLimiter;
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

    public AuthController(Accounts accounts, Sessions sessions, CaseService cases, Directory directory, WgProperties props, LoginLimiter limiter) {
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

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest http) {
        sessions.end((String) http.getAttribute(AuthFilter.TOKEN_ATTRIBUTE));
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
