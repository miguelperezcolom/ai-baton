package io.mateu.baton.controlplane.infra.in.rest;

import io.mateu.baton.controlplane.infra.out.claudecode.ClaudeCodeActivityClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.util.Map;

/**
 * The live Activity, for the browser: {@code GET /api/activity/events[?all=true]}, baton-claude-code's
 * task event stream ({@code text/event-stream}) copied through as it comes, so baton-claude-code is
 * never exposed. Like every {@code /api/**} call it needs the console's token (header, or the
 * console's cookie, which is what an {@code EventSource} sends); that same token is what
 * baton-claude-code decides by: the person's own tasks, everyone's only for activity administrators.
 *
 * <p>Also a task's transcript, {@code GET /api/activity/tasks/{account}/{id}/transcript}, on the same terms.
 *
 * <p>Nothing here buffers: each read is written and flushed. The edge proxy must not buffer either
 * ({@code flush_interval -1} in the compose Caddyfile; {@code proxy_buffering off} in nginx).
 */
@RestController
@Slf4j
public class ActivityEventsController {

    private final ClaudeCodeActivityClient client;

    public ActivityEventsController(ClaudeCodeActivityClient client) {
        this.client = client;
    }

    @GetMapping("/api/activity/events")
    public ResponseEntity<?> events(@RequestParam(value = "all", defaultValue = "false") boolean all,
                                    Authentication authentication) {
        java.io.InputStream upstream;
        try {
            upstream = client.events(all, bearer(authentication));
        } catch (ClaudeCodeActivityClient.RefusedException e) {
            return ResponseEntity.status(e.status() == 0 ? HttpStatus.BAD_GATEWAY.value() : e.status())
                    .contentType(MediaType.APPLICATION_JSON).body(Map.of("error", e.getMessage()));
        }
        StreamingResponseBody body = out -> {
            try (upstream) {
                var buffer = new byte[8192];
                int n;
                while ((n = upstream.read(buffer)) >= 0) {
                    out.write(buffer, 0, n);
                    out.flush();
                }
            } catch (IOException e) {
                // The browser went away, or baton-claude-code did: the browser reconnects by itself.
                log.debug("Activity event stream closed: {}", e.toString());
            }
        };
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM)
                .header(HttpHeaders.CACHE_CONTROL, "no-cache")
                .header("X-Accel-Buffering", "no")
                .body(body);
    }

    /**
     * A task's transcript, for the browser: {@code GET /api/activity/tasks/{account}/{id}/transcript},
     * read from baton-claude-code with the person's own token, so they see it only when they may see
     * the task.
     */
    @GetMapping("/api/activity/tasks/{account}/{id}/transcript")
    public ResponseEntity<?> transcript(@PathVariable("account") String account, @PathVariable("id") String id,
                                        @RequestParam(value = "limit", defaultValue = "300") int limit,
                                        Authentication authentication) {
        try {
            return ResponseEntity.ok(client.transcript(account, id, Math.max(1, Math.min(limit, 2000)),
                    bearer(authentication)));
        } catch (ClaudeCodeActivityClient.RefusedException e) {
            return ResponseEntity.status(e.status() == 0 ? HttpStatus.BAD_GATEWAY.value() : e.status())
                    .contentType(MediaType.APPLICATION_JSON).body(Map.of("error", e.getMessage()));
        }
    }

    static String bearer(Authentication authentication) {
        return authentication instanceof JwtAuthenticationToken jwt ? "Bearer " + jwt.getToken().getTokenValue() : null;
    }
}
