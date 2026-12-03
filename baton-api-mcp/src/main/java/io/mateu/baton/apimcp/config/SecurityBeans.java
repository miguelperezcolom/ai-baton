package io.mateu.baton.apimcp.config;

import io.mateu.baton.commons.security.ServiceToken;
import io.mateu.baton.commons.security.TokenVerifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The service token this pod presents to the control plane, and the verifier for the callers'
 * tokens that a role-restricted tool checks.
 */
@Configuration
public class SecurityBeans {

    @Bean
    ServiceToken serviceToken(@Value("${baton.service-token:}") String value) {
        return new ServiceToken(value);
    }

    @Bean
    TokenVerifier tokenVerifier(@Value("${baton.oidc.issuer:}") String issuer,
                                @Value("${baton.oidc.jwks-uri:}") String jwksUri,
                                @Value("${baton.oidc.audience:}") String audience,
                                @Value("${baton.oidc.roles-claim:realm_access.roles}") String rolesClaim,
                                @Value("${baton.oidc.tenant-claim:tenant}") String tenantClaim) {
        return new TokenVerifier(new TokenVerifier.Settings(issuer, jwksUri, audience, rolesClaim, tenantClaim));
    }
}
