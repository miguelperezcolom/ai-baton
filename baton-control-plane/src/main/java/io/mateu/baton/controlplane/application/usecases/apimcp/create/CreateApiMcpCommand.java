package io.mateu.baton.controlplane.application.usecases.apimcp.create;

import io.mateu.baton.controlplane.domain.aggregates.apimcp.vo.ApiKind;

public record CreateApiMcpCommand(String id, String name, ApiKind kind, String baseUrl,
                                  String specUrl, String description) {
}
