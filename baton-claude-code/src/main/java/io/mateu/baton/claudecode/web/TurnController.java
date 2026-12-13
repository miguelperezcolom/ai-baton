package io.mateu.baton.claudecode.web;

import io.mateu.baton.claudecode.account.Account;
import io.mateu.baton.claudecode.account.AccountClient;
import io.mateu.baton.claudecode.run.TurnEvent;
import io.mateu.baton.claudecode.run.TurnRunner;
import io.mateu.baton.commons.security.Caller;
import io.mateu.baton.commons.security.TokenVerifier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A turn of an account's Claude Code: {@code POST /accounts/{account}/turns}.
 *
 * <p><b>Who.</b> The caller's own bearer token (the agent runtime forwards the person's), verified
 * here, and the caller must be the account's owner, or a Baton service when the owner allowed it.
 * Without token verification configured every turn is refused (503): this service spends a
 * person's subscription and runs a shell, and there is no anonymous use of either.
 *
 * <p><b>What.</b> {@code {"conversation", "message", "systemPrompt"?}}. With
 * {@code Accept: text/event-stream} the events stream as they come ({@code started}, {@code text},
 * {@code tool}, then one {@code result} or {@code error}); otherwise the answer is one JSON object
 * when the turn ends. A caller that goes away stops the turn.
 */
@RestController
@RequestMapping("/accounts/{accountId}")
@Slf4j
public class TurnController {

    private final AccountClient accounts;
    private final TurnRunner runner;
    private final TokenVerifier tokens;
    private final String serviceAccountPrefix;
    private final String activityAdminRole;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    @org.springframework.beans.factory.annotation.Autowired
    public TurnController(AccountClient accounts, TurnRunner runner, TokenVerifier tokens,
                          @Value("${baton.claude-code.service-account-prefix:service-account-}") String serviceAccountPrefix,
                          @Value("${baton.claude-code.activity-admin-role:baton-activity-admin}") String activityAdminRole) {
        this.accounts = accounts;
        this.runner = runner;
        this.tokens = tokens;
        this.serviceAccountPrefix = serviceAccountPrefix;
        this.activityAdminRole = activityAdminRole;
    }

    public TurnController(AccountClient accounts, TurnRunner runner, TokenVerifier tokens, String serviceAccountPrefix) {
        this(accounts, runner, tokens, serviceAccountPrefix, "baton-activity-admin");
    }

    public record TurnRequest(String conversation, String message, String systemPrompt) {
    }

    /** The whole turn, for a caller that waits. */
    public record TurnResponse(String text, boolean error, String sessionId, TurnEvent.Usage usage,
                               Double costUsd, long durationMs, int numTurns, List<String> tools) {
    }

    public record Problem(String error) {
    }

