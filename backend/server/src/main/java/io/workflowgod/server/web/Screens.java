package io.workflowgod.server.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Serves the built screens (client/dist) from the server itself when {@code client-dir}
 * (WG_CLIENT_DIR) is set, so one address serves both and no separate web server is needed.
 * Files under /assets have their content in their names, so browsers keep them for a year;
 * index.html is checked every time, so people get a new version as soon as it's deployed.
 * Pages get a content security policy that allows only this server, the inline theme script
 * (by its hash) and the web fonts.
 */
// First, so Spring Boot's own catch-all for static files doesn't take /** before it.
@Order(Ordered.HIGHEST_PRECEDENCE)
@Component
public class Screens implements WebMvcConfigurer {

    private static final Logger log = LoggerFactory.getLogger(Screens.class);
    private static final Pattern INLINE_SCRIPT = Pattern.compile("<script>(.*?)</script>", Pattern.DOTALL);

    private final Path dir;
    // Worked out again when index.html changes, so new screens can be copied in without a restart.
    private volatile String csp;
    private volatile long cspFrom;

    public Screens(@Value("${workflow-god.client-dir:}") String clientDir) {
        Path found = null;
        if (clientDir != null && !clientDir.isBlank()) {
            Path d = Path.of(clientDir.strip()).toAbsolutePath().normalize();
            Path index = d.resolve("index.html");
            if (Files.isRegularFile(index)) {
                found = d;
                log.info("Serving the screens from {}", d);
            } else {
                log.warn("WG_CLIENT_DIR is {}, but there is no index.html there. Build the screens with"
                        + " 'cd client && npm run build' and point it at client/dist", d);
            }
        }
        this.dir = found;
    }

    /** The content security policy for pages, or null when this server doesn't serve the screens. */
    public String pagePolicy() {
        if (dir == null) {
            return null;
        }
        Path index = dir.resolve("index.html");
        try {
            long modified = Files.getLastModifiedTime(index).toMillis();
            if (csp == null || modified != cspFrom) {
                csp = policyFor(Files.readString(index));
                cspFrom = modified;
            }
        } catch (IOException e) {
            if (csp == null) {
                csp = policyFor("");
            }
        }
        return csp;
    }

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        // The resource handler skips an empty path, so the bare address is passed on to index.html.
        if (dir != null) {
            registry.addViewController("/").setViewName("forward:/index.html");
        }
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        if (dir == null) {
            return;
        }
        String root = dir.toUri().toString();
        registry.addResourceHandler("/assets/**")
                .addResourceLocations(root + "assets/")
                .setCacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable());
        registry.addResourceHandler("/**")
                .addResourceLocations(root)
                .setCacheControl(CacheControl.noCache())
                .resourceChain(false)
                .addResolver(new PathResourceResolver() {
                    @Override
                    protected Resource getResource(String path, Resource location) throws IOException {
                        Resource r = location.createRelative(path);
                        if (!path.isEmpty() && r.exists() && r.isReadable() && r.isFile()) {
                            return r;
                        }
                        // The screens route with #/..., so anything else that isn't a file gets the app,
                        // except server addresses, which keep their own not-found answers.
                        // A missing file (a name with an extension, such as favicon.ico) is a plain not-found, not the app.
                        if (path.startsWith("api/") || path.equals("mcp") || path.startsWith("assets/") || path.matches(".*\\.[A-Za-z0-9]{1,8}$")) {
                            return null;
                        }
                        return location.createRelative("index.html");
                    }
                });
    }

    static String policyFor(String indexHtml) {
        List<String> hashes = new ArrayList<>();
        Matcher m = INLINE_SCRIPT.matcher(indexHtml);
        while (m.find()) {
            hashes.add("'sha256-" + sha256(m.group(1)) + "'");
        }
        return String.join("; ",
                "default-src 'self'",
                "script-src 'self'" + (hashes.isEmpty() ? "" : " " + String.join(" ", hashes)),
                // React sets style attributes, and the fonts' stylesheet comes from Google Fonts.
                "style-src 'self' 'unsafe-inline' https://fonts.googleapis.com",
                "font-src 'self' https://fonts.gstatic.com data:",
                "img-src 'self' data: blob:",
                "connect-src 'self'",
                "object-src 'none'",
                "base-uri 'self'",
                "form-action 'self'",
                "frame-ancestors 'none'");
    }

    private static String sha256(String text) {
        try {
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
