package io.mateu.baton.commons.wsdl;

/** A WSDL that cannot be read or used, said in a sentence an operator can act on. */
public class WsdlException extends RuntimeException {
    public WsdlException(String message) {
        super(message);
    }

    public WsdlException(String message, Throwable cause) {
        super(message, cause);
    }
}
