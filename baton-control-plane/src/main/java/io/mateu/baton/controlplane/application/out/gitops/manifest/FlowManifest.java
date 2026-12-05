package io.mateu.baton.controlplane.application.out.gitops.manifest;

/**
 * One flow as the repo declares it. {@code definition} is the EventConductor workflow definition,
 * written inline as YAML (an object) or as a string holding YAML or JSON; its id and name are the
 * flow's.
 */
public record FlowManifest(String id, String name, String description, Object definition,
                           Boolean enabled) {
}
