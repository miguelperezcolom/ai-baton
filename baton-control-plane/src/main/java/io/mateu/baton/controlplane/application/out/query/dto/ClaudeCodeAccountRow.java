package io.mateu.baton.controlplane.application.out.query.dto;

import io.mateu.uidl.data.Status;

/** What a listing of Claude Code accounts shows. */
public record ClaudeCodeAccountRow(String id, String name, String owner, String model,
                                   String permissionMode, String token, Status status) {
}
