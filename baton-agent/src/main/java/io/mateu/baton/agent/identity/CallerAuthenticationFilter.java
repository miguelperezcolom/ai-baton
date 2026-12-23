package io.mateu.baton.agent.identity;

import io.mateu.baton.commons.security.TokenVerifier;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ServletRequestPathUtils;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import java.io.IOException;

/**
 * Lets a request into the chat ({@code /ai/api/**}) and A2A ({@code /a2a/**}) endpoints only with
 * a verified OIDC access token, and — when {@code baton.security.user-role} names one — that role.
 *
 * <p>An agent acts as the person who asked: their token travels to its MCP servers and peer
 * agents, and their identity decides routes and budgets. Accepting a token without checking its
 * signature would let anyone be anyone. The Agent Card ({@code /.well-known/...}) stays public,
 * as A2A expects.
 */
@Component
@Profile("!workflow")
public class CallerAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(CallerAuthenticationFilter.class);

    private static final PathPattern CHAT_API = PathPatternParser.defaultInstance.parse("/ai/api/**");
    private static final PathPattern A2A = PathPatternParser.defaultInstance.parse("/a2a/**");
    /** An agent's public card: what A2A clients read before they have a token. */
    private static final PathPattern CARD =
            PathPatternParser.defaultInstance.parse("/a2a/{agentId}/.well-known/{*file}");

    private final TokenVerifier verifier;
    private final String userRole;

    public CallerAuthenticationFilter(TokenVerifier verifier,
                                      @Value("${baton.security.user-role:}") String userRole) {
        this.verifier = verifier;
        this.userRole = userRole == null ? "" : userRole.trim();
        if (!verifier.configured()) {
            log.error("BATON_OIDC_JWKS_URI is not set: every chat and A2A request will be refused.");
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // Matched as the controllers are, on the decoded path, not on the text of the address.
        var path = ServletRequestPathUtils.parse(request).pathWithinApplication();
        if (CARD.matches(path)) {
            return true;
        }
        return !A2A.matches(path) && !CHAT_API.matches(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            var caller = verifier.verify(request.getHeader("Authorization"));
            if (!userRole.isEmpty() && !caller.hasRole(userRole)) {
                refuse(response, HttpServletResponse.SC_FORBIDDEN, "The role " + userRole + " is required.");
                return;
            }
        } catch (TokenVerifier.InvalidTokenException e) {
            log.debug("Refused {}: {}", request.getRequestURI(), e.getMessage());
            refuse(response, HttpServletResponse.SC_UNAUTHORIZED, "Sign in to talk to an agent.");
            return;
        }
        chain.doFilter(request, response);
    }

    private static void refuse(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        if (status == HttpServletResponse.SC_UNAUTHORIZED) {
            response.setHeader("WWW-Authenticate", "Bearer");
        }
        response.setContentType("application/json");
        response.getWriter().write("{\"error\":\"" + message.replace("\"", "'") + "\"}");
    }
}
