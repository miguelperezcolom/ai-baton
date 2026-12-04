package io.mateu.baton.apimcp.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.mateu.baton.commons.security.Caller;
import io.mateu.baton.commons.security.TokenVerifier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Every exposed tool, callable by a program: {@code POST /ops/{api}/{tool}} with the arguments as
 * a JSON object, the same arguments the MCP tool takes.
 *
 * <p>This is how a workflow calls a catalogued operation without a model in between (an
 * EventConductor {@code HTTP_CALL} step through a connection named {@code baton}). Baton puts the
 * API's credential on the wire, exactly as for the MCP tool, so a flow never holds a secret.
 *
 * <p><b>Who may call.</b> A verified token with the gateway role ({@code flow-runner} by default),
 * and, for a tool restricted to roles, one of those too. With no way to verify a token the gateway
 * answers 503 for everything: it fails closed, like a role-restricted MCP tool.
 *
 * <p><b>What it answers.</b> The API's own status, so the caller's retry policy (retry a 5xx, not a
 * 4xx) works as if it had called the API itself, and a body
 * {@code {"ok": true|false, "status": 200, "body": <the API's JSON, or its text>}}. When no answer
 * came (a timeout, a refused connection, a credential that could not be obtained) the status is
 * 502 and the body carries {@code "status": 0} and an {@code "error"}.
 *
 * <p>An {@code Idempotency-Key} header is passed on to the API (REST and SOAP): the engine sends the
 * same one on every retry of a step, and only the API can tell a repeat.
 */
@RestController
@RequestMapping(path = "/ops", produces = MediaType.APPLICATION_JSON_VALUE)
@Slf4j
public class OperationsGateway {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    private final ApiMcpServers servers;
    private final TokenVerifier tokens;
    private final String requiredRole;
    private final ObjectMapper json = new ObjectMapper();

    public OperationsGateway(ApiMcpServers servers, TokenVerifier tokens,
                             @Value("${baton.api-mcp.ops.required-role:flow-runner}") String requiredRole) {
        this.servers = servers;
        this.tokens = tokens;
        this.requiredRole = requiredRole;
    }

    /** The operations this caller may call, with the input schema of each. */
    @GetMapping
    public ResponseEntity<String> list(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var check = authorize(authorization);
        if (check.refusal() != null) {
            return check.refusal();
        }
        var array = json.createArrayNode();
        for (var op : servers.operations()) {
            if (!check.caller().hasAnyRole(op.requiredRoles())) {
                continue;
            }
            var item = array.addObject();
            item.put("api", op.apiId());
            item.put("apiName", op.apiName());
            item.put("tool", op.toolName());
            item.put("description", op.description());
            item.put("path", "/ops/" + op.apiId() + "/" + op.toolName());
            item.set("inputSchema", parse(op.inputSchema()));
        }
        return ResponseEntity.ok(write(array));
    }

    @PostMapping(path = "/{api}/{tool}")
    public ResponseEntity<String> call(
            @PathVariable("api") String api, @PathVariable("tool") String tool,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody(required = false) Map<String, Object> arguments) {
        var check = authorize(authorization);
        if (check.refusal() != null) {
            return check.refusal();
        }
        var operation = servers.operation(api, tool).orElse(null);
        if (operation == null) {
            // Not served is not found: an operation the catalogue does not expose, or one whose API
            // could not be mounted. Either way there is nothing here to call.
            return error(404, "No exposed operation '" + tool + "' on API '" + api + "'.");
        }
        if (!check.caller().hasAnyRole(operation.requiredRoles())) {
            log.info("Gateway call to {}/{} refused for {}: needs one of {}", api, tool,
                    check.caller().username(), operation.requiredRoles());
            return error(403, "This operation requires one of the roles " + operation.requiredRoles() + ".");
        }
        // Passed on as it is: the engine sends the same key on every retry of a step, and the API is
        // the only one that can recognise a repeat.
        var outcome = operation.invoke(arguments, authorization,
                idempotencyKey == null || idempotencyKey.isBlank() ? Map.of() : Map.of(IDEMPOTENCY_KEY, idempotencyKey));
        log.info("Gateway call {}/{} by {} answered {}", api, tool, check.caller().username(),
                outcome.status());
        if (outcome.status() == 0) {
            return error(502, outcome.text());
        }
        var body = json.createObjectNode();
        body.put("ok", outcome.ok());
        body.put("status", outcome.status());
        body.set("body", parse(outcome.body()));
        if (!outcome.ok()) {
            body.put("error", outcome.text());
        }
        return ResponseEntity.status(outcome.status()).body(write(body));
    }

    private record Check(Caller caller, ResponseEntity<String> refusal) {
    }

    private Check authorize(String authorization) {
        if (!tokens.configured()) {
            return new Check(null, error(503, "The operations gateway is off: token verification is "
                    + "not configured (BATON_OIDC_JWKS_URI)."));
        }
        Caller caller;
        try {
            caller = tokens.verify(authorization);
        } catch (TokenVerifier.InvalidTokenException e) {
            return new Check(null, error(401, "A valid bearer token is required."));
        }
        if (caller.isAnonymous()) {
            return new Check(null, error(401, "A valid bearer token is required."));
        }
        if (!caller.hasAnyRole(List.of(requiredRole))) {
            return new Check(null, error(403, "The operations gateway requires the role '" + requiredRole + "'."));
        }
        return new Check(caller, null);
    }

    private ResponseEntity<String> error(int status, String message) {
        ObjectNode body = json.createObjectNode();
        body.put("ok", false);
        body.put("status", status == 502 ? 0 : status);
        body.put("error", message);
        return ResponseEntity.status(status).body(write(body));
    }

    /**
     * Written here rather than by the framework: Boot 4's converters speak Jackson 3, and a
     * Jackson 2 tree handed to them is serialised as a bean, not as the JSON it holds.
     */
    private String write(JsonNode node) {
        try {
            return json.writeValueAsString(node);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** The API's JSON as JSON, anything else as a string, nothing as null. */
    private JsonNode parse(String text) {
        if (text == null) {
            return json.nullNode();
        }
        try {
            var node = json.readTree(text);
            return node == null || node.isMissingNode() ? json.getNodeFactory().textNode(text) : node;
        } catch (Exception e) {
            return json.getNodeFactory().textNode(text);
        }
    }
}
