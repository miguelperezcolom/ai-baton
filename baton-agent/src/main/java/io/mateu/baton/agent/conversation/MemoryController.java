package io.mateu.baton.agent.conversation;

import io.mateu.baton.agent.identity.JwtIdentityReader;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * What an agent keeps about the caller across their conversations (its user-scoped state):
 * {@code GET} shows it, {@code DELETE} forgets it. The caller's own only.
 */
@RestController
@RequestMapping("/ai/api/agents/{agentId}/memory")
@Profile("!workflow")
public class MemoryController {

    private final AgentStates states;
    private final JwtIdentityReader identities;

    public MemoryController(AgentStates states, JwtIdentityReader identities) {
        this.states = states;
        this.identities = identities;
    }

    public record Memory(String agentId, Map<String, Object> values) {
    }

    @GetMapping
    public ResponseEntity<?> get(@RequestHeader(value = "Authorization", required = false) String authorization,
                                 @PathVariable("agentId") String agentId) {
        var caller = identities.read(authorization);
        if (caller.userId() == null) {
            return unauthorized();
        }
        return ResponseEntity.ok(new Memory(agentId, states.memory(caller.userId(), agentId)));
    }

    @DeleteMapping
    public ResponseEntity<?> forget(@RequestHeader(value = "Authorization", required = false) String authorization,
                                    @PathVariable("agentId") String agentId) {
        var caller = identities.read(authorization);
        if (caller.userId() == null) {
            return unauthorized();
        }
        states.forget(caller.userId(), agentId);
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("error", "Your own token is needed: what an agent keeps about you is yours alone."));
    }
}
