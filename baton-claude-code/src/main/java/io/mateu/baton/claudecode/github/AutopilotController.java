package io.mateu.baton.claudecode.github;

import io.mateu.baton.claudecode.account.AccountClient;
import io.mateu.baton.claudecode.task.TaskQueue;
import io.mateu.baton.commons.security.ServiceToken;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST /internal/github/{account}}: a GitHub event for the account's autopilot, as the control
 * plane's webhook verified it and passed it on. Only with the service token: GitHub never reaches
 * this service directly, and nothing else may make it queue work on someone's subscription.
 */
@RestController
@Slf4j
public class AutopilotController {

    private final Autopilot autopilot;
    private final AccountClient accounts;
    private final ServiceToken serviceToken;
    private final JsonMapper json = JsonMapper.builder().build();

    public AutopilotController(Autopilot autopilot, AccountClient accounts, ServiceToken serviceToken) {
        this.autopilot = autopilot;
        this.accounts = accounts;
        this.serviceToken = serviceToken;
    }

    @PostMapping("/internal/github/{account}")
    public ResponseEntity<String> event(@PathVariable("account") String accountId,
                                        @RequestHeader(value = ServiceToken.HEADER, required = false) String token,
                                        @RequestHeader(value = "X-GitHub-Event", required = false) String event,
                                        @RequestHeader(value = "X-GitHub-Delivery", required = false) String delivery,
                                        @RequestBody(required = false) String body) {
        if (!serviceToken.matches(token)) {
            return ResponseEntity.status(401).body("A valid " + ServiceToken.HEADER + " is required.");
        }
        if (!accountId.matches("[A-Za-z0-9._-]+") || event == null || body == null) {
            return ResponseEntity.badRequest().body("An account, an event and a body are required.");
        }
        try {
            var account = accounts.get(accountId);
            if (!account.github().on()) {
                return ResponseEntity.accepted().body("ignored: the GitHub autopilot of '" + accountId + "' is off");
            }
            var verdict = autopilot.handle(account, event, delivery, json.readTree(body));
            return ResponseEntity.status(verdict.status()).body(verdict.message());
        } catch (AccountClient.AccountUnavailableException e) {
            return ResponseEntity.status(409).body(e.getMessage());
        } catch (TaskQueue.FullException e) {
            return ResponseEntity.status(429).body(e.getMessage());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(409).body(e.getMessage());
        } catch (tools.jackson.core.JacksonException e) {
            return ResponseEntity.badRequest().body("The body is not JSON.");
        }
    }
}
