package io.mateu.baton.controlplane.infra.security;

import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.net.URI;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/** The rules as they run: the real filter chain, in front of a controller that answers everything. */
class SecurityRulesTest {

    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void start() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.getEnvironment().getSystemProperties().put("baton.service-token", "service-secret");
        context.register(App.class, SecurityConfig.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
    }

    @AfterEach
    void stop() {
        System.clearProperty("baton.service-token");
        context.close();
    }

    @ParameterizedTest
    @CsvSource({
            "GET,/", "GET,/agents/some-page", "GET,/images/logo.svg", "GET,/actuator/health",
            "GET,/mateu/v3/manifest", "GET,/mateu/v3/pwa/icon.png", "GET,/mateu/v3/bundle",
            // verified by their signature, in the controller
            "POST,/webhooks/github", "POST,/webhooks/github/autopilot/main",
            // verified by WorkflowJwtAuthenticationFilter
            "GET,/internal/workflow-agents", "POST,/internal/workflow-agent-executions/resolve"})
    void open_without_a_token(String method, String uri) throws Exception {
        assertThat(status(method, uri, null)).isEqualTo(200);
    }

    @ParameterizedTest
    @CsvSource({
            "POST,/mateu/v3/sync/_no_route", "POST,/mateu/v3/sse/_no_route", "POST,/mateu/v3/upload",
            "POST,/mateu/mcp", "GET,/mateu/v3/download/x",
            "POST,/mateu/v3/manifest", "POST,/mateu/v3/bundle", "POST,/mateu/v3/pwa/x",
            "POST,/", "POST,/anything", "PUT,/anything", "PATCH,/anything", "DELETE,/anything",
            "GET,/api/workflow-agents", "POST,/api/workflow-agents",
            "GET,/%61pi/workflow-agents", "POST,/%6dateu/v3/sync/_no_route", "GET,/%6dateu/v3/download/x"})
    void asks_for_the_admin_role(String method, String uri) throws Exception {
        assertThat(status(method, uri, null)).as("anonymous").isEqualTo(401);
        assertThat(status(method, uri, "user")).as("signed in without the role").isEqualTo(403);
        assertThat(status(method, uri, "admin")).as("with the role").isEqualTo(200);
    }

    @ParameterizedTest
    @CsvSource({"GET,/internal/agents/a/config", "POST,/internal/usage", "GET,/%69nternal/agents/a/config",
            "POST,/%69nternal/usage"})
    void asks_for_the_service_token(String method, String uri) throws Exception {
        assertThat(status(method, uri, null)).as("anonymous").isEqualTo(401);
        assertThat(status(method, uri, "admin")).as("a console token is not a service token").isEqualTo(401);
        assertThat(mvc.perform(request(HttpMethod.valueOf(method), URI.create(uri))
                .header(io.mateu.baton.commons.security.ServiceToken.HEADER, "service-secret"))
                .andReturn().getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void a_wrong_token_is_refused() throws Exception {
        assertThat(status("POST", "/mateu/v3/sync/_no_route", "forged")).isEqualTo(401);
    }

    private int status(String method, String uri, String token) throws Exception {
        var request = request(HttpMethod.valueOf(method), URI.create(uri));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    @Configuration
    @EnableWebMvc
    static class App {

        @Bean
        JwtDecoder jwtDecoder() {
            return token -> switch (token) {
                case "admin" -> jwt(token, List.of("baton-admin"));
                case "user" -> jwt(token, List.of("other"));
                default -> throw new BadJwtException("forged");
            };
        }

        private static Jwt jwt(String token, List<String> roles) {
            return Jwt.withTokenValue(token).header("alg", "none").subject(token)
                    .claim("realm_access", Map.of("roles", roles)).build();
        }

        @RestController
        static class Everything {
            @RequestMapping("/**")
            String answer() {
                return "reached";
            }
        }
    }
}
