package io.mateu.baton.controlplane.infra.security;

import io.mateu.baton.commons.security.ServiceToken;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Who may call what on the control plane. There is no gateway in front doing it first.
 *
 * <ul>
 *   <li><b>The console's calls</b> ({@code /mateu/**}, except the files read before anyone has
 *       signed in): a verified OIDC access token carrying the admin role. The console reaches the
 *       model credentials, so being signed in is not enough.</li>
 *   <li><b>{@code /internal/**}</b>: the service token Baton's own services share — except the
 *       EventConductor endpoints, which take a client-credentials token checked by
 *       {@code WorkflowJwtAuthenticationFilter}.</li>
 *   <li><b>{@code /api/**}</b>: what the console's embedded components (the flow editor) read,
 *       with the same token and role as the console's calls.</li>
 *   <li><b>The GitOps webhook</b>: open, and verified by its HMAC signature in the controller.</li>
 *   <li><b>The page, its static files and health</b>: open to read — the page is what signs a
 *       visitor in.</li>
 *   <li><b>Everything else that is not a read</b>: the console's token and role. A new endpoint is
 *       closed until a rule here opens it.</li>
 * </ul>
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    /**
     * Matched the way Spring MVC matches the controllers (on the decoded path): a rule on the text of
     * the address would leave out the other ways of writing that same address.
     */
    private static RequestMatcher path(HttpMethod method, String pattern) {
        var matchers = PathPatternRequestMatcher.withDefaults();
        return method == null ? matchers.matcher(pattern) : matchers.matcher(method, pattern);
    }

    private static RequestMatcher path(String pattern) {
        return path(null, pattern);
    }

    /** The files the page reads at boot, before anyone has signed in. Only to read them. */
    static final RequestMatcher MATEU_FILES = new OrRequestMatcher(
            path(HttpMethod.GET, "/mateu/v3/pwa/**"),
            path(HttpMethod.GET, "/mateu/v3/manifest"),
            path(HttpMethod.GET, "/mateu/v3/bundle"),
            path(HttpMethod.GET, "/mateu/v3/bundle/**"));

    static final RequestMatcher MATEU_CALLS = path("/mateu/**");

    static final RequestMatcher WORKFLOW_ENDPOINTS = new OrRequestMatcher(
            path("/internal/workflow-agents/**"),
            path("/internal/workflow-agent-executions/**"));

    /** What the console's embedded components read with the console's token (the flow editor). */
    static final RequestMatcher CONSOLE_API = path("/api/**");

    static final RequestMatcher INTERNAL = path("/internal/**");

    /** GitHub's calls: each controller verifies the HMAC signature. */
    static final RequestMatcher WEBHOOKS = new OrRequestMatcher(
            path(HttpMethod.POST, "/webhooks/github"),
            path(HttpMethod.POST, "/webhooks/github/autopilot/{account}"));

    @Bean
    ServiceToken serviceToken(@Value("${baton.service-token:}") String value) {
        return new ServiceToken(value);
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http, ServiceToken serviceToken,
                                 @Value("${baton.security.admin-role:baton-admin}") String adminRole,
                                 @Value("${baton.oidc.roles-claim:realm_access.roles}") String rolesClaim)
            throws Exception {
        http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(MATEU_FILES).permitAll()
                        .requestMatchers(MATEU_CALLS, CONSOLE_API).hasAuthority(adminRole)
                        // their own filters answer for these: the service token, the workflow token
                        .requestMatchers(INTERNAL).permitAll()
                        .requestMatchers(WEBHOOKS).permitAll()
                        // the page, its static files and health: open to read
                        .requestMatchers(HttpMethod.GET).permitAll()
                        .requestMatchers(HttpMethod.HEAD).permitAll()
                        .requestMatchers(HttpMethod.OPTIONS).permitAll()
                        .anyRequest().hasAuthority(adminRole))
                .oauth2ResourceServer(oauth -> oauth
                        .bearerTokenResolver(SecurityConfig::bearerToken)
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(new RolesConverter(rolesClaim))))
                .addFilterBefore(new ServiceTokenFilter(serviceToken,
                        request -> INTERNAL.matches(request) && !WORKFLOW_ENDPOINTS.matches(request)),
                        BasicAuthenticationFilter.class)
                // Bearer tokens only: no cookie the browser sends on its own, so no CSRF to forge.
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // 401, not a redirect: the 401 is what makes the Mateu client sign in again.
                .exceptionHandling(e -> e.authenticationEntryPoint(
                        new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)));
        return http.build();
    }

    /** Where Mateu's client keeps the console's access token (a SameSite=Strict cookie). */
    static final String CONSOLE_TOKEN_COOKIE = "__mateu_auth_token";

    private static final org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver HEADER =
            new org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver();

    /**
     * The {@code Authorization: Bearer} header, as everywhere; and for a GET to {@code /api/**} only,
     * the console's own token cookie when there is no header. The components embedded in the console
     * (the flow editor) read with {@code fetch}, which carries the cookie but not the header Mateu's
     * client adds to its own calls. Read-only requests, a SameSite=Strict cookie: nothing another
     * site can make a browser send.
     */
    static String bearerToken(jakarta.servlet.http.HttpServletRequest request) {
        var header = HEADER.resolve(request);
        if (header != null || !"GET".equals(request.getMethod()) || !CONSOLE_API.matches(request)
                || request.getCookies() == null) {
            return header;
        }
        for (var cookie : request.getCookies()) {
            if (CONSOLE_TOKEN_COOKIE.equals(cookie.getName()) && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                return java.net.URLDecoder.decode(cookie.getValue(), java.nio.charset.StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    /** The token's roles, read from the configured claim path, as authorities with no prefix. */
    static final class RolesConverter implements Converter<Jwt, AbstractAuthenticationToken> {

        private final String[] path;

        RolesConverter(String rolesClaim) {
            this.path = rolesClaim.split("\\.");
        }

        @Override
        public AbstractAuthenticationToken convert(Jwt jwt) {
            var name = jwt.getClaimAsString("preferred_username");
            return new JwtAuthenticationToken(jwt, authorities(jwt.getClaims()),
                    name == null ? jwt.getSubject() : name);
        }

        Collection<GrantedAuthority> authorities(Map<String, Object> claims) {
            Object current = claims;
            for (var part : path) {
                if (!(current instanceof Map<?, ?> map)) {
                    return List.of();
                }
                current = map.get(part);
            }
            var authorities = new ArrayList<GrantedAuthority>();
            if (current instanceof Collection<?> roles) {
                roles.forEach(r -> authorities.add(new SimpleGrantedAuthority(String.valueOf(r))));
            } else if (current instanceof String s && !s.isBlank()) {
                for (var r : s.split("[ ,]+")) {
                    authorities.add(new SimpleGrantedAuthority(r));
                }
            }
            return authorities;
        }
    }
}
