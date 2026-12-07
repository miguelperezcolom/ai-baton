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
 * <p>The webhook body is JSON with {@code text} (what Slack and Mattermost incoming webhooks show),
 * the event's {@code type}, and the task's id, state, title, duration and result, and
 * {@code needsInput} and {@code question} when it asks something. Which types the webhook is told
 * is the account's {@code notifyEvents}; by default, a task ended or needs its owner.
 */
@Component
@Slf4j
public class TaskNotifier implements TaskEventSink {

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

    private io.mateu.baton.claudecode.account.AccountClient accounts;

    /** Where the account of an event is read, for the webhook's {@code notifyEvents}. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAccounts(io.mateu.baton.claudecode.account.AccountClient accounts) {
        this.accounts = accounts;
    }

    /**
     * A task ended, or needs its owner: told at once, as it always was, to the email and to the
     * webhook (when its {@code notifyEvents} include that type).
     */
    public void ended(Account account, Task task) {
        var type = typeOf(task);
        if (account.notifyUrl() != null && !account.notifyUrl().isBlank() && account.notifies(type)) {
            webhook(account.notifyUrl(), task, type);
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

    static String typeOf(Task task) {
        return task.needsInput() ? TaskEvent.Type.NEEDS_INPUT.name() : task.state().name();
    }

    /**
     * The other events (queued, started, progress, paused…), for an account whose webhook asks for
     * them in {@code notifyEvents}. The ended ones are told by {@link #ended}, as the task ends.
     */
    @Override
    public void accept(TaskEvent event) {
        if (TaskEvent.Type.NOTIFIED_BY_DEFAULT.contains(event.type()) || accounts == null) {
            return;
        }
        Account account;
        try {
            account = accounts.get(event.account());
        } catch (RuntimeException e) {
            return;
        }
        if (account.notifyUrl() == null || account.notifyUrl().isBlank() || !account.notifies(event.type().name())) {
            return;
        }
        var body = new LinkedHashMap<String, Object>();
        body.put("text", "Claude Code task " + event.taskId() + " " + event.type().name().toLowerCase()
                + (event.total() != null ? " (" + event.done() + "/" + event.total() + ")" : "") + ": " + event.title()
                + (event.step() != null ? "\n\n" + event.step() : ""));
        body.put("type", event.type().name());
        body.put("id", event.taskId());
        body.put("account", event.account());
        body.put("state", event.state());
        body.put("title", event.title());
        body.put("seconds", event.seconds());
        body.put("result", excerpt(event.result()));
        body.put("needsInput", false);
        body.put("done", event.done());
        body.put("total", event.total());
        body.put("step", event.step());
        body.put("steps", event.steps());
        post(account.notifyUrl(), event.taskId(), body);
    }

    private void webhook(String url, Task task, String type) {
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
        body.put("type", type);
        post(url, task.id(), body);
    }

    private void post(String url, String taskId, java.util.Map<String, Object> body) {
        try {
            var response = http.send(HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                    .build(), HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() / 100 != 2) {
                log.warn("Task {} notification webhook answered HTTP {}", taskId, response.statusCode());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("Task {} notification webhook failed: {}", taskId, e.toString());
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
