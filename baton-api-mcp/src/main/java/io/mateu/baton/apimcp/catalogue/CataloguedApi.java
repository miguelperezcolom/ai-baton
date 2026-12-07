package io.mateu.baton.apimcp.catalogue;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * One catalogued API as this service reads it.
 *
 * <p><b>A restatement of the control plane's shape, not a shared jar</b> — the same decision the
 * agent's {@code AgentConfig} makes, for the same reason: these are two independently deployed
 * services and a shared DTO would couple their release cycles to no benefit. Unknown properties
 * are ignored, so the control plane can add a field without this pod refusing to start.
 *
 * <p>{@code secret} arrives in the clear. It never leaves this process except as whatever header
 * or query parameter the API's own spec says it belongs in, and it is never logged — see
 * {@link #toString()}, which exists solely to make that true of a record.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CataloguedApi(String id, String name, String kind, String baseUrl, String specUrl,
                            String specContent, Auth auth, String secret, List<Tool> tools,
                            String description) {

    /** Without the document pasted in and with the auth the spec declares: the original shape. */
    public CataloguedApi(String id, String name, String kind, String baseUrl, String specUrl,
                         String secret, List<Tool> tools, String description) {
        this(id, name, kind, baseUrl, specUrl, null, null, secret, tools, description);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Tool(String operation, String toolName, String description,
                       List<String> requiredRoles) {
    }

    /**
     * How to authenticate to the API. {@code type} is one of FROM_SPEC, NONE, BEARER, API_KEY,
     * BASIC, OAUTH2_CLIENT_CREDENTIALS, FORWARD_CALLER, TOKEN_EXCHANGE, WS_SECURITY; the secret it needs, when it
     * needs one, is {@link CataloguedApi#secret()}.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Auth(String type, String username, String keyName, String keyIn,
                       String tokenUrl, String clientId, String scope, String audience) {

        public Auth(String type, String username, String keyName, String keyIn,
                    String tokenUrl, String clientId, String scope) {
            this(type, username, keyName, keyIn, tokenUrl, clientId, scope, null);
        }

        public static Auth fromSpec() {
            return new Auth("FROM_SPEC", null, null, null, null, null, null, null);
        }
    }

    public List<Tool> tools() {
        return tools == null ? List.of() : tools;
    }

    public Auth auth() {
        return auth == null || auth.type() == null ? Auth.fromSpec() : auth;
    }

    public boolean isSoap() {
        return "SOAP".equals(kind);
    }

    /** What the document is cached under: its URL, or its content when it was pasted. */
    public String specKey() {
        return specContent != null && !specContent.isBlank()
                ? "sha256:" + sha256(specContent)
                : specUrl;
    }

    private static String sha256(String text) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest
                    .getInstance("SHA-256").digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public boolean hasSecret() {
        return secret != null && !secret.isBlank();
    }

    @Override
    public String toString() {
        return "CataloguedApi[" + id + " " + kind + " " + tools().size() + " tools, credential "
                + (hasSecret() ? "set" : "unset") + "]";
    }
}
