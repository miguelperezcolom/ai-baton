package io.mateu.baton.controlplane.infra.out.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.mateu.baton.controlplane.application.out.repository.ClaudeCodeAccountRepository;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.ClaudeCodeAccount;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeAccountId;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodePermissionMode;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeSecret;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeSettings;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Enabled;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Time;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
@Slf4j
public class ClaudeCodeAccountDBRepository implements ClaudeCodeAccountRepository {

    private static final ObjectMapper JSON = new ObjectMapper();

    final ClaudeCodeAccountEntityRepository entities;

    @Override
    public ClaudeCodeAccount save(ClaudeCodeAccount account) {
        var e = entities.findById(account.getId().value()).orElseGet(ClaudeCodeAccountEntity::new);
        e.setId(account.getId().value());
        e.setName(account.getName().value());
        e.setOwner(account.getOwner());
        e.setDescription(account.getDescription());
        e.setSettingsJson(writeSettings(account.getSettings()));
        e.setToken(account.getToken().cipherText());
        e.setGithubToken(account.getGithubToken().cipherText());
        e.setEnabled(account.getEnabled().value());
        e.setCreated(account.getCreated().value());
        entities.save(e);
        return account;
    }

    @Override
    public Optional<ClaudeCodeAccount> findById(ClaudeCodeAccountId id) {
        return entities.findById(id.value()).map(ClaudeCodeAccountDBRepository::toDomain);
    }

    @Override
    public List<ClaudeCodeAccount> findAll() {
        return entities.findAll().stream().map(ClaudeCodeAccountDBRepository::toDomain).toList();
    }

    @Override
    public void deleteAllById(List<ClaudeCodeAccountId> ids) {
        entities.deleteAllById(ids.stream().map(ClaudeCodeAccountId::value).toList());
    }

    @Override
    public boolean existsById(ClaudeCodeAccountId id) {
        return entities.existsById(id.value());
    }

    static ClaudeCodeAccount toDomain(ClaudeCodeAccountEntity e) {
        return new ClaudeCodeAccount(
                new ClaudeCodeAccountId(e.getId()),
                new Name(e.getName()),
                e.getOwner(),
                e.getDescription(),
                readSettings(e.getSettingsJson(), e.getId()),
                new ClaudeCodeSecret(e.getToken()),
                new ClaudeCodeSecret(e.getGithubToken()),
                new Enabled(e.isEnabled()),
                new Time(e.getCreated()));
    }

    private static String writeSettings(ClaudeCodeSettings settings) {
        try {
            return JSON.writeValueAsString(settings);
        } catch (Exception ex) {
            throw new IllegalStateException("Could not store the Claude Code settings", ex);
        }
    }

    /**
     * An unreadable row falls back to read-only planning rather than to the defaults: an account
     * whose settings are lost should do less than it was told, never more.
     */
    static ClaudeCodeSettings readSettings(String json, String id) {
        if (json == null || json.isBlank()) {
            return ClaudeCodeSettings.defaults();
        }
        try {
            return JSON.readValue(json, ClaudeCodeSettings.class);
        } catch (Exception ex) {
            log.error("The settings of Claude Code account {} could not be read: it will only plan "
                    + "until they are saved again", id, ex);
            return new ClaudeCodeSettings(List.of(), null, ClaudeCodePermissionMode.PLAN, List.of(),
                    List.of(), null, ClaudeCodeSettings.DEFAULT_TIMEOUT_MINUTES, null, false);
        }
    }
}
