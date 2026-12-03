package io.mateu.baton.commons.wsdl;

/**
 * One operation a WSDL offers, with everything needed to call it.
 *
 * @param handle        how the catalogue refers to it: {@code Port/operation}
 * @param name          the operation's name
 * @param documentation the WSDL's own documentation of it, when it has some
 * @param version       SOAP 1.1 or 1.2, from the binding
 * @param soapAction    the binding's soapAction, possibly empty
 * @param endpoint      the port's address; the catalogue's base URL takes precedence over it
 * @param input         the element the request body carries (for rpc style, a wrapper named after
 *                      the operation holding its parts)
 * @param output        the element the response body carries, when the WSDL declares one
 */
public record SoapOperation(String handle, String name, String documentation, SoapVersion version,
                            String soapAction, String endpoint, XsdElement input, XsdElement output) {
}
