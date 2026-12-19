package io.workflowgod.server.auth;

import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.User;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

/** Lets a controller method take the signed-in person as a plain {@code User} (or {@code Directory.Person}) parameter. */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new HandlerMethodArgumentResolver() {
            @Override
            public boolean supportsParameter(MethodParameter p) {
                return p.getParameterType() == User.class || p.getParameterType() == Directory.Person.class;
            }

            @Override
            public Object resolveArgument(MethodParameter p, ModelAndViewContainer mav, NativeWebRequest web, WebDataBinderFactory binders) {
                HttpServletRequest req = web.getNativeRequest(HttpServletRequest.class);
                Directory.Person person = req == null ? null : (Directory.Person) req.getAttribute(AuthFilter.ATTRIBUTE);
                if (person == null) {
                    throw new EngineException(EngineException.Kind.NOT_ALLOWED, "Please sign in");
                }
                return p.getParameterType() == User.class ? person.asUser() : person;
            }
        });
    }
}
