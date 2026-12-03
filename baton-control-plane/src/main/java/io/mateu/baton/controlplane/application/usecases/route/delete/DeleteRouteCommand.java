package io.mateu.baton.controlplane.application.usecases.route.delete;

import java.util.List;

public record DeleteRouteCommand(List<String> ids) {
}
