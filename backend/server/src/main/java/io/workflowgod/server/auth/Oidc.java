package io.workflowgod.server.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.workflowgod.core.engine.EngineException;
import org.springframework.stereotype.Service;

import java.math.BigInteger;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * OpenID Connect sign-in with the authorization code flow and PKCE. The browser goes to the provider
 * with a random state, nonce and code challenge, kept in a short-lived encrypted cookie; the provider
 * sends it back with a code, which the server swaps for an ID token. The token's signature (RS256 or
 * ES256, from the provider's published keys), issuer, audience, expiry and nonce are all checked
 * before anyone is signed in. Only JDK crypto is used.
 */
@Service
public class Oidc {

    public static final String COOKIE = "wg_oidc";
    private static final Duration FLOW_TIME = Duration.ofMinutes(10);
    private static final Duration SKEW = Duration.ofMinutes(2);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder D64 = Base64.getUrlDecoder();

    public record Start(String redirect, String cookie) {
    }

    /** Who signed in, as the provider says. */
    public record Identity(String login, String name) {
    }

    private final OidcProperties props;
    private final SecretBox box;
    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
    private volatile JsonNode discovery;
    private volatile Instant discoveredAt = Instant.EPOCH;
    private volatile JsonNode jwks;
    private volatile Instant jwksAt = Instant.EPOCH;

    public Oidc(OidcProperties props, SecretBox box) {
        this.props = props;
        this.box = box;
    }

    public boolean enabled() {
        return props.enabled();
    }

    public String label() {
        return props.labelOrDefault();
    }

    /** Where to send the browser, and the cookie that remembers this attempt. */
    public Start start() {
        require();
        JsonNode d = discovery();
        String state = random();
        String nonce = random();
        String verifier = random() + random();
        String challenge = B64.encodeToString(sha256(verifier));
        Map<String, Object> flow = new LinkedHashMap<>();
        flow.put("s", state);
        flow.put("n", nonce);
        flow.put("v", verifier);
        flow.put("e", Instant.now().plus(FLOW_TIME).getEpochSecond());
        SecretBox.Sealed sealed;
        try {
            sealed = box.seal(json.writeValueAsString(flow), COOKIE);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        String cookie = B64.encodeToString(sealed.nonce()) + "." + B64.encodeToString(sealed.data());
        String url = text(d, "authorization_endpoint") + (text(d, "authorization_endpoint").contains("?") ? "&" : "?")
                + "response_type=code&client_id=" + enc(props.clientId()) + "&redirect_uri=" + enc(props.redirectUri())
                + "&scope=" + enc("openid email profile") + "&state=" + enc(state) + "&nonce=" + enc(nonce)
                + "&code_challenge=" + enc(challenge) + "&code_challenge_method=S256";
        return new Start(url, cookie);
    }

    /** Finishes the sign-in: checks the state, swaps the code for an ID token and checks the token. */
    public Identity finish(String code, String state, String error, String cookie) {
        require();
        if (error != null && !error.isBlank()) {
            throw refused("The company sign-in didn't finish (" + error.replaceAll("[^A-Za-z0-9_]", "") + ")");
        }
        JsonNode flow = openCookie(cookie);
        if (state == null || !MessageDigest.isEqual(state.getBytes(StandardCharsets.UTF_8), flow.path("s").asText().getBytes(StandardCharsets.UTF_8))) {
            throw refused("This sign-in link doesn't match the one we started. Please try again");
        }
        if (code == null || code.isBlank() || code.length() > 4096) {
            throw refused("The company sign-in sent no code");
        }
        JsonNode d = discovery();
        StringBuilder form = new StringBuilder("grant_type=authorization_code&code=").append(enc(code))
                .append("&redirect_uri=").append(enc(props.redirectUri())).append("&code_verifier=").append(enc(flow.path("v").asText()))
                .append("&client_id=").append(enc(props.clientId()));
        HttpRequest.Builder req = HttpRequest.newBuilder(uri(text(d, "token_endpoint"))).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded").header("Accept", "application/json");
        if (props.clientSecret() != null && !props.clientSecret().isBlank()) {
            req.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(
                    (enc(props.clientId()) + ":" + enc(props.clientSecret())).getBytes(StandardCharsets.UTF_8)));
        }
        JsonNode tokens = getJson(req.POST(HttpRequest.BodyPublishers.ofString(form.toString())).build(), "swap the sign-in code");
        String idToken = tokens.path("id_token").asText("");
        if (idToken.isEmpty()) {
            throw refused("The company sign-in gave no ID token");
        }
        return verify(idToken, flow.path("n").asText(), Instant.now());
    }

