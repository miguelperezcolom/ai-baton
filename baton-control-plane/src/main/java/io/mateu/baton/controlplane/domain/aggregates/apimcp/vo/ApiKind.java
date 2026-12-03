package io.mateu.baton.controlplane.domain.aggregates.apimcp.vo;

/**
 * What kind of description an API is published with, and therefore how its operations are read and
 * how a call to one is made.
 *
 * <p>Both are served: REST from an OpenAPI 3 document, SOAP from a WSDL 1.1 (document/literal or
 * rpc/literal, SOAP 1.1 or 1.2).
 */
public enum ApiKind {
    /** An OpenAPI document. Operations are its path + method pairs. */
    REST,
    /** A WSDL. Operations are its SOAP port's operations, as {@code Port/operation}. */
    SOAP
}
