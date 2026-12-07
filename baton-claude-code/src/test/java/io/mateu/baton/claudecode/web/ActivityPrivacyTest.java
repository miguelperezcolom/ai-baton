package io.mateu.baton.claudecode.web;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.mateu.baton.claudecode.account.Account;
import io.mateu.baton.claudecode.account.AccountClient;
import io.mateu.baton.claudecode.run.FakeClaude;
import io.mateu.baton.claudecode.run.TurnRunner;
import io.mateu.baton.claudecode.task.Task;
import io.mateu.baton.claudecode.task.TaskEventStream;
import io.mateu.baton.claudecode.task.TaskEvents;
import io.mateu.baton.claudecode.task.TaskNotifier;
import io.mateu.baton.claudecode.task.TaskQueue;
import io.mateu.baton.claudecode.task.TaskStore;
import io.mateu.baton.claudecode.task.UsageClient;
import io.mateu.baton.commons.security.ServiceToken;
import io.mateu.baton.commons.security.TokenVerifier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Who sees and controls which tasks: a person, only the tasks of the accounts they own; an activity
 * administrator, everyone's, to look at, pause, resume and cancel, on the record; nobody but the
 * owner answers.
 */
class ActivityPrivacyTest {

    private static final RSAKey KEY = key();
    private static final String ADMIN = "baton-activity-admin";

    @TempDir
    Path tmp;

    MockMvc mvc;
    TaskStore store;
    TaskQueue queue;
    TaskEventStream stream;
    final Map<String, Account> accounts = Map.of(
            "anas", FakeClaude.account("anas", "ana"),
            "bobs", FakeClaude.account("bobs", "bob"));

    @BeforeEach
    void setUp() throws Exception {
        var verifier = new TokenVerifier(new TokenVerifier.Settings("iss", "unused", null, null, null),
                new ImmutableJWKSet<>(new JWKSet(KEY.toPublicJWK())));
        var client = new AccountClient("http://unused", new ServiceToken(""), Duration.ofSeconds(1)) {
            @Override
            public Account get(String id) {
                var a = accounts.get(id);
                if (a == null) {
                    throw new AccountUnavailableException("No Claude Code account with id '" + id + "'");
                }
                return a;
            }
        };
        var runner = new TurnRunner(FakeClaude.answering(tmp).toString(), tmp.resolve("ws").toString(), 4, 2);
        store = new TaskStore(tmp.resolve("ws").toString());
        stream = new TaskEventStream();
        queue = new TaskQueue(store, runner, client, new TaskNotifier(null, "", "x@y"),
                new UsageClient("http://cp.invalid", new ServiceToken("t")) {
                    @Override
                    public void report(Task task) {
                    }
                }, new TaskEvents(List.of(stream)), 5, Duration.ofMillis(100), Duration.ofMinutes(2));
        var turns = new TurnController(client, runner, verifier, "service-account-", ADMIN);
        mvc = MockMvcBuilders.standaloneSetup(turns, new TaskController(turns, queue),
                new ActivityController(turns, queue, stream)).build();
        var now = Instant.now();
        // Paused, so nothing runs while the test looks: ana's, bob's, and one from before tasks had owners.
        store.save(paused("a1", "anas", "ana", now.minusSeconds(30)));
        store.save(paused("b1", "bobs", "bob", now.minusSeconds(20)));
        store.save(paused("a0", "anas", null, now.minusSeconds(90)));
    }

    static Task paused(String id, String account, String owner, Instant at) {
        return new Task(id, account, "task-" + id, "job " + id, "job " + id, null, Task.State.PAUSED, at, at, null,
                "Paused", List.of(), null, null, null, new Task.Origin(null, null, null, null, null, null, null),
                owner, null, null, null, false, null, null, 1, null, null);
    }