    /** Checks an ID token's signature and claims. Package-visible for tests. */
    Identity verify(String idToken, String expectedNonce, Instant now) {
        String[] parts = idToken.split("\\.", -1);
        if (parts.length != 3) {
            throw refused("The ID token isn't in the right shape");
        }
        JsonNode header = parse(parts[0]);
        JsonNode claims = parse(parts[1]);
        String alg = header.path("alg").asText();
        if (!alg.equals("RS256") && !alg.equals("ES256")) {
            throw refused("The ID token is signed with " + alg.replaceAll("[^A-Za-z0-9]", "") + ", which isn't accepted");
        }
        PublicKey key = key(header.path("kid").asText(null), alg);
        try {
            Signature sig = Signature.getInstance(alg.equals("RS256") ? "SHA256withRSA" : "SHA256withECDSA");
            sig.initVerify(key);
            sig.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            byte[] s = D64.decode(parts[2]);
            if (!sig.verify(alg.equals("ES256") ? derFromJose(s) : s)) {
                throw refused("The ID token's signature doesn't match the provider's keys");
            }
        } catch (EngineException e) {
            throw e;
        } catch (Exception e) {
            throw refused("The ID token's signature can't be checked");
        }
        if (!props.issuer().replaceAll("/+$", "").equals(claims.path("iss").asText().replaceAll("/+$", ""))) {
            throw refused("The ID token comes from a different issuer");
        }
        JsonNode aud = claims.path("aud");
        boolean ours = aud.isArray() ? containsText(aud, props.clientId()) : props.clientId().equals(aud.asText());
        if (!ours || aud.isArray() && aud.size() > 1 && claims.has("azp") && !props.clientId().equals(claims.path("azp").asText())) {
            throw refused("The ID token was made for a different app");
        }
        if (!claims.has("exp") || Instant.ofEpochSecond(claims.path("exp").asLong()).plus(SKEW).isBefore(now)) {
            throw refused("The ID token has expired. Please sign in again");
        }
        if (claims.has("iat") && Instant.ofEpochSecond(claims.path("iat").asLong()).minus(SKEW).isAfter(now)) {
            throw refused("The ID token is dated in the future; check the server's clock");
        }
        if (expectedNonce == null || !expectedNonce.equals(claims.path("nonce").asText())) {
            throw refused("The ID token doesn't belong to this sign-in");
        }
        String c = props.claimOrDefault();
        String login = claims.path(c).asText("").strip().toLowerCase();
        if (login.isEmpty()) {
            throw refused("The company sign-in didn't say who you are (no " + c + ")");
        }
        if (c.equals("email") && claims.has("email_verified") && !claims.path("email_verified").asBoolean()) {
            throw refused("Your email address isn't verified with the company sign-in");
        }
        return new Identity(login, claims.path("name").asText(null));
    }

    // ---------------------------------------------------------------- keys and discovery

    private PublicKey key(String kid, String alg) {
        Optional<PublicKey> k = findKey(jwks(false), kid, alg);
        if (k.isEmpty()) {
            k = findKey(jwks(true), kid, alg); // the provider may have rotated its keys
        }
        return k.orElseThrow(() -> refused("The provider has no key matching the ID token"));
    }

