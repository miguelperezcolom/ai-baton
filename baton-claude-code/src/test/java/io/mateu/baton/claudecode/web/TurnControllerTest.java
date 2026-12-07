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
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TurnControllerTest {

    private static final RSAKey KEY = key();

    @TempDir
    Path tmp;

    MockMvc mvc;
    Account account = FakeClaude.account("anas", "ana");

    @BeforeEach
    void setUp() throws Exception {
        var verifier = new TokenVerifier(new TokenVerifier.Settings("iss", "unused", null, null, null),
                new ImmutableJWKSet<>(new JWKSet(KEY.toPublicJWK())));
        var accounts = new AccountClient("http://unused", new ServiceToken(""), Duration.ofSeconds(1)) {
            @Override
            public Account get(String id) {
                if (!id.equals(account.id())) {
                    throw new AccountUnavailableException("No Claude Code account with id '" + id + "'");
                }
                return account;
            }
        };
        var runner = new TurnRunner(FakeClaude.answering(tmp).toString(), tmp.resolve("ws").toString(), 4, 2);
        var turns = new TurnController(accounts, runner, verifier, "service-account-");
        var remote = new io.mateu.baton.claudecode.run.RemoteControl(FakeClaude.answering(tmp).toString(),
                tmp.resolve("ws").toString(), accounts, runner);
        mvc = MockMvcBuilders.standaloneSetup(turns,
                new RemoteController(turns, remote, runner, tmp.resolve("ws").toString())).build();
    }

    private static final String BODY = "{\"conversation\":\"c1\",\"message\":\"hi\"}";

    @Test
    void the_owner_gets_the_answer_as_json() throws Exception {
        var body = mvc.perform(post("/accounts/anas/turns").header("Authorization", token("ana", "sub-ana"))
                        .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(body).contains("\"text\":\"new prompt=hi").contains("\"tools\":[\"Running git status\"]")
                .contains("\"inputTokens\":10");
    }

    @Test
    void the_owner_gets_the_events_as_a_stream() throws Exception {
        var started = mvc.perform(post("/accounts/anas/turns").header("Authorization", token("ana", "sub-ana"))
                        .contentType(MediaType.APPLICATION_JSON).accept(MediaType.TEXT_EVENT_STREAM).content(BODY))
                .andExpect(request().asyncStarted()).andReturn();
        started.getAsyncResult(10_000);
        var body = mvc.perform(asyncDispatch(started)).andReturn().getResponse().getContentAsString();
        assertThat(body).contains("event:started").contains("event:text").contains("event:tool")
                .contains("event:result").contains("Running git status");
    }

    @Test
    void anybody_else_is_refused_even_with_a_valid_token() throws Exception {
        var body = mvc.perform(post("/accounts/anas/turns").header("Authorization", token("bob", "sub-bob"))
                        .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden()).andReturn().getResponse().getContentAsString();
        assertThat(body).contains("ana's own Claude Code");
    }

    @Test
    void remote_control_is_the_owners_alone_even_when_services_may_run_turns() throws Exception {
        account = new Account("anas", "anas", "ana", List.of(), null, "acceptEdits", List.of(), List.of(), null, 1,
                null, true, "tok", null);
        var body = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/accounts/anas/remote")
                        .header("Authorization", token("ana", "sub-ana")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(body).contains("\"state\":\"OFF\"").contains("\"allowed\":false");
        mvc.perform(post("/accounts/anas/remote/start").header("Authorization", token("ana", "sub-ana")))
                .andExpect(status().isConflict());
        mvc.perform(post("/accounts/anas/login").header("Authorization", token("service-account-flows", "svc")))
                .andExpect(status().isForbidden());
        mvc.perform(post("/accounts/anas/remote/start").header("Authorization", token("bob", "sub-bob")))
                .andExpect(status().isForbidden());
    }

    @Test
    void a_service_is_refused_unless_the_owner_allowed_it() throws Exception {
        mvc.perform(post("/accounts/anas/turns").header("Authorization", token("service-account-flows", "svc"))
                        .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());
        account = new Account("anas", "anas", "ana", List.of(), null, "acceptEdits", List.of(), List.of(), null, 1,
                null, true, "tok", null);
        mvc.perform(post("/accounts/anas/turns").header("Authorization", token("service-account-flows", "svc"))
                        .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk());
    }

    @Test
    void no_token_no_turn_and_an_unknown_account_says_so() throws Exception {
        mvc.perform(post("/accounts/anas/turns").contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/accounts/ghost/turns").header("Authorization", token("ana", "sub-ana"))
                        .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isConflict());
    }

    @Test
    void without_token_verification_nothing_runs() throws Exception {
        var runner = new TurnRunner(FakeClaude.answering(tmp).toString(), tmp.resolve("ws").toString(), 4, 2);
        var open = MockMvcBuilders.standaloneSetup(new TurnController(null, runner,
                new TokenVerifier(new TokenVerifier.Settings(null, null, null, null, null)), "service-account-")).build();
        open.perform(post("/accounts/anas/turns").header("Authorization", token("ana", "sub-ana"))
                        .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isServiceUnavailable());
    }

    private static String token(String username, String subject) throws Exception {
        var claims = new JWTClaimsSet.Builder().subject(subject).issuer("iss")
                .expirationTime(new Date(System.currentTimeMillis() + 3_600_000))
                .claim("preferred_username", username)
                .claim("realm_access", Map.of("roles", List.of("baton-user")))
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
