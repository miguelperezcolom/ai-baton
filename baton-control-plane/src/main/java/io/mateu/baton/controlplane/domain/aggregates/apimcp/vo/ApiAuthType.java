package io.mateu.baton.controlplane.domain.aggregates.apimcp.vo;

/**
 * How Baton authenticates to an API when an agent calls one of its tools.
 *
 * <p>The secret each one needs (a token, a key, a password, a client secret) is the API's stored
 * credential, encrypted and never shown. Everything else is plain configuration.
 */
public enum ApiAuthType {
    /** For REST, what the OpenAPI document's first security scheme says; Bearer when it says nothing. */
    FROM_SPEC,
    /** No credential is sent. */
    NONE,
    /** {@code Authorization: Bearer <secret>}. */
    BEARER,
    /** The secret as a key, in the header, query parameter or cookie named by keyName. */
    API_KEY,
    /** {@code Authorization: Basic base64(username:secret)}. */
    BASIC,
    /** A token from tokenUrl with the client credentials grant (clientId + secret), cached until it expires. */
    OAUTH2_CLIENT_CREDENTIALS,
    /** The bearer token of the person (or agent) calling the tool, passed through as it came. */
    FORWARD_CALLER,
    /**
     * The caller's token exchanged (RFC 8693) at tokenUrl, as client clientId + secret, for one
     * meant for audience only: the API sees the same person, and the token works nowhere else.
     */
    TOKEN_EXCHANGE,
    /** SOAP only: a WS-Security UsernameToken (username + secret) in the SOAP header. */
    WS_SECURITY
}
