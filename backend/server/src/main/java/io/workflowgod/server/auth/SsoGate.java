package io.workflowgod.server.auth;

import io.workflowgod.core.engine.EngineException;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Decides who a request from the sign-in proxy is. Only requests whose network address is one of
 * the trusted proxies count; anyone else sending the same header is refused, because a header alone
 * proves nothing.
 */
@Component
public class SsoGate {

    private record Range(byte[] base, int bits) {
    }

    private final SsoProperties props;
    private final List<Range> trusted = new ArrayList<>();

    public SsoGate(SsoProperties props) {
        this.props = props;
        if (props.enabled()) {
            if (props.trustedProxies() == null || props.trustedProxies().isBlank()) {
                throw new IllegalStateException("workflow-god.sso.trusted-proxies must list the sign-in proxy's addresses when SSO is on");
            }
            for (String part : props.trustedProxies().split(",")) {
                String p = part.strip();
                if (!p.isEmpty()) {
                    trusted.add(range(p));
                }
            }
        }
    }

    public boolean enabled() {
        return props.enabled();
    }

    public boolean passwordLogin() {
        return !props.enabled() || props.passwordLoginOrDefault();
    }

    /** The identity the proxy vouches for: user id or email, lower case. */
    public String identity(String remoteAddress, java.util.function.Function<String, String> headers) {
        if (!props.enabled()) {
            throw new EngineException(EngineException.Kind.NOT_FOUND, "Company sign-in isn't set up on this server");
        }
        if (!trustedAddress(remoteAddress)) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "Company sign-in only works through the company's sign-in page");
        }
        String who = headers.apply(props.header());
        if (who == null || who.isBlank()) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "The company sign-in didn't say who you are. Try signing in again");
        }
        return who.strip().toLowerCase(Locale.ROOT);
    }

    public String name(java.util.function.Function<String, String> headers) {
        return props.nameHeader() == null || props.nameHeader().isBlank() ? null : headers.apply(props.nameHeader());
    }

    public boolean autoCreate() {
        return props.autoCreateOrDefault();
    }

    boolean trustedAddress(String address) {
        if (address == null) {
            return false;
        }
        byte[] a;
        try {
            a = InetAddress.getByName(address).getAddress();
        } catch (Exception e) {
            return false;
        }
        for (Range r : trusted) {
            if (r.base().length == a.length && matches(r, a)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matches(Range r, byte[] a) {
        int bits = r.bits();
        for (int i = 0; i < a.length && bits > 0; i++, bits -= 8) {
            int mask = bits >= 8 ? 0xFF : (0xFF << (8 - bits)) & 0xFF;
            if ((a[i] & mask) != (r.base()[i] & mask)) {
                return false;
            }
        }
        return true;
    }

    private static Range range(String spec) {
        try {
            String[] p = spec.split("/");
            if (!p[0].matches("[0-9a-fA-F:.]+")) {
                throw new IllegalArgumentException();
            }
            byte[] base = InetAddress.getByName(p[0]).getAddress();
            int bits = p.length > 1 ? Integer.parseInt(p[1]) : base.length * 8;
            if (bits < 0 || bits > base.length * 8) {
                throw new IllegalArgumentException();
            }
            return new Range(base, bits);
        } catch (Exception e) {
            throw new IllegalStateException("'" + spec + "' in workflow-god.sso.trusted-proxies isn't an address or range like 10.0.0.0/8", e);
        }
    }

    static Map<String, Object> describe(SsoProperties p) {
        return Map.of("enabled", p.enabled());
    }
}
