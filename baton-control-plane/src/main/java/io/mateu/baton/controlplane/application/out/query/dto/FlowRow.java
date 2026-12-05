package io.mateu.baton.controlplane.application.out.query.dto;

import io.mateu.uidl.data.Status;

public record FlowRow(String id, String name, String trigger, int steps, Status status,
                      String revision) {
}
