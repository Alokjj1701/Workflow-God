package io.workflowgod.server.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.workflowgod.core.engine.EngineException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Company sign-in with OpenID Connect, against a small pretend identity provider. */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class OidcFlowTest {

    private static final String TEST_DB = System.getenv("WG_TEST_DB_URL");
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static HttpServer idp;
    private static String issuer;
    private static KeyPair rsa;
    private static KeyPair ec;
    /** What the token endpoint puts in the next ID token; tests change it. */
    private static volatile Consumer<Map<String, Object>> tweak = c -> { };
    private static volatile String lastNonce;
    private static volatile String lastChallenge;
    private static volatile String verifierSeen;

    static boolean databaseAvailable() {
        return TEST_DB != null && !TEST_DB.isBlank();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws Exception {
        startIdp();
        registry.add("spring.datasource.url", () -> TEST_DB);
        String dir = Files.createTempDirectory("wg-oidc").toString();
        registry.add("workflow-god.file-dir", () -> dir);
        registry.add("workflow-god.secret-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
        registry.add("workflow-god.client-url", () -> "http://localhost:5173/");
        registry.add("workflow-god.oidc.issuer", () -> issuer);
        registry.add("workflow-god.oidc.client-id", () -> "wg-test");
        registry.add("workflow-god.oidc.client-secret", () -> "shh");
        registry.add("workflow-god.oidc.redirect-uri", () -> "http://localhost:8080/api/auth/oidc/callback");
        registry.add("workflow-god.oidc.claim", () -> "preferred_username");
    }

    static void startIdp() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        rsa = g.generateKeyPair();
        KeyPairGenerator e = KeyPairGenerator.getInstance("EC");
        e.initialize(new ECGenParameterSpec("secp256r1"));
        ec = e.generateKeyPair();
        idp = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        issuer = "http://127.0.0.1:" + idp.getAddress().getPort();
        idp.createContext("/.well-known/openid-configuration", ex -> send(ex, Map.of("issuer", issuer, "authorization_endpoint", issuer + "/authorize",
                "token_endpoint", issuer + "/token", "jwks_uri", issuer + "/jwks")));
        idp.createContext("/jwks", ex -> {
            RSAPublicKey r = (RSAPublicKey) rsa.getPublic();
            ECPublicKey p = (ECPublicKey) ec.getPublic();
            send(ex, Map.of("keys", List.of(
                    Map.of("kty", "RSA", "kid", "r1", "use", "sig", "n", B64.encodeToString(unsigned(r.getModulus())), "e", B64.encodeToString(unsigned(r.getPublicExponent()))),
                    Map.of("kty", "EC", "kid", "e1", "crv", "P-256", "x", B64.encodeToString(fixed(p.getW().getAffineX())), "y", B64.encodeToString(fixed(p.getW().getAffineY()))))));
        });
        idp.createContext("/token", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, String> form = form(body);
            verifierSeen = form.get("code_verifier");
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            if (!"Basic " .concat(Base64.getEncoder().encodeToString("wg-test:shh".getBytes())).equals(auth) || !"good-code".equals(form.get("code"))) {
                ex.sendResponseHeaders(400, -1);
                ex.close();
                return;
            }
            Map<String, Object> claims = claims(lastNonce);
            tweak.accept(claims);
            send(ex, Map.of("id_token", sign("RS256", "r1", claims), "token_type", "Bearer"));
        });
        idp.start();
    }

    @AfterAll
    static void stop() {
        if (idp != null) {
            idp.stop(0);
        }
    }

    @LocalServerPort int port;
    @Autowired Oidc oidc;

    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

    @Test
    void signsInWithTheProviderAndRefusesAnythingOff() throws Exception {
        JsonNode options = JSON.readTree(get("/api/auth/options", null).body());
        assertThat(options.path("oidc").asBoolean()).isTrue();

        // Start: off to the provider with state, nonce and a PKCE challenge, and a cookie remembering them.
        tweak = c -> { };
        Started st = start();
        assertThat(st.location).startsWith(issuer + "/authorize?").contains("code_challenge_method=S256", "client_id=wg-test");

        HttpResponse<String> back = get("/api/auth/oidc/callback?code=good-code&state=" + st.state, st.cookie);
        assertThat(back.statusCode()).isEqualTo(302);
        assertThat(back.headers().firstValue("Location").orElse("")).isEqualTo("http://localhost:5173/");
        assertThat(B64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifierSeen.getBytes()))).isEqualTo(lastChallenge);
        String session = back.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith("wg_session=")).findFirst().orElseThrow();
        HttpResponse<String> me = get("/api/me", session.substring(0, session.indexOf(';')));
        assertThat(JSON.readTree(me.body()).path("id").asText()).isEqualTo("asha");

        // Wrong state, no cookie, a provider error, and someone with no account: back to the screens with a reason.
        Started s2 = start();
        assertThat(error(get("/api/auth/oidc/callback?code=good-code&state=forged", s2.cookie))).contains("doesn't match");
        assertThat(error(get("/api/auth/oidc/callback?code=good-code&state=" + s2.state, null))).contains("Please try again");
        assertThat(error(get("/api/auth/oidc/callback?error=access_denied&state=" + s2.state, s2.cookie))).contains("access_denied");
        tweak = c -> c.put("preferred_username", "not-a-person-here");
        Started s3 = start();
        assertThat(error(get("/api/auth/oidc/callback?code=good-code&state=" + s3.state, s3.cookie))).contains("no Workflow God account");
        tweak = c -> { };
    }

    @Test
    void idTokensAreCheckedCarefully() throws Exception {
        start(); // reads the provider's settings
        Instant now = Instant.now();
        assertThat(oidc.verify(sign("RS256", "r1", claims("n1")), "n1", now).login()).isEqualTo("asha");
        assertThat(oidc.verify(sign("ES256", "e1", claims("n1")), "n1", now).login()).isEqualTo("asha");

        assertRefused(sign("RS256", "r1", claims("n1")), "n2", "doesn't belong");
        assertRefused(with("aud", "someone-else"), "n1", "different app");
        assertRefused(with("iss", "https://evil.example"), "n1", "different issuer");
        assertRefused(with("exp", now.minusSeconds(600).getEpochSecond()), "n1", "expired");
        assertRefused(with("iat", now.plusSeconds(3600).getEpochSecond()), "n1", "future");
        String good = sign("RS256", "r1", claims("n1"));
        String[] p = good.split("\\.");
        Map<String, Object> other = claims("n1");
        other.put("preferred_username", "meera");
        assertRefused(p[0] + "." + B64.encodeToString(JSON.writeValueAsBytes(other)) + "." + p[2], "n1", "signature");
        String none = B64.encodeToString("{\"alg\":\"none\"}".getBytes()) + "." + p[1] + ".";
        assertRefused(none, "n1", "isn't accepted");
        String hs = B64.encodeToString("{\"alg\":\"HS256\",\"kid\":\"r1\"}".getBytes()) + "." + p[1] + "." + p[2];
        assertRefused(hs, "n1", "isn't accepted");
        assertRefused(sign("RS256", "unknown-kid", claims("n1")), "n1", "no key");
    }

    private void assertRefused(String token, String nonce, String words) {
        assertThatThrownBy(() -> oidc.verify(token, nonce, Instant.now())).isInstanceOf(EngineException.class).hasMessageContaining(words);
    }

    private static String with(String claim, Object value) throws Exception {
        Map<String, Object> c = claims("n1");
        c.put(claim, value);
        return sign("RS256", "r1", c);
    }

    record Started(String location, String state, String cookie) {
    }

    private Started start() throws Exception {
        HttpResponse<String> r = get("/api/auth/oidc/start", null);
        assertThat(r.statusCode()).isEqualTo(302);
        String loc = r.headers().firstValue("Location").orElseThrow();
        Map<String, String> q = form(URI.create(loc).getRawQuery());
        lastNonce = q.get("nonce");
        lastChallenge = q.get("code_challenge");
        String c = r.headers().allValues("Set-Cookie").stream().filter(x -> x.startsWith(Oidc.COOKIE + "=")).findFirst().orElseThrow();
        assertThat(c).contains("HttpOnly").contains("Path=/api/auth/oidc");
        return new Started(loc, q.get("state"), c.substring(0, c.indexOf(';')));
    }

    private static String error(HttpResponse<String> r) {
        assertThat(r.statusCode()).isEqualTo(302);
        String loc = r.headers().firstValue("Location").orElse("");
        assertThat(loc).contains("sso_error=");
        assertThat(r.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("wg_session="));
        return URLDecoder.decode(loc.substring(loc.indexOf("sso_error=") + 10), StandardCharsets.UTF_8);
    }

    private HttpResponse<String> get(String path, String cookie) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET();
        if (cookie != null) {
            b.header("Cookie", cookie);
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static Map<String, Object> claims(String nonce) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("iss", issuer);
        c.put("aud", "wg-test");
        c.put("sub", "123");
        c.put("preferred_username", "asha");
        c.put("name", "Asha Rao");
        c.put("nonce", nonce);
        c.put("iat", Instant.now().getEpochSecond());
        c.put("exp", Instant.now().plusSeconds(300).getEpochSecond());
        return c;
    }

    static String sign(String alg, String kid, Map<String, Object> claims) {
        try {
            String head = B64.encodeToString(JSON.writeValueAsBytes(Map.of("alg", alg, "kid", kid, "typ", "JWT")));
            String body = B64.encodeToString(JSON.writeValueAsBytes(claims));
            Signature s = Signature.getInstance(alg.equals("RS256") ? "SHA256withRSA" : "SHA256withECDSAinP1363Format");
            s.initSign(alg.equals("RS256") ? rsa.getPrivate() : ec.getPrivate());
            s.update((head + "." + body).getBytes(StandardCharsets.US_ASCII));
            return head + "." + body + "." + B64.encodeToString(s.sign());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void send(com.sun.net.httpserver.HttpExchange ex, Object body) throws IOException {
        byte[] b = JSON.writeValueAsBytes(body);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, b.length);
        ex.getResponseBody().write(b);
        ex.close();
    }

    private static Map<String, String> form(String s) {
        Map<String, String> m = new HashMap<>();
        for (String kv : s.split("&")) {
            int i = kv.indexOf('=');
            if (i > 0) {
                m.put(URLDecoder.decode(kv.substring(0, i), StandardCharsets.UTF_8), URLDecoder.decode(kv.substring(i + 1), StandardCharsets.UTF_8));
            }
        }
        return m;
    }

    private static byte[] unsigned(BigInteger v) {
        byte[] b = v.toByteArray();
        return b[0] == 0 ? Arrays.copyOfRange(b, 1, b.length) : b;
    }

    private static byte[] fixed(BigInteger v) {
        byte[] b = unsigned(v);
        byte[] out = new byte[32];
        System.arraycopy(b, 0, out, 32 - b.length, b.length);
        return out;
    }
}
