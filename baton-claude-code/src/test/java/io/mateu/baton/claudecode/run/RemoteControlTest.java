package io.mateu.baton.claudecode.run;

import io.mateu.baton.claudecode.account.Account;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RemoteControlTest {

    @TempDir
    Path dir;

    private static Account account(String name, boolean remote) {
        return new Account("anas", name, "ana", List.of(), null, "plan", List.of(), List.of(), null, 1, null, false,
                "sk-ant-oat-test", null, 0, null, null, remote, List.of(), List.of(), List.of());
    }

    /** {@code auth status} answers what status.json says. */
    private RemoteControl remote(String status) throws Exception {
        var file = dir.resolve("claude");
        Files.writeString(file, """
                #!/bin/sh
                if [ "$1 $2" = "auth status" ]; then echo '%s'; exit 0; fi
                echo "token=$CLAUDE_CODE_OAUTH_TOKEN"
                """.formatted(status));
        file.toFile().setExecutable(true);
        return new RemoteControl(file.toString(), dir.resolve("ws").toString(), null,
                new TurnRunner(file.toString(), dir.resolve("ws").toString(), 4, 2));
    }

    @Test
    void the_command_runs_under_a_terminal_with_its_words_quoted() throws Exception {
        var command = remote("{}").command(account("Ana's code; rm -rf /", false));
        assertEquals("script", command.getFirst());
        assertEquals("-qfec", command.get(1));
        assertTrue(command.get(2).endsWith("'remote-control' '--name' 'Ana'\\''s code; rm -rf /' "
                + "'--permission-mode' 'plan'"), command.get(2));
        assertEquals("/dev/null", command.get(3));
    }

    @Test
    void the_long_lived_token_is_not_a_claude_ai_sign_in() throws Exception {
        assertFalse(remote("{\"loggedIn\": true, \"authMethod\": \"oauth_token\"}").signedIn(account("a", true)));
        assertFalse(remote("{\"loggedIn\": false}").signedIn(account("a", true)));
        assertTrue(remote("{\"loggedIn\": true, \"authMethod\": \"claude.ai\"}").signedIn(account("a", true)));
    }

    @Test
    void it_starts_only_when_the_account_allows_it_and_someone_signed_in() throws Exception {
        var off = assertThrows(IllegalStateException.class,
                () -> remote("{\"loggedIn\": true, \"authMethod\": \"claude.ai\"}").start(account("a", false)));
        assertTrue(off.getMessage().startsWith("Remote Control is off for this account"), off.getMessage());
        var anonymous = assertThrows(IllegalStateException.class,
                () -> remote("{\"loggedIn\": false}").start(account("a", true)));
        assertTrue(anonymous.getMessage().contains("/login"), anonymous.getMessage());
        assertEquals(RemoteControl.State.OFF, remote("{\"loggedIn\": false}").status(account("a", true)).state());
    }
}
