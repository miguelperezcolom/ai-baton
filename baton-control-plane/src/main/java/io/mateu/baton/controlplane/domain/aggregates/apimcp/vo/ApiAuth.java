package io.mateu.baton.controlplane.domain.aggregates.apimcp.vo;

/**
 * The non-secret half of how Baton authenticates to an API. The secret is the API's
 * {@link ApiCredential}.
 *
 * @param type     how
 * @param username BASIC and WS_SECURITY
 * @param keyName  API_KEY: the header, query parameter or cookie name
 * @param keyIn    API_KEY: where it goes (HEADER when not said)
 * @param tokenUrl OAUTH2_CLIENT_CREDENTIALS: the token endpoint
 * @param clientId OAUTH2_CLIENT_CREDENTIALS
 * @param scope    OAUTH2_CLIENT_CREDENTIALS, optional
 */
public record ApiAuth(ApiAuthType type, String username, String keyName, ApiKeyLocation keyIn,
                      String tokenUrl, String clientId, String scope) {

    public ApiAuth {
        type = type == null ? ApiAuthType.FROM_SPEC : type;
        username = blankToNull(username);
        keyName = blankToNull(keyName);
        tokenUrl = blankToNull(tokenUrl);
        clientId = blankToNull(clientId);
        scope = blankToNull(scope);
        switch (type) {
            case BASIC, WS_SECURITY -> require(username, "a username", type);
            case API_KEY -> {
                require(keyName, "the key's name (the header, query parameter or cookie)", type);
                keyIn = keyIn == null ? ApiKeyLocation.HEADER : keyIn;
            }
            case OAUTH2_CLIENT_CREDENTIALS -> {
                require(tokenUrl, "a token URL", type);
                new io.mateu.baton.controlplane.domain.aggregates.shared.vo.Endpoint(tokenUrl);
                require(clientId, "a client id", type);
            }
            default -> { }
        }
    }

    public static ApiAuth fromSpec() {
        return new ApiAuth(ApiAuthType.FROM_SPEC, null, null, null, null, null, null);
    }

    /** Whether this way of authenticating uses the stored secret at all. */
    public boolean usesSecret() {
        return switch (type) {
            case NONE, FORWARD_CALLER -> false;
            default -> true;
        };
    }

    private static void require(String value, String what, ApiAuthType type) {
        if (value == null) {
            throw new IllegalArgumentException(type + " authentication needs " + what);
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