    private Optional<PublicKey> findKey(JsonNode set, String kid, String alg) {
        for (JsonNode k : set.path("keys")) {
            if (kid != null && !kid.equals(k.path("kid").asText(null))) {
                continue;
            }
            if (k.has("use") && !"sig".equals(k.path("use").asText())) {
                continue;
            }
            try {
                if (alg.equals("RS256") && "RSA".equals(k.path("kty").asText())) {
                    return Optional.of(KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(big(k, "n"), big(k, "e"))));
                }
                if (alg.equals("ES256") && "EC".equals(k.path("kty").asText()) && "P-256".equals(k.path("crv").asText())) {
                    AlgorithmParameters p = AlgorithmParameters.getInstance("EC");
                    p.init(new ECGenParameterSpec("secp256r1"));
                    ECParameterSpec spec = p.getParameterSpec(ECParameterSpec.class);
                    return Optional.of(KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(big(k, "x"), big(k, "y")), spec)));
                }
            } catch (Exception ignored) {
                // a key we can't read is skipped
            }
        }
        return Optional.empty();
    }

    private synchronized JsonNode jwks(boolean refresh) {
        if (jwks == null || refresh && jwksAt.isBefore(Instant.now().minusSeconds(30)) || jwksAt.isBefore(Instant.now().minus(Duration.ofHours(6)))) {
            jwks = getJson(HttpRequest.newBuilder(uri(text(discovery(), "jwks_uri"))).timeout(Duration.ofSeconds(10)).GET().build(), "read the provider's keys");
            jwksAt = Instant.now();
        }
        return jwks;
    }

    private synchronized JsonNode discovery() {
        if (discovery == null || discoveredAt.isBefore(Instant.now().minus(Duration.ofHours(6)))) {
            String issuer = props.issuer().replaceAll("/+$", "");
            JsonNode d = getJson(HttpRequest.newBuilder(uri(issuer + "/.well-known/openid-configuration")).timeout(Duration.ofSeconds(10)).GET().build(),
                    "read the provider's settings");
            if (!issuer.equals(d.path("issuer").asText().replaceAll("/+$", ""))) {
                throw refused("The provider's settings name a different issuer than WG_OIDC_ISSUER");
            }
            discovery = d;
            discoveredAt = Instant.now();
        }
        return discovery;
    }

    // ---------------------------------------------------------------- helpers

    private JsonNode openCookie(String cookie) {
        if (cookie == null || !cookie.contains(".")) {
            throw refused("The sign-in took too long or started in another browser. Please try again");
        }
        try {
            String[] p = cookie.split("\\.", 2);
            JsonNode flow = json.readTree(box.open(D64.decode(p[0]), D64.decode(p[1]), COOKIE));
            if (Instant.ofEpochSecond(flow.path("e").asLong()).isBefore(Instant.now())) {
                throw refused("The sign-in took too long. Please try again");
            }
            return flow;
        } catch (EngineException e) {
            throw e;
        } catch (Exception e) {
            throw refused("The sign-in took too long or started in another browser. Please try again");
        }
    }

    private JsonNode getJson(HttpRequest req, String what) {
        try {
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() / 100 != 2) {
                throw refused("Couldn't " + what + " (the provider answered " + res.statusCode() + ")");
            }
            return json.readTree(res.body());
        } catch (EngineException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw refused("Couldn't " + what);
        } catch (Exception e) {
            throw refused("Couldn't " + what);
        }
    }

    /** Provider addresses must use https, except on this machine (for trying it out). */
    static URI uri(String s) {
        URI u = URI.create(s);
        String host = u.getHost() == null ? "" : u.getHost();
        boolean local = host.equals("localhost") || host.equals("127.0.0.1") || host.equals("::1") || host.equals("[::1]");
        if (!"https".equalsIgnoreCase(u.getScheme()) && !(local && "http".equalsIgnoreCase(u.getScheme()))) {
            throw refused("Company sign-in addresses must use https");
        }
        return u;
    }

    private void require() {
        if (!props.enabled()) {
            throw new EngineException(EngineException.Kind.NOT_FOUND, "Company sign-in isn't set up");
        }
        if (props.redirectUri() == null || props.redirectUri().isBlank()) {
            throw refused("WG_OIDC_REDIRECT_URI isn't set");
        }
    }

    private static EngineException refused(String m) {
        return new EngineException(EngineException.Kind.NOT_ALLOWED, m);
    }

    private JsonNode parse(String part) {
        try {
            return json.readTree(D64.decode(part));
        } catch (Exception e) {
            throw refused("The ID token can't be read");
        }
    }

    private static String text(JsonNode d, String field) {
        String v = d.path(field).asText("");
        if (v.isEmpty()) {
            throw refused("The provider's settings have no " + field);
        }
        return v;
    }

    private static boolean containsText(JsonNode arr, String v) {
        for (JsonNode n : arr) {
            if (v.equals(n.asText())) {
                return true;
            }
        }
        return false;
    }

    private static BigInteger big(JsonNode k, String f) {
        return new BigInteger(1, D64.decode(k.path(f).asText()));
    }

    /** JOSE ES256 signatures are r||s (32 bytes each); Java wants DER. */
    static byte[] derFromJose(byte[] rs) {
        if (rs.length != 64) {
            throw refused("The ID token's signature has the wrong length");
        }
        byte[] r = der(java.util.Arrays.copyOfRange(rs, 0, 32));
        byte[] s = der(java.util.Arrays.copyOfRange(rs, 32, 64));
        byte[] out = new byte[6 + r.length + s.length];
        out[0] = 0x30;
        out[1] = (byte) (4 + r.length + s.length);
        out[2] = 0x02;
        out[3] = (byte) r.length;
        System.arraycopy(r, 0, out, 4, r.length);
        out[4 + r.length] = 0x02;
        out[5 + r.length] = (byte) s.length;
        System.arraycopy(s, 0, out, 6 + r.length, s.length);
        return out;
    }

    private static byte[] der(byte[] v) {
        int i = 0;
        while (i < v.length - 1 && v[i] == 0 && (v[i + 1] & 0x80) == 0) {
            i++;
        }
        byte[] t = java.util.Arrays.copyOfRange(v, i, v.length);
        if ((t[0] & 0x80) != 0) {
            byte[] p = new byte[t.length + 1];
            System.arraycopy(t, 0, p, 1, t.length);
            return p;
        }
        return t;
    }

    private static String random() {
        byte[] b = new byte[24];
        RANDOM.nextBytes(b);
        return B64.encodeToString(b);
    }

    private static byte[] sha256(String s) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.US_ASCII));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
