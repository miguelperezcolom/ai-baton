package io.mateu.baton.controlplane.application.out.query;

import io.mateu.baton.controlplane.application.out.query.dto.McpDto;
import io.mateu.baton.controlplane.application.out.query.dto.McpRow;

public interface McpQueryService extends QueryService<McpDto, McpRow, String> {
}
