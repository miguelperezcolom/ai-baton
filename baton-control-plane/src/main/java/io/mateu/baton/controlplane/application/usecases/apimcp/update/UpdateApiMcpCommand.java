package io.mateu.baton.controlplane.application.usecases.apimcp.update;

import io.mateu.baton.controlplane.domain.aggregates.apimcp.vo.ApiAuth;
import io.mateu.baton.controlplane.domain.aggregates.apimcp.vo.ApiKind;

/** No credential and no tools: both change through use cases of their own. */
public record UpdateApiMcpCommand(String id, String name, ApiKind kind, String baseUrl,
                                  String specUrl, String specContent, ApiAuth auth,
                                  String description, boolean enabled) {
}
