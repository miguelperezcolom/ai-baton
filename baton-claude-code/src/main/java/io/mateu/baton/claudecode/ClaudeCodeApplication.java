package io.mateu.baton.claudecode;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Runs Claude Code for the agents that are Claude Code: each turn is a {@code claude -p} process in
 * the account's workspace, signed in with the account owner's own subscription token.
 */
@SpringBootApplication
public class ClaudeCodeApplication {

    public static void main(String[] args) {
        SpringApplication.run(ClaudeCodeApplication.class, args);
    }
}
