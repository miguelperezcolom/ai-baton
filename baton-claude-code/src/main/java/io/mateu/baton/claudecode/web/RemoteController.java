package io.mateu.baton.claudecode.web;

import io.mateu.baton.claudecode.run.RemoteControl;
import io.mateu.baton.claudecode.run.TurnRunner;
import io.mateu.baton.claudecode.run.Workspace;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

/**
 * Remote Control, the claude.ai sign-in it needs, and the account's plugins and skills:
 * {@code /accounts/{account}/...}. Only the account's owner, with their own token: a service
 * account never signs in for a person nor opens their sessions, whatever the account allows.
 *
 * <ul>
 *   <li>{@code POST /login} starts the sign-in and answers {@code {"url"}} to open;</li>
 *   <li>{@code POST /login} {@code {"code"}} finishes it with the code claude.ai shows;</li>
 *   <li>{@code POST /logout} signs out (and stops Remote Control);</li>
 *   <li>{@code GET /remote} is Remote Control's state and session address;</li>
 *   <li>{@code POST /remote/start}, {@code POST /remote/stop};</li>
 *   <li>{@code POST /extensions} installs the account's plugins and skills now and answers the
 *       steps that failed (they are also applied before every turn).</li>
 * </ul>
 */
@RestController
@RequestMapping("/accounts/{accountId}")
@Slf4j
public class RemoteController {

    private final TurnController turns;
    private final RemoteControl remote;
    private final TurnRunner runner;
    private final Path workspaces;

    public RemoteController(TurnController turns, RemoteControl remote, TurnRunner runner,
                            @Value("${baton.claude-code.workspaces:/workspaces}") String workspaces) {
        this.turns = turns;
        this.remote = remote;
        this.runner = runner;
        this.workspaces = Path.of(workspaces);
    }

    public record LoginRequest(String code) {
    }

    public record LoginView(String url, String message, boolean signedIn) {
    }

    public record RemoteView(boolean allowed, boolean signedIn, String state, String url, Instant since,
                             String lastOutput) {

        static RemoteView of(RemoteControl.Status s) {
            return new RemoteView(s.allowed(), s.signedIn(), s.state().name(), s.url(), s.since(), s.lastOutput());
        }
    }

    public record ExtensionsView(List<String> problems) {
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@PathVariable("accountId") String accountId,
                                   @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                   @RequestBody(required = false) LoginRequest request) {
        var allowed = owner(accountId, authorization);
        if (allowed.problem() != null) {
            return allowed.problem();
        }
        try {
            if (request != null && request.code() != null && !request.code().isBlank()) {
                return ResponseEntity.ok(new LoginView(null, remote.finishLogin(allowed.account(), request.code()), true));
            }
            var url = remote.login(allowed.account());
            return ResponseEntity.ok(new LoginView(url, "Open the address, sign in with the Claude account "
                    + "to use, and send the code it shows.", false));
        } catch (IllegalStateException e) {
            return TurnController.refuse(HttpStatus.CONFLICT, e.getMessage()).problem();
        } catch (Exception e) {
            log.warn("Claude Code account {}: sign-in failed", accountId, e);
            return TurnController.refuse(HttpStatus.INTERNAL_SERVER_ERROR, "The sign-in failed: " + e.getMessage())
                    .problem();
        }
    }

    @PostMapping("/logout")
    public ResponseEntity<?> logout(@PathVariable("accountId") String accountId,
                                    @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var allowed = owner(accountId, authorization);
        if (allowed.problem() != null) {
            return allowed.problem();
        }
        remote.logout(allowed.account());
        return ResponseEntity.ok(RemoteView.of(remote.status(allowed.account())));
    }

    @GetMapping("/remote")
    public ResponseEntity<?> status(@PathVariable("accountId") String accountId,
                                    @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var allowed = owner(accountId, authorization);
        if (allowed.problem() != null) {
            return allowed.problem();
        }
        return ResponseEntity.ok(RemoteView.of(remote.status(allowed.account())));
    }

    @PostMapping("/remote/start")
    public ResponseEntity<?> start(@PathVariable("accountId") String accountId,
                                   @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var allowed = owner(accountId, authorization);
        if (allowed.problem() != null) {
            return allowed.problem();
        }
        try {
            return ResponseEntity.accepted().body(RemoteView.of(remote.start(allowed.account())));
        } catch (IllegalStateException e) {
            return TurnController.refuse(HttpStatus.CONFLICT, e.getMessage()).problem();
        } catch (Exception e) {
            log.warn("Claude Code account {}: Remote Control not started", accountId, e);
            return TurnController.refuse(HttpStatus.INTERNAL_SERVER_ERROR,
                    "Remote Control did not start: " + e.getMessage()).problem();
        }
    }

    @PostMapping("/remote/stop")
    public ResponseEntity<?> stop(@PathVariable("accountId") String accountId,
                                  @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var allowed = owner(accountId, authorization);
        if (allowed.problem() != null) {
            return allowed.problem();
        }
        remote.stop(accountId);
        return ResponseEntity.ok(RemoteView.of(remote.status(allowed.account())));
    }

    @PostMapping("/extensions")
    public ResponseEntity<?> extensions(@PathVariable("accountId") String accountId,
                                        @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var allowed = owner(accountId, authorization);
        if (allowed.problem() != null) {
            return allowed.problem();
        }
        try {
            return ResponseEntity.ok(new ExtensionsView(
                    runner.prepare(allowed.account(), new Workspace(workspaces, accountId))));
        } catch (Exception e) {
            log.warn("Claude Code account {}: plugins and skills not applied", accountId, e);
            return TurnController.refuse(HttpStatus.INTERNAL_SERVER_ERROR,
                    "Plugins and skills not applied: " + e.getMessage()).problem();
        }
    }

    /** As for a turn, and then the owner in person: never a service account. */
    private TurnController.Allowed owner(String accountId, String authorization) {
        var allowed = turns.authorize(accountId, authorization);
        if (allowed.problem() != null) {
            return allowed;
        }
        var caller = allowed.caller();
        if (!allowed.account().mayBeUsedBy(caller.username(), caller.subject(), false)) {
            return TurnController.refuse(HttpStatus.FORBIDDEN, "Only " + allowed.account().owner()
                    + " can sign in and open Remote Control for this account.");
        }
        return allowed;
    }
}
