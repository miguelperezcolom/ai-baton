package io.mateu.baton.claudecode.task;

import io.mateu.baton.claudecode.account.Account;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;

/**
 * Tells the account's owner that a task ended, or that it needs them (it ended with a question for
 * them), the ways the account asks for: a POST to its webhook
 * and an email. Best effort: a notification that fails is logged, never retried, and never changes
 * the task.
 *
 * <p>The webhook body is JSON with {@code text} (what Slack and Mattermost incoming webhooks show)
 * and the task's id, state, title, duration and result, and {@code needsInput} and {@code question}
 * when it asks something.
 */
@Component
@Slf4j
public class TaskNotifier {

    static final int RESULT_IN_NOTIFICATION = 3_000;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final JsonMapper json = JsonMapper.builder().build();
    private final ObjectProvider<JavaMailSender> mail;
    private final String mailHost;
    private final String from;

    public TaskNotifier(ObjectProvider<JavaMailSender> mail,
                        @Value("${spring.mail.host:}") String mailHost,
                        @Value("${baton.claude-code.mail.from:baton@localhost}") String from) {
        this.mail = mail;
        this.mailHost = mailHost;
        this.from = from;
    }

    public void ended(Account account, Task task) {
        if (account.notifyUrl() != null && !account.notifyUrl().isBlank()) {
            webhook(account.notifyUrl(), task);
        }
        if (account.notifyEmail() != null && !account.notifyEmail().isBlank()) {
            email(account.notifyEmail(), task);
        }
    }

    static String headline(Task task) {
        if (task.needsInput()) {
            return "Claude Code task " + task.id() + " needs you (" + minutes(task) + "): " + task.title();
        }
        var verb = switch (task.state()) {
            case DONE -> "finished";
            case FAILED -> "failed";
            case CANCELLED -> "was cancelled";
            case INTERRUPTED -> "was interrupted";
            default -> task.state().name().toLowerCase();
        };
        return "Claude Code task " + task.id() + " " + verb + " (" + minutes(task) + "): " + task.title();
    }

    static String excerpt(String result) {
        if (result == null) {
            return "";
        }
        return result.length() > RESULT_IN_NOTIFICATION ? result.substring(0, RESULT_IN_NOTIFICATION) + "…" : result;
    }

    private void webhook(String url, Task task) {
        var body = new LinkedHashMap<String, Object>();
        body.put("text", headline(task) + "\n\n" + excerpt(task.needsInput() && task.question() != null
                ? task.question() : task.result()));
        body.put("id", task.id());
        body.put("account", task.account());
        body.put("state", task.state().name());
        body.put("title", task.title());
        body.put("seconds", task.took().toSeconds());
        body.put("result", excerpt(task.result()));
        body.put("needsInput", task.needsInput());
        if (task.needsInput()) {
            body.put("question", excerpt(task.question()));
        }
        try {
            var response = http.send(HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                    .build(), HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() / 100 != 2) {
                log.warn("Task {} notification webhook answered HTTP {}", task.id(), response.statusCode());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("Task {} notification webhook failed: {}", task.id(), e.toString());
        }
    }

    private void email(String to, Task task) {
        var sender = mailHost.isBlank() ? null : mail.getIfAvailable();
        if (sender == null) {
            log.warn("Task {} should be emailed to its owner, but no mail server is configured (BATON_SMTP_HOST)",
                    task.id());
            return;
        }
        try {
            var message = new SimpleMailMessage();
            message.setFrom(from);
            message.setTo(to);
            message.setSubject("[Baton] " + headline(task));
            message.setText("Task: " + task.title() + "\nState: " + task.state() + "\nTook: " + minutes(task)
                    + "\nTools used: " + task.tools().size() + "\n\n" + (task.result() == null ? "" : task.result())
                    + (task.needsInput() ? "\n\nIt asks: " + task.question() + "\n\nIn the chat: /answer "
                    + task.id() + " <your answer>, or answer it in the console (Activity)."
                    : "\n\nIn the chat: /tasks " + task.id()));
            sender.send(message);
        } catch (Exception e) {
            log.warn("Task {} notification email failed: {}", task.id(), e.toString());
        }
    }

    private static String minutes(Task task) {
        var seconds = task.took().toSeconds();
        return seconds < 90 ? seconds + " s" : Math.round(seconds / 60.0) + " min";
    }
}
