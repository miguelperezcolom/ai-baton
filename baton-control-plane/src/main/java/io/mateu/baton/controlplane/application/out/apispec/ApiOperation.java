package io.mateu.baton.controlplane.application.out.apispec;

import java.util.List;

/**
 * One operation as an API's own description declares it, before anybody decides to expose it.
 *
 * <p>{@code reference} is the durable handle — {@code GET /orders/{id}} for REST — and it is what
 * an ExposedTool records. {@code summary} is whatever the spec said, offered to the operator as a
 * starting point for a description and never used as one: a summary copied out of a spec is
 * written for someone reading the spec, not for a model deciding whether to call the thing.
 *
 * <p>{@code arguments} are the names of the arguments its tool takes, in the order the document gives
 * them: REST parameters (path, query, header) and {@code body} when it takes a request body; for
 * SOAP, the request element's children. What a flow step calling it fills in.
 */
public record ApiOperation(String reference, String operationId, String summary, List<String> arguments) {

    public ApiOperation {
        arguments = arguments == null ? List.of() : List.copyOf(arguments);
    }

    public ApiOperation(String reference, String operationId, String summary) {
        this(reference, operationId, summary, List.of());
    }
}
