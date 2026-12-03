package io.mateu.baton.agent.identity;

import io.mateu.baton.commons.security.TokenVerifier;
import org.springframework.stereotype.Component;

/**
 * The caller of a request, from its bearer token — verified: signature against the provider's
 * keys, expiry and issuer. A token that does not verify is an anonymous caller.
 *
 * <p>Requests to the chat and A2A endpoints have already been through {@link CallerAuthenticationFilter},
 * which refuses them without a valid token, so here a token is read for what it says (roles,
 * tenant) rather than for whether to let the request in.
 */
@Component
public class JwtIdentityReader {

    private final TokenVerifier verifier;

    public JwtIdentityReader(TokenVerifier verifier) {
        this.verifier = verifier;
    }

    public CallerIdentity read(String authorizationHeader) {
        var caller = verifier.verifyOrAnonymous(authorizationHeader);
        if (caller.isAnonymous()) {
            return CallerIdentity.anonymous();
        }
        return new CallerIdentity(caller.subject(), caller.username(), caller.roles(), caller.tenant());
    }
}
