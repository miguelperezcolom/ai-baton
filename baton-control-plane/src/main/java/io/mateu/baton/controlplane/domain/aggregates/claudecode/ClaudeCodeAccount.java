package io.mateu.baton.controlplane.domain.aggregates.claudecode;

import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeAccountId;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeSecret;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeSettings;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Enabled;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Time;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * One person's Claude subscription, run as Claude Code by {@code baton-claude-code}.
 *
 * <p><b>It belongs to a person, and that is the invariant everything else follows.</b> The token
 * is what {@code claude setup-token} gives its owner: it signs in as them and spends their plan.
 * So {@link #owner} is required, and {@link #mayBeUsedBy} is the one rule about who may use it: the
 * owner, and, only if the owner turned it on, a Baton service acting for them. There is no list of
 * users to share it with, on purpose: a personal subscription is not a team's.
 *
 * <p>The two secrets, the OAuth token and an optional GitHub token, arrive already encrypted and can
 * only be replaced, never read back: {@link #update} does not take them, so saving a form that shows
 * them empty cannot blank them.
 */
@NoArgsConstructor
@AllArgsConstructor
@Getter
public class ClaudeCodeAccount {

    ClaudeCodeAccountId id;
    Name name;
    /** The Baton user whose subscription this is: their username, or their subject (sub). */
    String owner;
    String description;
    ClaudeCodeSettings settings;
    /** The long-lived OAuth token from {@code claude setup-token}. */
    ClaudeCodeSecret token;
    /** Optional: lets it clone private repositories and push. */
    ClaudeCodeSecret githubToken;
    Enabled enabled;
    Time created;

    public static ClaudeCodeAccount of(ClaudeCodeAccountId id, Name name, String owner,
                                       String description, ClaudeCodeSettings settings) {
        var account = new ClaudeCodeAccount();
        account.id = id;
        account.name = name;
        account.owner = owner(owner);
        account.description = description;
        account.settings = settings == null ? ClaudeCodeSettings.defaults() : settings;
        // Catalogued before it is usable, like an LLM without its key: the owner pastes the token.
        account.token = ClaudeCodeSecret.none();
        account.githubToken = ClaudeCodeSecret.none();
        account.enabled = Enabled.yes();
        account.created = new Time(LocalDateTime.now());
        return account;
    }

    /** Everything except the secrets, which change on their own. */
    public void update(Name name, String owner, String description, ClaudeCodeSettings settings,
                       Enabled enabled) {
        var checkedOwner = owner(owner);
        this.name = name;
        this.owner = checkedOwner;
        this.description = description;
        this.settings = settings == null ? ClaudeCodeSettings.defaults() : settings;
        this.enabled = enabled;
    }

    /** Replaces the OAuth token with an already-encrypted one. */
    public void replaceToken(ClaudeCodeSecret token) {
        this.token = token == null ? ClaudeCodeSecret.none() : token;
    }

    /** Replaces the GitHub token with an already-encrypted one. */
    public void replaceGithubToken(ClaudeCodeSecret githubToken) {
        this.githubToken = githubToken == null ? ClaudeCodeSecret.none() : githubToken;
    }

    /** Enabled and holding a token: something {@code baton-claude-code} can sign in with. */
    public boolean isUsable() {
        return enabled.value() && token.isSet();
    }

    /**
     * Whether a caller may use this account.
     *
     * @param username the caller's username, as the verified token says ({@code preferred_username})
     * @param subject  the caller's subject ({@code sub})
     * @param service  whether the caller is a Baton service (a client-credentials token) rather than
     *                 a person
     */
    public boolean mayBeUsedBy(String username, String subject, boolean service) {
        if (owner.equals(username) || owner.equals(subject)) {
            return true;
        }
        return service && settings.allowServiceCallers();
    }

    private static String owner(String owner) {
        if (owner == null || owner.isBlank()) {
            throw new IllegalArgumentException("A Claude Code account needs its owner: the Baton "
                    + "user whose subscription it is");
        }
        return owner.trim();
    }
}
