package io.mateu.baton.controlplane.domain.aggregates.flow.vo;

/**
 * A flow's id. It is also the id of the EventConductor workflow definition it publishes as, so it
 * follows the same rule: lowercase letters, digits and dashes, starting with a letter.
 */
public record FlowId(String value) {
    public FlowId {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("A flow id is required");
        }
        if (!value.matches("[a-z][a-z0-9-]{0,62}")) {
            throw new IllegalArgumentException("A flow id is lowercase letters, digits and dashes, "
                    + "starting with a letter (it becomes the workflow definition's id): '" + value + "'");
        }
    }

    @Override
    public String toString() {
        return value;
    }
}
