package io.mateu.baton.controlplane.infra.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * The row behind an {@code Llm}.
 *
 * <p>{@code credential} holds base64 of IV+ciphertext and never plaintext — see
 * {@code AesGcmSecretCipher}. It is deliberately excluded from {@code toString}: Lombok's
 * generated one is how a secret ends up in a log line nobody meant to write.
 */
@Entity
@Table(name = "llm")
@Getter
@Setter
@NoArgsConstructor
public class LlmEntity {

    @Id
    String id;
    @Column(nullable = false)
    String name;
    @Column(nullable = false)
    String provider;
    @Column(nullable = false)
    String model;
    String baseUrl;
    Double temperature;
    Integer maxTokens;
    @Column(length = 4096)
    String credential;
    boolean enabled;
    LocalDateTime created;
    /** {@code WORKLOAD_IDENTITY}, or null for the API key. */
    String auth;
    String wifOrganizationId;
    String wifFederationRuleId;
    String wifServiceAccountId;
    String wifWorkspaceId;
    @Column(length = 1024)
    String wifIdentityTokenFile;

    static final String WORKLOAD_IDENTITY = "WORKLOAD_IDENTITY";

    /** The entry's workload identity, or null when it pays with its API key. */
    io.mateu.baton.controlplane.domain.aggregates.llm.vo.WorkloadIdentity workloadIdentity() {
        return WORKLOAD_IDENTITY.equals(auth)
                ? new io.mateu.baton.controlplane.domain.aggregates.llm.vo.WorkloadIdentity(
                        wifOrganizationId, wifFederationRuleId, wifServiceAccountId, wifWorkspaceId,
                        wifIdentityTokenFile)
                : null;
    }

    void workloadIdentity(io.mateu.baton.controlplane.domain.aggregates.llm.vo.WorkloadIdentity wif) {
        // The fields are kept when switching back to the key, like the key is kept while the
        // entry uses workload identity: flipping the choice twice loses nothing.
        auth = wif == null ? null : WORKLOAD_IDENTITY;
        if (wif != null) {
            wifOrganizationId = wif.organizationId();
            wifFederationRuleId = wif.federationRuleId();
            wifServiceAccountId = wif.serviceAccountId();
            wifWorkspaceId = wif.workspaceId();
            wifIdentityTokenFile = wif.identityTokenFile();
        }
    }

    @Override
    public String toString() {
        return "LlmEntity[" + id + " " + provider + "/" + model
                + (WORKLOAD_IDENTITY.equals(auth) ? " workload-identity"
                        : credential != null && !credential.isBlank() ? " credential=set" : " credential=unset") + "]";
    }
}
