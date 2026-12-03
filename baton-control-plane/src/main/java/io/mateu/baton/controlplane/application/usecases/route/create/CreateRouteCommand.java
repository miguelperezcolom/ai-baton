package io.mateu.baton.controlplane.application.usecases.route.create;

import java.util.List;

public record CreateRouteCommand(String id, String name, int priority, String role, String tenant,
                                 String locale, String routePrefix, String channel, String targetAgentId,
                                 List<String> inputGuardrailAgentIds,
                                 List<String> outputGuardrailAgentIds, String guardrailFailure) {
}