    @PostMapping(path = "/turns", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Object stream(@PathVariable("accountId") String accountId,
                         @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                         @RequestBody TurnRequest request) {
        var allowed = authorize(accountId, authorization, request);
        if (allowed.problem() != null) {
            return allowed.problem();
        }
        var emitter = new SseEmitter(0L);
        var open = new AtomicBoolean(true);
        Runnable gone = () -> {
            if (open.getAndSet(false)) {
                // The caller left: whatever it was waiting for is no longer wanted.
                runner.cancel(accountId, request.conversation());
            }
        };
        emitter.onCompletion(() -> open.set(false));
        emitter.onTimeout(gone);
        emitter.onError(e -> gone.run());
        executor.submit(() -> {
            try {
                runner.run(allowed.account(), turn(request, allowed.caller()), event -> send(emitter, open, event, gone));
                emitter.complete();
            } catch (TurnRunner.BusyException e) {
                send(emitter, open, new TurnEvent.Failure(e.getMessage()), gone);
                emitter.complete();
            } catch (RuntimeException e) {
                log.error("Claude Code turn failed for account {}", accountId, e);
                send(emitter, open, new TurnEvent.Failure("The turn failed: " + e.getMessage()), gone);
                emitter.complete();
            }
        });
        return emitter;
    }

    @PostMapping(path = "/turns", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> await(@PathVariable("accountId") String accountId,
                                   @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                   @RequestBody TurnRequest request) {
        var allowed = authorize(accountId, authorization, request);
        if (allowed.problem() != null) {
            return allowed.problem();
        }
        var tools = new ArrayList<String>();
        var text = new StringBuilder();
        TurnEvent end;
        try {
            end = runner.run(allowed.account(), turn(request, allowed.caller()), event -> {
                if (event instanceof TurnEvent.Tool tool) {
                    tools.add(tool.summary());
                } else if (event instanceof TurnEvent.Text t) {
                    text.append(t.text());
                }
            });
        } catch (TurnRunner.BusyException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new Problem(e.getMessage()));
        }
        if (end instanceof TurnEvent.Result r) {
            return ResponseEntity.ok(new TurnResponse(r.text().isEmpty() ? text.toString() : r.text(), r.error(),
                    r.sessionId(), r.usage(), r.costUsd(), r.durationMs(), r.numTurns(), tools));
        }
        var message = end instanceof TurnEvent.Failure f ? f.message() : "The turn ended without an answer";
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(new TurnResponse(message, true, null,
                TurnEvent.Usage.none(), null, 0, 0, tools));
    }

    /** Stops the running turn of a conversation. 404 when none is running. */
    @PostMapping("/conversations/{conversation}/cancel")
    public ResponseEntity<?> cancel(@PathVariable("accountId") String accountId,
                                    @PathVariable("conversation") String conversation,
                                    @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var allowed = authorize(accountId, authorization, new TurnRequest(conversation, "", null));
        if (allowed.problem() != null) {
            return allowed.problem();
        }
        return runner.cancel(accountId, conversation)
                ? ResponseEntity.accepted().build()
                : ResponseEntity.status(HttpStatus.NOT_FOUND).body(new Problem("Nothing is running in that conversation."));
    }

    /**
     * @param admin the caller is not the account's owner (nor its service) but an activity
     *              administrator, let in for what administrators may do
     */
    record Allowed(Account account, Caller caller, ResponseEntity<Problem> problem, boolean admin) {

        Allowed(Account account, Caller caller, ResponseEntity<Problem> problem) {
            this(account, caller, problem, false);
        }

        String who() {
            return caller.username() != null ? caller.username() : caller.subject();
        }
    }

    Allowed authorize(String accountId, String authorization, TurnRequest request) {
        if (request == null || request.conversation() == null || request.conversation().isBlank()
                || request.message() == null) {
            var who = authorize(accountId, authorization);
            return who.problem() != null ? who
                    : refuse(HttpStatus.BAD_REQUEST, "A turn needs a conversation and a message.");
        }
        return authorize(accountId, authorization);
    }

    /** The caller, verified, and the account, which must be theirs (or a service's, if allowed). */
    Allowed authorize(String accountId, String authorization) {
        return authorize(accountId, authorization, false);
    }

    /** The activity administrators' role: they see and pause, resume or cancel everyone's tasks. */
    String activityAdminRole() {
        return activityAdminRole;
    }

    /** The caller, verified, with no account: or why not. */
    Allowed identify(String authorization) {
        if (!tokens.configured()) {
            return refuse(HttpStatus.SERVICE_UNAVAILABLE, "baton-claude-code cannot verify tokens "
                    + "(BATON_OIDC_JWKS_URI is not set), so it shows nothing.");
        }
        try {
            return new Allowed(null, tokens.verify(authorization), null);
        } catch (TokenVerifier.InvalidTokenException e) {
            return refuse(HttpStatus.UNAUTHORIZED, "A valid bearer token is required.");
        }
    }

    /**
     * As {@link #authorize(String, String)}; and with {@code adminMay}, an activity administrator
     * who is not the owner is let in too ({@link Allowed#admin()}). Only for what support may do
     * to someone else's tasks: look, pause, resume, cancel; never to run anything in their name.
     */
    Allowed authorize(String accountId, String authorization, boolean adminMay) {
        if (!tokens.configured()) {
            return refuse(HttpStatus.SERVICE_UNAVAILABLE, "baton-claude-code cannot verify tokens "
                    + "(BATON_OIDC_JWKS_URI is not set), so it runs nothing.");
        }
        Caller caller;
        try {
            caller = tokens.verify(authorization);
        } catch (TokenVerifier.InvalidTokenException e) {
            return refuse(HttpStatus.UNAUTHORIZED, "A valid bearer token is required.");
        }
        Account account;
        try {
            account = accounts.get(accountId);
        } catch (AccountClient.AccountUnavailableException e) {
            return refuse(HttpStatus.CONFLICT, e.getMessage());
        }
        var service = caller.username() != null && caller.username().startsWith(serviceAccountPrefix);
        if (!account.mayBeUsedBy(caller.username(), caller.subject(), service)) {
            if (adminMay && !service && caller.hasRole(activityAdminRole)) {
                return new Allowed(account, caller, null, true);
            }
            log.warn("Claude Code account {} refused to {} ({}): not its owner", accountId,
                    caller.username(), caller.subject());
            return refuse(HttpStatus.FORBIDDEN, "This is " + account.owner()
                    + "'s own Claude Code: only they can use it.");
        }
        return new Allowed(account, caller, null);
    }

    static Allowed refuse(HttpStatus status, String message) {
        return new Allowed(null, null, ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new Problem(message)));
    }

    private static TurnRunner.Turn turn(TurnRequest request, Caller caller) {
        return new TurnRunner.Turn(request.conversation(), request.message(), request.systemPrompt(),
                caller.username() != null ? caller.username() : caller.subject());
    }

    private static void send(SseEmitter emitter, AtomicBoolean open, TurnEvent event, Runnable gone) {
        if (!open.get() || event instanceof TurnEvent.Signal || event instanceof TurnEvent.ToolResult) {
            return;
        }
        try {
            emitter.send(SseEmitter.event().name(event.type()).data(event, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            gone.run();
        }
    }
}
