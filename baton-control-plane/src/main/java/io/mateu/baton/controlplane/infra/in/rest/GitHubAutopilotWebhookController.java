package io.mateu.baton.controlplane.infra.in.rest;

import io.mateu.baton.commons.security.ServiceToken;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;

/**
 * The GitHub autopilot's webhook: {@code POST /webhooks/github/autopilot/{account}}, what a
 * repository looked after by a Claude Code account sends for its issues, comments, pull requests,
 * reviews and pushes.
 *
 * <p><strong>Public, and verified by HMAC.</strong> GitHub signs the body with the secret set on
 * the hook ({@code X-Hub-Signature-256}); it is checked here against
 * {@code BATON_GITHUB_AUTOPILOT_SECRET}, in constant time. Without the secret nothing verifies. A
 * verified event is passed on, as it came, to {@code baton-claude-code}'s
 * {@code /internal/github/{account}} with the service token: that is where the account's settings
 * decide whether it is work (a repository it looks after, an author it follows, a label it knows)
 * and the tasks are queued. The verdict comes back as the answer GitHub records for the delivery.
 */
@RestController
@Slf4j
public class GitHubAutopilotWebhookController {

    @FunctionalInterface
    public interface Exchange {
        HttpResponse<String> send(HttpRequest request) throws Exception;
    }

    private final String secret;
    private final String claudeCodeUrl;
    private final ServiceToken serviceToken;
    private final Exchange exchange;

    @Autowired
    public GitHubAutopilotWebhookController(@Value("${baton.github.autopilot.webhook-secret:}") String secret,
                                            @Value("${baton.claude-code-base-url:http://baton-claude-code:8120}") String claudeCodeUrl,
                                            ServiceToken serviceToken) {
        this(secret, claudeCodeUrl, serviceToken, defaultExchange());
    }

    public GitHubAutopilotWebhookController(String secret, String claudeCodeUrl, ServiceToken serviceToken,
                                            Exchange exchange) {
        this.secret = secret;
        this.claudeCodeUrl = claudeCodeUrl.replaceAll("/+$", "");
        this.serviceToken = serviceToken;
        this.exchange = exchange;
    }

    private static Exchange defaultExchange() {
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        return request -> client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    @PostMapping("/webhooks/github/autopilot/{account}")
    public ResponseEntity<String> event(@PathVariable("account") String account,
                                        @RequestHeader(value = "X-GitHub-Event", required = false) String event,
                                        @RequestHeader(value = "X-GitHub-Delivery", required = false) String delivery,
                                        @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature,
                                        @RequestBody(required = false) byte[] body) {
        var bytes = body == null ? new byte[0] : body;
        if (!verified(signature, bytes)) {
            log.warn("Rejected a GitHub autopilot webhook for {}: signature did not verify.", account);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("bad signature");
        }
        if (!account.matches("[A-Za-z0-9._-]+")) {
            return ResponseEntity.badRequest().body("not an account");
        }
        if ("ping".equals(event)) {
            return ResponseEntity.ok("pong");
        }
        if (event == null || !event.matches("[a-z_]+")) {
            return ResponseEntity.badRequest().body("no X-GitHub-Event");
        }
        try {
            var request = HttpRequest.newBuilder(URI.create(claudeCodeUrl + "/internal/github/" + account))
                    .timeout(Duration.ofSeconds(8))
                    .header("Content-Type", "application/json")
                    .header("X-GitHub-Event", event)
                    .header("X-GitHub-Delivery", delivery == null ? "" : delivery)
                    .header(ServiceToken.HEADER, serviceToken.value() == null ? "" : serviceToken.value())
                    .POST(HttpRequest.BodyPublishers.ofByteArray(bytes)).build();
            var response = exchange.send(request);
            return ResponseEntity.status(response.statusCode()).body(response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("interrupted");
        } catch (Exception e) {
            log.warn("GitHub autopilot event {} for {} could not reach baton-claude-code: {}", delivery, account,
                    e.toString());
            // 502: GitHub shows it as failed and it can be redelivered from the hook's page.
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body("baton-claude-code cannot be reached");
        }
    }

    boolean verified(String signature, byte[] body) {
        if (secret == null || secret.isBlank()) {
            log.warn("Rejected a GitHub autopilot webhook: BATON_GITHUB_AUTOPILOT_SECRET is not set.");
            return false;
        }
        if (signature == null || !signature.startsWith("sha256=")) {
            return false;
        }
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            var expected = "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
            return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                    signature.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            log.warn("Could not verify a GitHub autopilot webhook signature: {}", e.toString());
            return false;
        }
    }
}
