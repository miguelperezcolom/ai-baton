package io.mateu.baton.controlplane.domain.aggregates.llm.vo;

/**
 * How an Anthropic model is paid for without an API key: Anthropic's workload identity federation.
 *
 * <p>The agent proves who it is with a JWT its platform already gives it — a Kubernetes projected
 * service-account token, a GitHub Actions OIDC token, a cloud identity — and Anthropic exchanges
 * it, under a federation rule, for a short-lived access token. Nothing here is a secret: the
 * organization, the rule, the service account and the workspace are identifiers, and the token
 * itself never reaches the control plane. It stays in a file on the agent's own filesystem, which
 * is exactly where its platform rotates it.
 *
 * @param organizationId    the Anthropic organization the rule belongs to. Required.
 * @param federationRuleId  the rule ({@code fdrl_...}) that accepts this workload's tokens. Required.
 * @param serviceAccountId  optional: the rule decides the account; a value set here must be it.
 * @param workspaceId       required when the rule covers more than one workspace, optional otherwise.
 * @param identityTokenFile where the agent reads the JWT. Blank means the agent's default.
 */
public record WorkloadIdentity(String organizationId, String federationRuleId,
                               String serviceAccountId, String workspaceId,
                               String identityTokenFile) {

    public WorkloadIdentity {
        organizationId = trimToNull(organizationId);
        federationRuleId = trimToNull(federationRuleId);
        serviceAccountId = trimToNull(serviceAccountId);
        workspaceId = trimToNull(workspaceId);
        identityTokenFile = trimToNull(identityTokenFile);
    }

    /** The two identifiers the token exchange cannot be attempted without. */
    public boolean isComplete() {
        return organizationId != null && federationRuleId != null;
    }

    private static String trimToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
