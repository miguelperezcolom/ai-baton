package io.mateu.baton.controlplane.infra.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * A Claude Code account as a row. {@code token} and {@code githubToken} hold ciphertext only;
 * {@code settingsJson} is the non-secret configuration, replaced whole on every save.
 */
@Entity
@Table(name = "claude_code_account")
@Getter
@Setter
@NoArgsConstructor
@ToString
public class ClaudeCodeAccountEntity {

    @Id
    String id;

    @Column(nullable = false)
    String name;

    @Column(nullable = false)
    String owner;

    @Column(length = 2048)
    String description;

    @Column(columnDefinition = "text")
    String settingsJson;

    @Column(columnDefinition = "text")
    String token;

    @Column(columnDefinition = "text")
    String githubToken;

    boolean enabled;

    LocalDateTime created;
}
