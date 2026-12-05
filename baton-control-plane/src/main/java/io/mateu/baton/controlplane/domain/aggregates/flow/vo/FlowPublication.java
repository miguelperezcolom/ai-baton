package io.mateu.baton.controlplane.domain.aggregates.flow.vo;

import java.time.LocalDateTime;

/**
 * What the last publication did with a flow: the commit of the flows repository it went out in,
 * when, and why not when it failed. All null for a flow never published.
 */
public record FlowPublication(String revision, LocalDateTime at, String error) {

    public static FlowPublication none() {
        return new FlowPublication(null, null, null);
    }

    public boolean failed() {
        return error != null && !error.isBlank();
    }

    public boolean published() {
        return revision != null && !failed();
    }
}
