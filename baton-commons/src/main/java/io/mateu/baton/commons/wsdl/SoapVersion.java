package io.mateu.baton.commons.wsdl;

/** The two SOAP versions, with what differs on the wire between them. */
public enum SoapVersion {
    SOAP_11("http://schemas.xmlsoap.org/soap/envelope/", "text/xml; charset=utf-8"),
    SOAP_12("http://www.w3.org/2003/05/soap-envelope", "application/soap+xml; charset=utf-8");

    private final String envelopeNamespace;
    private final String contentType;

    SoapVersion(String envelopeNamespace, String contentType) {
        this.envelopeNamespace = envelopeNamespace;
        this.contentType = contentType;
    }

    public String envelopeNamespace() {
        return envelopeNamespace;
    }

    /** SOAP 1.2 carries the action inside the content type; 1.1 sends a SOAPAction header. */
    public String contentType(String soapAction) {
        if (this == SOAP_12 && soapAction != null && !soapAction.isBlank()) {
            return contentType + "; action=\"" + soapAction + "\"";
        }
        return contentType;
    }
}
