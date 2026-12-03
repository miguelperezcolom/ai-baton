package io.mateu.baton.controlplane.application.out.query;

import io.mateu.baton.controlplane.application.out.query.dto.LlmDto;
import io.mateu.baton.controlplane.application.out.query.dto.LlmRow;

public interface LlmQueryService extends QueryService<LlmDto, LlmRow, String> {
}
