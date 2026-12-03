package io.mateu.baton.controlplane.infra.security;

import io.mateu.baton.commons.security.ServiceToken;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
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
 *   <li><b>The GitOps webhook</b>: open, and verified by its HMAC signature in the controller.</li>
 *   <li><b>The page, its static files and health</b>: open — the page is what signs a visitor in.</li>
 * </ul>
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    /** Mateu's calls, but not the files it reads at boot, before anyone has signed in. */
    static final RequestMatcher MATEU_CALLS = request -> {
        var uri = request.getRequestURI();
        return uri.startsWith("/mateu/")
                && !uri.startsWith("/mateu/v3/pwa/")
                && !uri.equals("/mateu/v3/manifest")
                && !uri.startsWith("/mateu/v3/bundle");
    };

    static final RequestMatcher WORKFLOW_ENDPOINTS = request -> {
        var uri = request.getRequestURI();
        return uri.startsWith("/internal/workflow-agents")
                || uri.startsWith("/internal/workflow-agent-executions");
    };

    static final RequestMatcher INTERNAL = request -> request.getRequestURI().startsWith("/internal/");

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
                        .requestMatchers(MATEU_CALLS).hasAuthority(adminRole)
                        .anyRequest().permitAll())
                .oauth2ResourceServer(oauth -> oauth
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(new RolesConverter(rolesClaim))))
                .addFilterBefore(new ServiceTokenFilter(serviceToken,
                        request -> INTERNAL.matches(request) && !WORKFLOW_ENDPOINTS.matches(request)),
                        BasicAuthenticationFilter.class)
                // Bearer tokens only: no cookie the browser sends on its own, so no CSRF to forge.
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // 401, not a redirect: the 401 is what makes the Mateu client sign in again.
                .exceptionHandling(e -> e.defaultAuthenticationEntryPointFor(
                        new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED), MATEU_CALLS));
        return http.build();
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
