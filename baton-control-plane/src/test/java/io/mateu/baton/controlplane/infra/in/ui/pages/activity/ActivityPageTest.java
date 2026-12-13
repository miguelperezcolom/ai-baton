package io.mateu.baton.controlplane.infra.in.ui.pages.activity;

import io.mateu.baton.controlplane.infra.out.claudecode.ClaudeCodeActivityClient;
import io.mateu.baton.controlplane.infra.out.claudecode.ClaudeCodeActivityClient.TaskView;
import org.junit.jupiter.api.Test;

import javax.net.ssl.SSLSession;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ActivityPageTest {

    static TaskView task(String id, String state, Integer done, Integer total, boolean needsInput, String title) {
        return new TaskView(id, "anas", "ana", state, title, "2026-12-07T10:00:0" + id.length() + "Z", null, null, 75,
                "Running mvn test", 3, List.of("Reading pom.xml", "Running mvn test"), null, null, done, total,
                total == null ? null : "Fixing the test", needsInput, needsInput ? "Which version?" : null, 1, 0.25,
                List.of());
    }

    @Test
    void needs_you_comes_first_and_is_highlighted_and_bars_say_how_far() {
        var tasks = ActivityPage.ordered(List.of(task("d", "DONE", null, null, false, "Old"),
                task("r", "RUNNING", 2, 5, false, "Plan"), task("q", "DONE", 3, 3, true, "Bump"),
                task("w", "RUNNING", null, null, false, "No plan")));
        assertThat(tasks).extracting(TaskView::id).containsExactly("q", "r", "w", "d");

        var html = ActivityPage.summaryHtml(tasks, false);
        assertThat(html).contains("2 running").contains("1 needs you")
                .contains("<progress style=\"width:75%\" value=\"2\" max=\"5\"></progress> <small>2/5</small>")
                // Running without a plan: indeterminate.
                .contains("<progress style=\"width:75%\"></progress>")
                .contains("border-left: 4px solid var(--lumo-warning-color")
                .contains("Which version?").contains("Fixing the test").contains("1 min");
    }

    @Test
    void what_a_task_says_is_escaped() {
        var evil = task("x", "DONE", null, null, false, "<img src=x onerror=alert(1)>");
        assertThat(ActivityPage.summaryHtml(List.of(evil), false)).doesNotContain("<img").contains("&lt;img");
        var asking = new TaskView("x", "anas", "ana", "DONE", "t", null, null, null, 1, null, 0, List.of(),
                "<script>x</script>", null, null, null, null, true, "<b>sure?</b>", 1, null,
                List.of(new ClaudeCodeActivityClient.Action("2026-12-07T10:00:00Z", "root", "paused", true, null)));
        var details = ActivityPage.detailsHtml(asking);
        assertThat(details).doesNotContain("<script>").doesNotContain("<b>sure?</b>").contains("&lt;b&gt;sure?")
                .contains("paused by root (activity administrator)");
    }

    @Test
    void the_details_say_the_model_the_effort_and_the_branch() {
        var asked = new TaskView("x", "anas", "ana", "RUNNING", "t", null, null, null, 1, null, 0, List.of(), null,
                null, 1, 3, null, false, null, 1, null, List.of(), "sonnet", "high", "baton/task-x", "shop",
                List.of("Read", "Fix <it>", "Test"));
        assertThat(ActivityPage.detailsHtml(asked)).contains("Model <code>sonnet</code> · effort <code>high</code>")
                .contains("branch <code>baton/task-x</code>").contains("repository <code>shop</code>")
                // A checklist: done, current, to do; the names escaped.
                .contains("<li>✅ <span style=\"opacity:.7\">Read</span></li><li>▶ <b>Fix &lt;it&gt;</b></li><li>◻ Test</li>");
        assertThat(ActivityPage.detailsHtml(task("y", "DONE", null, null, false, "Old")))
                .contains("Model <code>account's</code> · effort <code>account's</code> · in the account's work tree");
    }

    @Test
    void the_all_agents_view_groups_by_owner_and_account() {
        var bobs = new TaskView("b", "bobs", "bob", "RUNNING", "Bob's", null, null, null, 1, null, 0, List.of(), null,
                null, null, null, null, false, null, 1, null, List.of());
        var html = ActivityPage.summaryHtml(List.of(task("a", "RUNNING", 1, 2, false, "Ana's"), bobs), true);
        assertThat(html).contains("<h4 style=\"margin:12px 0 4px 0\">ana — anas</h4>")
                .contains("<h4 style=\"margin:12px 0 4px 0\">bob — bobs</h4>");
        assertThat(html.indexOf("ana — anas")).isLessThan(html.indexOf("bob — bobs"));
    }

    @Test
    void the_client_forwards_the_signed_in_persons_token_and_says_why_it_was_refused() {
        var sent = new ArrayList<HttpRequest>();
        var client = new ClaudeCodeActivityClient("http://cc:8120/", request -> {
            sent.add(request);
            if (request.uri().getPath().endsWith("/pause")) {
                return response(409, "{\"error\":\"Task t1 has ended (done): there is nothing to pause.\"}");
            }
            return response(200, "{\"user\":\"ana\",\"admin\":false,\"all\":false,\"tasks\":[{\"id\":\"t1\","
                    + "\"account\":\"anas\",\"state\":\"RUNNING\",\"title\":\"x\",\"done\":1,\"total\":2,\"extra\":1}]}");
        });
        var activity = client.activity(false, "Bearer ana-token");
        assertThat(activity.tasks()).singleElement().satisfies(t -> assertThat(t.total()).isEqualTo(2));
        assertThat(sent.getFirst().uri()).isEqualTo(URI.create("http://cc:8120/activity"));
        assertThat(sent.getFirst().headers().firstValue("Authorization")).contains("Bearer ana-token");

        assertThatThrownBy(() -> client.pause("anas", "t1", "Bearer ana-token"))
                .hasMessage("Task t1 has ended (done): there is nothing to pause.");
        assertThat(sent.getLast().uri().getPath()).isEqualTo("/accounts/anas/tasks/t1/pause");
        assertThatThrownBy(() -> client.activity(false, null)).hasMessageContaining("Sign in again");
        assertThatThrownBy(() -> client.cancel("../x", "t1", "Bearer a")).hasMessage("Choose a task first.");
        client.activity(true, "Bearer ana-token");
        assertThat(sent.getLast().uri().getQuery()).isEqualTo("all=true");
    }

    @Test
    void the_client_asks_for_a_task_as_the_chat_does_with_the_persons_token() throws Exception {
        var sent = new ArrayList<HttpRequest>();
        var bodies = new ArrayList<String>();
        var client = new ClaudeCodeActivityClient("http://cc:8120", request -> {
            sent.add(request);
            var sub = new java.util.concurrent.Flow.Subscriber<java.nio.ByteBuffer>() {
                public void onSubscribe(java.util.concurrent.Flow.Subscription s) { s.request(Long.MAX_VALUE); }
                public void onNext(java.nio.ByteBuffer b) {
                    bodies.add(java.nio.charset.StandardCharsets.UTF_8.decode(b).toString());
                }
                public void onError(Throwable t) { }
                public void onComplete() { }
            };
            request.bodyPublisher().orElseThrow().subscribe(sub);
            return response(202, "{\"id\":\"t9\",\"account\":\"anas\",\"state\":\"QUEUED\",\"title\":\"Fix\","
                    + "\"ahead\":0,\"branch\":\"baton/task-t9\",\"model\":\"sonnet\"}");
        });
        var queued = client.submit("anas", "Fix the build", "https://github.com/a/shop.git", " sonnet ", "high",
                "Bearer ana-token");
        assertThat(queued.branch()).isEqualTo("baton/task-t9");
        assertThat(ActivityPage.key(queued)).isEqualTo("anas/t9");
        assertThat(sent.getLast().method()).isEqualTo("POST");
        assertThat(sent.getLast().uri().getPath()).isEqualTo("/accounts/anas/tasks");
        assertThat(sent.getLast().headers().firstValue("Authorization")).contains("Bearer ana-token");
        assertThat(String.join("", bodies)).isEqualTo("{\"message\":\"Fix the build\",\"repository\":"
                + "\"https://github.com/a/shop.git\",\"model\":\"sonnet\",\"effort\":\"high\"}");
        assertThatThrownBy(() -> client.submit("../x", "m", null, null, null, "Bearer a"))
                .hasMessage("Choose an account first.");
    }

    @Test
    void the_new_task_form_offers_only_the_persons_own_usable_accounts() {
        var settings = io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeSettings.defaults();
        var mine = new io.mateu.baton.controlplane.application.out.query.dto.ClaudeCodeAccountDto("anas", "Ana",
                "ana", null, settings, true, false, true, null);
        var disabled = new io.mateu.baton.controlplane.application.out.query.dto.ClaudeCodeAccountDto("old", "Old",
                "ana", null, settings, true, false, false, null);
        var bobs = new io.mateu.baton.controlplane.application.out.query.dto.ClaudeCodeAccountDto("bobs", "Bob",
                "bob", null, settings, true, false, true, null);
        assertThat(ActivityNewTaskOptions.owned(List.of(mine, disabled, bobs), "ana")).containsExactly(mine);
        assertThat(ActivityNewTaskOptions.owned(List.of(mine, bobs), null)).isEmpty();
    }

    @Test
    void the_client_removes_a_task_and_says_what_was_kept() {
        var sent = new ArrayList<HttpRequest>();
        var client = new ClaudeCodeActivityClient("http://cc:8120", request -> {
            sent.add(request);
            return response(200, "{\"id\":\"t1\",\"branch\":\"baton/task-t1\",\"kept\":[\"app: branch baton/task-t1 "
                    + "kept, 1 commit(s) on no other branch\"]}");
        });
        var removed = client.remove("anas", "t1", "Bearer ana-token");
        assertThat(removed.kept()).singleElement().asString().contains("1 commit(s)");
        assertThat(sent.getLast().method()).isEqualTo("DELETE");
        assertThat(sent.getLast().uri().getPath()).isEqualTo("/accounts/anas/tasks/t1");
    }

    @Test
    void the_page_reads_the_tasks_again_only_when_something_it_shows_changed() {
        var sent = new ArrayList<String>();
        var version = new java.util.concurrent.atomic.AtomicLong(7);
        var client = new ClaudeCodeActivityClient("http://cc:8120", request -> {
            sent.add(request.uri().getPath());
            if (request.uri().getPath().equals("/activity/version")) {
                return response(200, "{\"version\":" + version.get() + "}");
            }
            if (request.uri().getPath().equals("/activity")) {
                return response(200, "{\"user\":\"ana\",\"admin\":false,\"all\":false,\"tasks\":[]}");
            }
            return response(404, "{}");
        });
        var page = new ActivityPage(client, null);
        var request = org.mockito.Mockito.mock(io.mateu.uidl.interfaces.HttpRequest.class);
        org.mockito.Mockito.when(request.getHeaderValue("Authorization")).thenReturn("Bearer ana-token");

        page.refresh(request);
        assertThat(sent).containsExactly("/activity/version", "/activity");
        sent.clear();
        page.refresh(request);
        page.refresh(request);
        // Nothing new: only "anything new?".
        assertThat(sent).containsExactly("/activity/version", "/activity/version");
        sent.clear();
        version.set(8);
        page.refresh(request);
        assertThat(sent).containsExactly("/activity/version", "/activity");
        sent.clear();
        // Quiet for long enough: read anyway, for the clocks.
        for (int i = 0; i < ActivityPage.QUIET_REFRESHES; i++) {
            page.refresh(request);
        }
        assertThat(sent).containsOnlyOnce("/activity");
    }

    @Test
    void the_conversation_shows_what_it_was_told_said_and_did_newest_first_escaped() {
        var html = ActivityPage.conversationHtml(List.of(
                new ClaudeCodeActivityClient.Entry("2026-12-13T10:00:00.123Z", 1, "PROMPT", null, "Fix <b>it</b>", false),
                new ClaudeCodeActivityClient.Entry("2026-12-13T10:00:01Z", 1, "TOOL", "Bash", "Running mvn test", false),
                new ClaudeCodeActivityClient.Entry("2026-12-13T10:00:02Z", 1, "TOOL_RESULT", null,
                        "y".repeat(ActivityPage.TOOL_RESULT_SHOWN + 50), true),
                new ClaudeCodeActivityClient.Entry("2026-12-13T10:00:03Z", 1, "RESULT", null, "Done.", false)));
        assertThat(html).contains("2026-12-13 10:00:00 · run 1 · <b>told</b>").contains("Fix &lt;b&gt;it&lt;/b&gt;")
                .contains("<b>used</b> Bash").contains("<code>Running mvn test</code>").contains("<b>tool failed</b>")
                .contains("<b>answered</b>").doesNotContain("y".repeat(ActivityPage.TOOL_RESULT_SHOWN + 1))
                .contains("the last 4 entries");
        assertThat(html.indexOf("Done.")).isLessThan(html.indexOf("Fix &lt;b&gt;"));
        assertThat(ActivityPage.conversationHtml(List.of())).contains("Nothing recorded yet");
    }

    @Test
    void the_details_link_to_where_the_task_came_from_but_only_over_https() {
        var base = task("x", "DONE", null, null, false, "t");
        var from = new TaskView(base.id(), base.account(), base.owner(), base.state(), base.title(), null, null, null, 1,
                null, 0, List.of(), null, null, null, null, null, false, null, 1, null, List.of(), null, null, null,
                null, null, "https://github.com/ana/hello/issues/7", "issue ana/hello#7");
        assertThat(ActivityPage.detailsHtml(from)).contains("From <a href=\"https://github.com/ana/hello/issues/7\"")
                .contains(">issue ana/hello#7</a>");
        var sneaky = new TaskView(base.id(), base.account(), base.owner(), base.state(), base.title(), null, null, null,
                1, null, 0, List.of(), null, null, null, null, null, false, null, 1, null, List.of(), null, null, null,
                null, null, "javascript:alert(1)", "x");
        assertThat(ActivityPage.detailsHtml(sneaky)).doesNotContain("javascript:").doesNotContain("From <a");
    }

    @Test
    void the_client_reads_a_transcript_with_the_persons_token() {
        var sent = new ArrayList<HttpRequest>();
        var client = new ClaudeCodeActivityClient("http://cc:8120", request -> {
            sent.add(request);
            return response(200, "[{\"at\":\"2026-12-13T10:00:00Z\",\"run\":2,\"kind\":\"TEXT\",\"text\":\"hi\","
                    + "\"error\":false,\"more\":1}]");
        });
        var entries = client.transcript("anas", "t1", 300, "Bearer ana-token");
        assertThat(entries).singleElement().satisfies(e -> {
            assertThat(e.run()).isEqualTo(2);
            assertThat(e.kind()).isEqualTo("TEXT");
            assertThat(e.text()).isEqualTo("hi");
        });
        assertThat(sent.getFirst().uri()).isEqualTo(URI.create("http://cc:8120/accounts/anas/tasks/t1/transcript?limit=300"));
        assertThat(sent.getFirst().headers().firstValue("Authorization")).contains("Bearer ana-token");
    }

    static HttpResponse<String> response(int status, String body) {
        return new HttpResponse<>() {
            public int statusCode() { return status; }
            public HttpRequest request() { return null; }
            public Optional<HttpResponse<String>> previousResponse() { return Optional.empty(); }
            public HttpHeaders headers() { return HttpHeaders.of(Map.of(), (a, b) -> true); }
            public String body() { return body; }
            public Optional<SSLSession> sslSession() { return Optional.empty(); }
            public URI uri() { return null; }
            public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
        };
    }
}
