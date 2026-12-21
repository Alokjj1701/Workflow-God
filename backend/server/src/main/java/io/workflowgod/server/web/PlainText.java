package io.workflowgod.server.web;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.KeyDeserializer;
import com.fasterxml.jackson.databind.deser.std.StringDeserializer;
import com.fasterxml.jackson.databind.module.SimpleModule;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Keeps the NUL character (U+0000) out of what the server stores. The database can't hold it in text
 * or JSON, so one pasted from a PDF used to turn an ordinary submit, comment or draft into an
 * unexpected error. In request bodies it is quietly removed (it's never meant); in a web address it is
 * refused in plain words, before anything else looks at the request.
 */
@Configuration
public class PlainText {

    static String clean(String s) {
        return s == null || s.indexOf('\u0000') < 0 ? s : s.replace("\u0000", "");
    }

    @Bean
    Jackson2ObjectMapperBuilderCustomizer noNulInBodies() {
        SimpleModule m = new SimpleModule("plain-text");
        m.addDeserializer(String.class, new StringDeserializer() {
            @Override
            public String deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
                return clean(super.deserialize(p, ctxt));
            }
        });
        m.addKeyDeserializer(String.class, new KeyDeserializer() {
            @Override
            public Object deserializeKey(String key, DeserializationContext ctxt) {
                return clean(key);
            }
        });
        return builder -> builder.modulesToInstall(m);
    }

    /** Refuses web addresses with a NUL in them; runs before sign-in checks. */
    @Order(-1)
    @org.springframework.stereotype.Component
    static class NoNulInAddress extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
            String q = req.getQueryString();
            String uri = req.getRequestURI();
            if ((q != null && q.toLowerCase(Locale.ROOT).contains("%00")) || (uri != null && (uri.contains("\u0000") || uri.toLowerCase(Locale.ROOT).contains("%00")))) {
                res.setStatus(400);
                res.setContentType("application/json");
                res.getOutputStream().write("{\"message\":\"That address has a character in it that isn't allowed\",\"fieldErrors\":{}}"
                        .getBytes(StandardCharsets.UTF_8));
                return;
            }
            chain.doFilter(req, res);
        }
    }
}
