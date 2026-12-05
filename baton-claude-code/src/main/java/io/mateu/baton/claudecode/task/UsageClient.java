package io.mateu.baton.claudecode.task;

import io.mateu.baton.commons.security.ServiceToken;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

/**
 * Records what a background task spent at the control plane's {@code /internal/usage}, as the agent
 * runtime does for a chat turn: a task runs after its caller has gone, so nobody else can. Against
 * the agent it was asked through, or, asked directly, the account's stand-in.
 */
@Component
@Slf4j
public class UsageClient {

    record UsageReport(String agentId, String llmId, String model, int inputTokens, int outputTokens,
                       int totalTokens, String userId, String username, List<String> roles, String tenant,
                       String sessionId) {
    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final JsonMapper json = JsonMapper.builder().build();
    private final String url;
    private final ServiceToken serviceToken;

    public UsageClient(@Value("${baton.claude-code.control-plane.url}") String controlPlaneUrl,
                       ServiceToken serviceToken) {
        this.url = controlPlaneUrl.replaceAll("/+$", "") + "/internal/usage";
        this.serviceToken = serviceToken;
    }

    public void report(Task task) {
        var usage = task.usage();
        int input = (int) (usage.inputTokens() + usage.cacheReadInputTokens() + usage.cacheCreationInputTokens());
        int output = (int) usage.outputTokens();
        if (input + output == 0) {
            return;
        }
        var origin = task.origin();
        var stand = "claude-code:" + task.account();
        var report = new UsageReport(
                origin.agentId() != null ? origin.agentId() : stand,
                origin.llmId() != null ? origin.llmId() : stand,
                origin.model() != null ? origin.model() : "claude-code",
                input, output, input + output, origin.subject(), origin.username(), origin.roles(),
                origin.tenant(), "task:" + task.id());
        try {
            var builder = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(report)));
            if (serviceToken.configured()) {
                builder.header(ServiceToken.HEADER, serviceToken.value());
            }
            http.send(builder.build(), HttpResponse.BodyHandlers.discarding());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("Usage of task {} could not be recorded: {}", task.id(), e.toString());
        }
    }
}
