package io.mateu.baton.agent.config;

import com.anthropic.backends.AnthropicBackend;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.AnthropicClientAsync;
import com.anthropic.client.AnthropicClientAsyncImpl;
import com.anthropic.client.AnthropicClientImpl;
import com.anthropic.config.AuthenticationConfig;
import com.anthropic.config.AuthenticationType;
import com.anthropic.config.IdentityTokenConfig;
import com.anthropic.config.InMemoryProfileConfigProvider;
import com.anthropic.config.ProfileConfig;
import com.anthropic.core.ClientOptions;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.ai.anthropic.http.okhttp.SpringAiAnthropicHttpClient;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/**
 * Anthropic clients that pay with the agent's own platform identity instead of an API key.
 *
 * <p>Spring AI builds its Anthropic clients from an API key, so an entry with workload identity is
 * handed clients built here instead — assembled the way Spring AI assembles its own (its HTTP
 * client, so the HTTP spans and {@code traceparent} stay), only with a backend that carries a
 * federation profile rather than a key. The SDK then exchanges the token file's JWT at Anthropic's
 * {@code /v1/oauth/token} under the entry's federation rule, caches the access token it gets and
 * refreshes it before it expires; the token file is re-read on each exchange, which is what a
 * Kubernetes projected token needs, since the kubelet rotates it in place.
 *
 * <p>The profile is per entry, not the process's {@code ANTHROPIC_*} variables: two catalogue
 * entries can federate under different rules or workspaces from the same pod.
 */
final class AnthropicWorkloadIdentityClients {

    /** Where the token is read when the entry names no file. Mount the projected token there. */
    static final String DEFAULT_TOKEN_FILE = "/var/run/secrets/anthropic/token";

    private static final String USER_AGENT = "baton-agent";
    private static final int MAX_RETRIES = 2;

    record Clients(AnthropicClient sync, AnthropicClientAsync async) {
    }

    private AnthropicWorkloadIdentityClients() {
    }

    /**
     * @throws ChatClientRegistry.UnsupportedProviderException when the entry cannot work as it is:
     *         the SDK would otherwise send the request with no credential at all and the answer
     *         would be a bare 401 that names nothing.
     */
    static Clients build(AgentConfig.Llm llm, Duration timeout, ObservationRegistry observationRegistry) {
        var wif = llm.workloadIdentity();
        if (isBlank(wif.organizationId()) || isBlank(wif.federationRuleId())) {
            throw new ChatClientRegistry.UnsupportedProviderException("Agent's LLM '" + llm.name()
                    + "' uses workload identity but names no "
                    + (isBlank(wif.organizationId()) ? "organization" : "federation rule") + ".");
        }
        var tokenFile = tokenFile(wif);
        if (!Files.isReadable(Path.of(tokenFile))) {
            throw new ChatClientRegistry.UnsupportedProviderException("Agent's LLM '" + llm.name()
                    + "' uses workload identity, and its token file " + tokenFile + " cannot be read "
                    + "by this agent. Mount the platform's token there (in Kubernetes, a projected "
                    + "service account token with the audience the federation rule expects) or name the "
                    + "file in the entry.");
        }
        var profile = ProfileConfig.builder()
                // The token endpoint is the profile's base URL, not the backend's: without this an
                // entry pointed at a gateway would exchange its token at api.anthropic.com and then
                // call the gateway with it.
                .baseUrl(blankToNull(llm.baseUrl()))
                .organizationId(wif.organizationId())
                .workspaceId(blankToNull(wif.workspaceId()))
                .authentication(AuthenticationConfig.builder()
                        .type(AuthenticationType.OIDC_FEDERATION)
                        .federationRuleId(wif.federationRuleId())
                        .serviceAccountId(blankToNull(wif.serviceAccountId()))
                        .identityToken(IdentityTokenConfig.builder().source("file").path(tokenFile).build())
                        .build())
                .build();
        return new Clients(
                new AnthropicClientImpl(options(profile, llm.baseUrl(), timeout, observationRegistry)),
                new AnthropicClientAsyncImpl(options(profile, llm.baseUrl(), timeout, observationRegistry)));
    }

    static String tokenFile(AgentConfig.WorkloadIdentity wif) {
        return isBlank(wif.identityTokenFile()) ? DEFAULT_TOKEN_FILE : wif.identityTokenFile();
    }

    /**
     * One backend per client, as Spring AI does: {@code applyCredentials} binds the token cache to
     * the HTTP client it is given, so the backend and that client have to stay a pair.
     */
    private static ClientOptions options(ProfileConfig profile, String baseUrl, Duration timeout,
                                         ObservationRegistry observationRegistry) {
        var backendBuilder = AnthropicBackend.builder()
                .configurationProvider(InMemoryProfileConfigProvider.of(profile));
        if (!isBlank(baseUrl)) {
            backendBuilder.baseUrl(baseUrl);
        }
        var backend = backendBuilder.build();
        var options = ClientOptions.builder()
                .timeout(timeout)
                .maxRetries(MAX_RETRIES)
                .putHeader("User-Agent", USER_AGENT);
        var http = SpringAiAnthropicHttpClient.builder()
                .backend(backend)
                .timeout(timeout)
                .observationRegistry(observationRegistry)
                .build();
        backend.applyCredentials(http, options);
        if (!isBlank(baseUrl)) {
            // Since anthropic-java 3.x the token exchange goes to the client options' base URL,
            // not the profile's: without this a gateway entry would exchange at api.anthropic.com.
            options.baseUrl(baseUrl);
        }
        return options.httpClient(http).build();
    }

    private static String blankToNull(String s) {
        return isBlank(s) ? null : s;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
