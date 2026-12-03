package io.mateu.baton.controlplane.infra.security;

import io.mateu.baton.commons.security.ServiceToken;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Refuses a request to an internal endpoint that does not present the service token. These
 * endpoints hand a running agent its configuration — model API keys in the clear included — so
 * they are closed whenever the token is missing, wrong, or not configured at all.
 */
final class ServiceTokenFilter extends OncePerRequestFilter {

    private final ServiceToken token;
    private final RequestMatcher guarded;

    ServiceTokenFilter(ServiceToken token, RequestMatcher guarded) {
        this.token = token;
        this.guarded = guarded;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !guarded.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!token.matches(request.getHeader(ServiceToken.HEADER))) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("text/plain");
            response.getWriter().write(token.configured()
                    ? "A valid " + ServiceToken.HEADER + " is required."
                    : "BATON_SERVICE_TOKEN is not configured on the control plane: internal endpoints are closed.");
            return;
        }
        chain.doFilter(request, response);
    }
}
