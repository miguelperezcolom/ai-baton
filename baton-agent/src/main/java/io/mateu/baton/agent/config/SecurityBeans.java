package io.mateu.baton.agent.config;

import io.mateu.baton.commons.security.ServiceToken;
import io.mateu.baton.commons.security.TokenVerifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The verifier for callers' tokens and the service token presented to the control plane. */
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
