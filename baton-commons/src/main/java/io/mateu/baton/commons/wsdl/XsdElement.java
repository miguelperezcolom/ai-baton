package io.mateu.baton.commons.wsdl;

import java.util.List;

/**
 * One XML element as a WSDL's schema describes it, reduced to what building a request and
 * describing it to a model need.
 *
 * @param name          the local name
 * @param namespace     the namespace it is written in, or null for an unqualified element
 * @param required      minOccurs above 0
 * @param repeated      maxOccurs above 1 or unbounded
 * @param simpleType    the XML Schema built-in type of a simple element (its local name: string,
 *                      int, dateTime…); null for a complex one
 * @param enumeration   the allowed values of a simple element, when its type restricts them
 * @param children      the elements a complex one contains, in document order
 * @param documentation the schema's own annotation, when it has one
 */
public record XsdElement(String name, String namespace, boolean required, boolean repeated,
                         String simpleType, List<String> enumeration, List<XsdElement> children,
                         String documentation) {

    public XsdElement {
        enumeration = enumeration == null ? List.of() : List.copyOf(enumeration);
        children = children == null ? List.of() : List.copyOf(children);
    }

    public boolean isSimple() {
        return simpleType != null;
    }

    XsdElement withOccurs(boolean required, boolean repeated) {
        return new XsdElement(name, namespace, required, repeated, simpleType, enumeration, children,
                documentation);
    }
}
