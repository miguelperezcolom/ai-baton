package io.mateu.baton.commons.wsdl;

import java.util.List;
import java.util.Optional;

/** What a WSDL offers: its SOAP operations, from one service's SOAP port. */
public record WsdlDocument(String serviceName, String portName, List<SoapOperation> operations) {

    public WsdlDocument {
        operations = List.copyOf(operations);
    }

    public Optional<SoapOperation> operation(String handle) {
        return operations.stream().filter(o -> o.handle().equals(handle)).findFirst();
    }
}