    @Test
    void the_live_stream_carries_only_the_callers_own_task_events_and_everyones_only_for_administrators()
            throws Exception {
        mvc.perform(get("/activity/events")).andExpect(status().isUnauthorized());
        mvc.perform(get("/activity/events?all=true").header("Authorization", token("bob", "sub-bob", "baton-admin")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/activity/version?all=true").header("Authorization", token("bob", "sub-bob")))
                .andExpect(status().isForbidden());

        var ana = mvc.perform(get("/activity/events").header("Authorization", token("ana", "sub-ana")))
                .andExpect(request().asyncStarted()).andReturn();
        var root = mvc.perform(get("/activity/events?all=true").header("Authorization", token("root", "sub-root", ADMIN)))
                .andExpect(request().asyncStarted()).andReturn();
        var before = body(get("/activity/version").header("Authorization", token("ana", "sub-ana")));

        queue.cancel("bobs", "b1", new TaskQueue.Actor("bob", false));
        // Bob's task changed: nothing new for ana.
        waitFor(() -> contentOf(root).contains("\"taskId\":\"b1\""));
        assertThat(body(get("/activity/version").header("Authorization", token("ana", "sub-ana")))).isEqualTo(before);
        queue.cancel("anas", "a1", new TaskQueue.Actor("ana", false));

        waitFor(() -> contentOf(ana).contains("\"taskId\":\"a1\""));
        assertThat(contentOf(ana)).contains("event:CANCELLED").doesNotContain("\"taskId\":\"b1\"");
        waitFor(() -> contentOf(root).contains("\"taskId\":\"a1\""));
        waitFor(() -> !body(get("/activity/version").header("Authorization", token("ana", "sub-ana"))).equals(before));
    }

    static String contentOf(org.springframework.test.web.servlet.MvcResult result) {
        try {
            return result.getResponse().getContentAsString();
        } catch (Exception e) {
            return "";
        }
    }

    static void waitFor(java.util.concurrent.Callable<Boolean> condition) throws Exception {
        var deadline = Instant.now().plusSeconds(5);
        while (!condition.call()) {
            if (Instant.now().isAfter(deadline)) {
                throw new AssertionError("Never happened");
            }
            Thread.sleep(50);
        }
    }

    @Test
    void a_person_sees_only_the_tasks_of_the_accounts_they_own() throws Exception {
        var ana = body(get("/activity").header("Authorization", token("ana", "sub-ana")));
        assertThat(ana).contains("\"user\":\"ana\"").contains("\"admin\":false").contains("\"id\":\"a1\"")
                // The old task's owner is read from its account.
                .contains("\"id\":\"a0\"").doesNotContain("\"id\":\"b1\"");
        var bob = body(get("/activity").header("Authorization", token("bob", "sub-bob")));
        assertThat(bob).contains("\"id\":\"b1\"").doesNotContain("\"id\":\"a1\"").doesNotContain("\"id\":\"a0\"");
        var nobody = body(get("/activity").header("Authorization", token("eve", "sub-eve")));
        assertThat(nobody).contains("\"tasks\":[]");
    }

    @Test
    void everyones_tasks_are_for_activity_administrators_only() throws Exception {
        mvc.perform(get("/activity?all=true").header("Authorization", token("bob", "sub-bob")))
                .andExpect(status().isForbidden());
        // Being a console administrator is not enough.
        mvc.perform(get("/activity?all=true").header("Authorization", token("bob", "sub-bob", "baton-admin")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/activity")).andExpect(status().isUnauthorized());

        var all = body(get("/activity?all=true").header("Authorization", token("root", "sub-root", ADMIN)));
        assertThat(all).contains("\"admin\":true").contains("\"all\":true")
                .contains("\"id\":\"a1\"").contains("\"id\":\"b1\"").contains("\"owner\":\"ana\"");
        // Their own view is still their own.
        var mine = body(get("/activity").header("Authorization", token("root", "sub-root", ADMIN)));
        assertThat(mine).contains("\"admin\":true").contains("\"tasks\":[]");
    }

    @Test
    void a_person_cannot_look_at_or_act_on_someone_elses_tasks() throws Exception {
        var bob = token("bob", "sub-bob");
        mvc.perform(get("/accounts/anas/tasks").header("Authorization", bob)).andExpect(status().isForbidden());
        mvc.perform(get("/accounts/anas/tasks/a1").header("Authorization", bob)).andExpect(status().isForbidden());
        for (var action : List.of("pause", "resume", "cancel", "answer")) {
            mvc.perform(post("/accounts/anas/tasks/a1/" + action).header("Authorization", bob)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"message\":\"x\"}"))
                    .andExpect(status().isForbidden());
        }
        assertThat(store.get("anas", "a1").orElseThrow().state()).isEqualTo(Task.State.PAUSED);
        assertThat(store.get("anas", "a1").orElseThrow().history()).isEmpty();
    }

    @Test
    void an_administrator_may_cancel_someone_elses_task_on_the_record_but_not_answer_it() throws Exception {
        var root = token("root", "sub-root", ADMIN);
        mvc.perform(get("/accounts/anas/tasks/a1").header("Authorization", root)).andExpect(status().isOk());
        mvc.perform(post("/accounts/anas/tasks/a1/answer").header("Authorization", root)
                .contentType(MediaType.APPLICATION_JSON).content("{\"message\":\"yes\"}")).andExpect(status().isForbidden());
        // Nor ask for one in their name.
        mvc.perform(post("/accounts/anas/tasks").header("Authorization", root)
                .contentType(MediaType.APPLICATION_JSON).content("{\"message\":\"rm -rf\"}")).andExpect(status().isForbidden());

        mvc.perform(post("/accounts/anas/tasks/a1/cancel").header("Authorization", root)).andExpect(status().isAccepted());
        var task = store.get("anas", "a1").orElseThrow();
        assertThat(task.state()).isEqualTo(Task.State.CANCELLED);
        assertThat(task.history()).singleElement().satisfies(a -> {
            assertThat(a.who()).isEqualTo("root");
            assertThat(a.what()).isEqualTo("cancelled");
            assertThat(a.admin()).isTrue();
        });
        assertThat(body(get("/accounts/anas/tasks/a1").header("Authorization", token("ana", "sub-ana"))))
                .contains("\"who\":\"root\"").contains("\"admin\":true");
    }

    @Test
    void the_owner_acts_on_their_own_and_a_move_that_does_not_fit_the_state_is_409() throws Exception {
        var ana = token("ana", "sub-ana");
        mvc.perform(post("/accounts/anas/tasks/a1/pause").header("Authorization", ana)).andExpect(status().isConflict());
        mvc.perform(post("/accounts/anas/tasks/a1/answer").header("Authorization", ana)
                .contentType(MediaType.APPLICATION_JSON).content("{\"message\":\"yes\"}")).andExpect(status().isConflict());
        mvc.perform(post("/accounts/anas/tasks/a1/answer").header("Authorization", ana)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
        mvc.perform(post("/accounts/anas/tasks/zzz/pause").header("Authorization", ana)).andExpect(status().isNotFound());
        mvc.perform(post("/accounts/anas/tasks/a1/cancel").header("Authorization", ana)).andExpect(status().isAccepted());
        mvc.perform(post("/accounts/anas/tasks/a1/pause").header("Authorization", ana)).andExpect(status().isConflict());
        mvc.perform(post("/accounts/anas/tasks/a1/resume").header("Authorization", ana)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isConflict());
        assertThat(store.get("anas", "a1").orElseThrow().history()).extracting(Task.Action::admin).containsExactly(false);
    }

    private String body(org.springframework.test.web.servlet.RequestBuilder request) throws Exception {
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private static String token(String username, String subject, String... roles) throws Exception {
        var all = new java.util.ArrayList<>(List.of("baton-user"));
        all.addAll(List.of(roles));
        var claims = new JWTClaimsSet.Builder().subject(subject).issuer("iss")
                .expirationTime(new Date(System.currentTimeMillis() + 3_600_000))
                .claim("preferred_username", username)
                .claim("realm_access", Map.of("roles", all))
                .build();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID())
                .type(JOSEObjectType.JWT).build(), claims);
        jwt.sign(new RSASSASigner(KEY));
        return "Bearer " + jwt.serialize();
    }

    private static RSAKey key() {
        try {
            return new RSAKeyGenerator(2048).keyID("k1").generate();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
