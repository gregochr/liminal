package org.gregochr.liminal.controller;

import tools.jackson.databind.json.JsonMapper;
import org.gregochr.liminal.config.ValidationErrorHandler;
import org.gregochr.liminal.support.ProductionObjectMapper;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

/**
 * One controller behind real JSON, the application's mapper and error handler, and the signed-in user's id as
 * the principal.
 */
final class Mvc {

    /** The signed-in user; not the id of any alarm in these tests. */
    static final long USER = 7L;

    private static final JsonMapper JSON = ProductionObjectMapper.create();

    private Mvc() {
    }

    static MockMvc of(Object controller) {
        return MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new ValidationErrorHandler())
            .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
            .setMessageConverters(new JacksonJsonHttpMessageConverter(JSON))
            .build();
    }

    static void signIn() {
        SecurityContextHolder.getContext()
            .setAuthentication(new UsernamePasswordAuthenticationToken(USER, null, List.of()));
    }

    static void signOut() {
        SecurityContextHolder.clearContext();
    }
}
