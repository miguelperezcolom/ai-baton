package io.mateu.baton.claudecode.github;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/**
 * The little of GitHub's REST API the autopilot calls itself, with the account's own GitHub token:
 * opening the issue a pushed spec is worked on in. Everything else on GitHub its tasks do, with
 * {@code gh}.
 */
@Component
public class GitHubClient {

    @FunctionalInterface
    public interface Exchange {
        HttpResponse<String> send(HttpRequest request) throws Exception;
    }

    /** GitHub refused, or could not be reached. */
    public static class GitHubException extends RuntimeException {
        public GitHubException(String message) {
            super(message);
        }
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String apiBase;
    private final Exchange exchange;

    @org.springframework.beans.factory.annotation.Autowired
    public GitHubClient(@Value("${baton.claude-code.github-api:https://api.github.com}") String apiBase) {
        this(apiBase, defaultExchange());
    }

    public GitHubClient(String apiBase, Exchange exchange) {
        this.apiBase = apiBase.replaceAll("/+$", "");
        this.exchange = exchange;
    }

    private static Exchange defaultExchange() {
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        return request -> client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    /**
     * Opens an issue and answers its number.
     *
     * @throws GitHubException without a token, or when GitHub refuses
     */
    public int openIssue(String token, String repository, String title, String body) {
        if (token == null || token.isBlank()) {
            throw new GitHubException("the account has no GitHub token");
        }
        try {
            var request = HttpRequest.newBuilder(URI.create(apiBase + "/repos/" + repository + "/issues"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", "Bearer " + token)
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(Map.of("title", title,
                            "body", body))))
                    .build();
            var response = exchange.send(request);
            if (response.statusCode() != 201) {
                throw new GitHubException("GitHub answered " + response.statusCode() + " opening an issue in "
                        + repository);
            }
            return JSON.readTree(response.body()).path("number").asInt();
        } catch (GitHubException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GitHubException("interrupted");
        } catch (Exception e) {
            throw new GitHubException("GitHub cannot be reached: " + e.getMessage());
        }
    }
}
