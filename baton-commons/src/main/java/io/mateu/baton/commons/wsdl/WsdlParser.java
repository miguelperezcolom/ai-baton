package io.mateu.baton.commons.wsdl;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * Reads a WSDL 1.1 document: its SOAP operations and the shapes of their messages.
 *
 * <p>Covers what services actually publish: document/literal (wrapped or bare) and rpc/literal,
 * SOAP 1.1 and 1.2 bindings, schemas inline in {@code wsdl:types} or pulled in with
 * {@code xsd:import} / {@code xsd:include} / {@code wsdl:import}, named and anonymous types,
 * {@code complexContent} extensions, enumerations. RPC/encoded is refused with a sentence: it is
 * deprecated by WS-I and its type system is not XML Schema's.
 *
 * <p>JDK only, no SOAP stack. Parsing is hardened: no DTDs, no external entities.
 *
 * <p>When a service has a SOAP 1.1 and a SOAP 1.2 port (the usual .NET pair), the 1.1 one is used:
 * it is the one every server answers.
 */
public final class WsdlParser {

    static final String WSDL = "http://schemas.xmlsoap.org/wsdl/";
    static final String SOAP11 = "http://schemas.xmlsoap.org/wsdl/soap/";
    static final String SOAP12 = "http://schemas.xmlsoap.org/wsdl/soap12/";
    static final String XSD = XMLConstants.W3C_XML_SCHEMA_NS_URI;

    /** A schema's types go this deep at most: enough for real messages, short of any cycle. */
    private static final int MAX_DEPTH = 10;
    /** How many documents one WSDL may pull in through imports and includes. */
    private static final int MAX_DOCUMENTS = 50;

    private final Function<URI, String> loader;
    private final List<Element> definitions = new ArrayList<>();
    private final List<Schema> schemas = new ArrayList<>();
    private final Set<String> loaded = new HashSet<>();

    private record Schema(Element element, String targetNamespace, boolean qualified, URI base) {
    }

    private WsdlParser(Function<URI, String> loader) {
        this.loader = loader;
    }

    /**
     * @param wsdl   the document
     * @param base   where it came from, to resolve relative imports; null for pasted content
     * @param loader fetches an imported document; null when imports cannot be followed
     */
    public static WsdlDocument parse(String wsdl, URI base, Function<URI, String> loader) {
        var parser = new WsdlParser(loader);
        parser.addWsdl(wsdl, base);
        return parser.read();
    }

    // ── loading ──────────────────────────────────────────────────────────────────────────────

    private void addWsdl(String xml, URI base) {
        var root = parseXml(xml).getDocumentElement();
        if (!WSDL.equals(root.getNamespaceURI()) || !"definitions".equals(root.getLocalName())) {
            if (XSD.equals(root.getNamespaceURI()) && "schema".equals(root.getLocalName())) {
                addSchema(root, base);
                return;
            }
            throw new WsdlException("This is not a WSDL 1.1 document (its root is <"
                    + root.getNodeName() + ">). WSDL 2.0 is not supported.");
        }
        definitions.add(root);
        for (var imp : children(root, WSDL, "import")) {
            follow(imp.getAttribute("location"), base, true);
        }
        for (var types : children(root, WSDL, "types")) {
            for (var schema : children(types, XSD, "schema")) {
                addSchema(schema, base);
            }
        }
    }

    private void addSchema(Element schema, URI base) {
        var tns = schema.getAttribute("targetNamespace");
        schemas.add(new Schema(schema, tns.isEmpty() ? null : tns,
                "qualified".equals(schema.getAttribute("elementFormDefault")), base));
        for (var name : List.of("import", "include", "redefine")) {
            for (var imp : children(schema, XSD, name)) {
                follow(imp.getAttribute("schemaLocation"), base, false);
            }
        }
    }

    private void follow(String location, URI base, boolean wsdl) {
        if (location == null || location.isBlank()) {
            return;
        }
        if (loader == null) {
            // Pasted or uploaded content: there is nowhere to resolve a relative location from.
            // The types it would have brought in are described as untyped objects instead.
            return;
        }
        URI uri;
        try {
            uri = base == null ? URI.create(location) : base.resolve(location);
        } catch (IllegalArgumentException e) {
            return;
        }
        if (!uri.isAbsolute() || !loaded.add(uri.toString())) {
            return;
        }
        if (loaded.size() > MAX_DOCUMENTS) {
            throw new WsdlException("This WSDL imports more than " + MAX_DOCUMENTS + " documents.");
        }
        String content;
        try {
            content = loader.apply(uri);
        } catch (RuntimeException e) {
            throw new WsdlException("Could not fetch " + uri + ", which the WSDL imports: "
                    + e.getMessage(), e);
        }
        if (wsdl) {
            addWsdl(content, uri);
        } else {
            addSchema(parseXml(content).getDocumentElement(), uri);
        }
    }

    // ── services, bindings, operations ───────────────────────────────────────────────────────

    private WsdlDocument read() {
        Element chosenPort = null;
        Element chosenService = null;
        SoapVersion chosenVersion = null;
        for (var definition : definitions) {
            for (var service : children(definition, WSDL, "service")) {
                for (var port : children(service, WSDL, "port")) {
                    var version = !children(port, SOAP11, "address").isEmpty() ? SoapVersion.SOAP_11
                            : !children(port, SOAP12, "address").isEmpty() ? SoapVersion.SOAP_12 : null;
                    if (version == null) {
                        continue; // an HTTP GET/POST binding: not SOAP
                    }
                    if (chosenPort == null || (chosenVersion == SoapVersion.SOAP_12 && version == SoapVersion.SOAP_11)) {
                        chosenPort = port;
                        chosenService = service;
                        chosenVersion = version;
                    }
                }
            }
        }
        if (chosenPort == null) {
            throw new WsdlException("This WSDL declares no SOAP port (no <service> with a "
                    + "soap:address).");
        }
        var soapNs = chosenVersion == SoapVersion.SOAP_11 ? SOAP11 : SOAP12;
        var address = children(chosenPort, soapNs, "address").getFirst().getAttribute("location");
        var binding = global(WSDL, "binding", qname(chosenPort, chosenPort.getAttribute("binding")));
        if (binding == null) {
            throw new WsdlException("The binding of port " + chosenPort.getAttribute("name")
                    + " is not in the WSDL.");
        }
        var bindingStyle = children(binding, soapNs, "binding").stream()
                .map(b -> b.getAttribute("style")).filter(s -> !s.isEmpty()).findFirst().orElse("document");
        var portType = global(WSDL, "portType", qname(binding, binding.getAttribute("type")));
        if (portType == null) {
            throw new WsdlException("The port type of binding " + binding.getAttribute("name")
                    + " is not in the WSDL.");
        }

        var operations = new ArrayList<SoapOperation>();
        for (var bindingOp : children(binding, WSDL, "operation")) {
            var name = bindingOp.getAttribute("name");
            var soapOp = children(bindingOp, soapNs, "operation").stream().findFirst().orElse(null);
            var action = soapOp == null ? "" : soapOp.getAttribute("soapAction");
            var style = soapOp != null && !soapOp.getAttribute("style").isEmpty()
                    ? soapOp.getAttribute("style") : bindingStyle;
            var abstractOp = children(portType, WSDL, "operation").stream()
                    .filter(o -> name.equals(o.getAttribute("name"))).findFirst().orElse(null);
            if (abstractOp == null) {
                continue;
            }
            var inputBody = body(bindingOp, "input", soapNs);
            if (inputBody != null && "encoded".equals(inputBody.getAttribute("use"))) {
                throw new WsdlException("Operation " + name + " uses rpc/encoded, which is not "
                        + "supported (it is deprecated by WS-I). Only literal bindings are.");
            }
            var input = message(abstractOp, "input", name, style, inputBody, false);
            var output = message(abstractOp, "output", name + "Response", style,
                    body(bindingOp, "output", soapNs), true);
            var handle = chosenPort.getAttribute("name") + "/" + name;
            operations.add(new SoapOperation(handle, name, documentation(abstractOp),
                    chosenVersion, action, address, input, output));
        }
        if (operations.isEmpty()) {
            throw new WsdlException("The SOAP binding of this WSDL declares no operations.");
        }
        return new WsdlDocument(chosenService.getAttribute("name"),
                chosenPort.getAttribute("name"), operations);
    }

    private Element body(Element bindingOp, String direction, String soapNs) {
        for (var d : children(bindingOp, WSDL, direction)) {
            var bodies = children(d, soapNs, "body");
            if (!bodies.isEmpty()) {
                return bodies.getFirst();
            }
        }
        return null;
    }

    /**
     * The element a message puts in the SOAP body. Document style: the single part's element (or
     * a wrapper for several). RPC style: a wrapper named after the operation, in the namespace the
     * binding names, holding one unqualified child per part.
     */
    private XsdElement message(Element abstractOp, String direction, String wrapperName,
                               String style, Element body, boolean optional) {
        var refs = children(abstractOp, WSDL, direction);
        if (refs.isEmpty()) {
            return null;
        }
        var ref = refs.getFirst();
        var message = global(WSDL, "message", qname(ref, ref.getAttribute("message")));
        if (message == null) {
            if (optional) {
                return null;
            }
            throw new WsdlException("The message of operation " + wrapperName + " is not in the WSDL.");
        }
        var parts = children(message, WSDL, "part");
        if ("rpc".equals(style)) {
            var ns = body == null ? null : body.getAttribute("namespace");
            var children = new ArrayList<XsdElement>();
            for (var part : parts) {
                children.add(partElement(part, null));
            }
            return new XsdElement(wrapperName, ns == null || ns.isEmpty() ? null : ns, true, false,
                    null, null, children, null);
        }
        var elements = new ArrayList<XsdElement>();
        for (var part : parts) {
            elements.add(partElement(part, null));
        }
        if (elements.size() == 1) {
            return elements.getFirst();
        }
        return new XsdElement(wrapperName, null, true, false, null, null, elements, null);
    }

    private XsdElement partElement(Element part, String namespace) {
        var name = part.getAttribute("name");
        if (!part.getAttribute("element").isEmpty()) {
            var q = qname(part, part.getAttribute("element"));
            var global = schemaGlobal("element", q);
            if (global == null) {
                return untyped(q.local(), q.ns(), true);
            }
            return element(global.element(), global.schema(), true, 0);
        }
        var type = qname(part, part.getAttribute("type"));
        return typed(name, namespace, type, part, true, false, 0, null);
    }

    // ── XML Schema ───────────────────────────────────────────────────────────────────────────

    private record Located(Element element, Schema schema) {
    }

    private record QName(String ns, String local) {
    }

    private XsdElement element(Element el, Schema schema, boolean global, int depth) {
        var required = !"0".equals(el.getAttribute("minOccurs"));
        var max = el.getAttribute("maxOccurs");
        var repeated = "unbounded".equals(max) || (!max.isEmpty() && !"1".equals(max) && !"0".equals(max));
        if (!el.getAttribute("ref").isEmpty()) {
            var q = qname(el, el.getAttribute("ref"));
            var target = schemaGlobal("element", q);
            var resolved = target == null ? untyped(q.local(), q.ns(), required)
                    : element(target.element(), target.schema(), true, depth + 1);
            return resolved.withOccurs(required, repeated);
        }
        var name = el.getAttribute("name");
        var qualified = global || "qualified".equals(el.getAttribute("form"))
                || (el.getAttribute("form").isEmpty() && schema.qualified());
        var ns = qualified ? schema.targetNamespace() : null;
        var doc = documentation(el);
        if (depth > MAX_DEPTH) {
            return untyped(name, ns, required).withOccurs(required, repeated);
        }
        if (!el.getAttribute("type").isEmpty()) {
            return typed(name, ns, qname(el, el.getAttribute("type")), el, required, repeated, depth, doc);
        }
        var complex = children(el, XSD, "complexType");
        if (!complex.isEmpty()) {
            return new XsdElement(name, ns, required, repeated, null, null,
                    content(complex.getFirst(), schema, depth + 1), doc);
        }
        var simple = children(el, XSD, "simpleType");
        if (!simple.isEmpty()) {
            var s = simpleType(simple.getFirst(), depth + 1);
            return new XsdElement(name, ns, required, repeated, s.base(), s.values(), null, doc);
        }
        // No type at all is xs:anyType: let the model pass text.
        return new XsdElement(name, ns, required, repeated, "string", null, null, doc);
    }

    private XsdElement typed(String name, String ns, QName type, Element context, boolean required,
                             boolean repeated, int depth, String doc) {
        if (XSD.equals(type.ns())) {
            return new XsdElement(name, ns, required, repeated,
                    "anyType".equals(type.local()) ? "string" : type.local(), null, null, doc);
        }
        var complex = schemaGlobal("complexType", type);
        if (complex != null) {
            return new XsdElement(name, ns, required, repeated, null, null,
                    content(complex.element(), complex.schema(), depth + 1),
                    doc != null ? doc : documentation(complex.element()));
        }
        var simple = schemaGlobal("simpleType", type);
        if (simple != null) {
            var s = simpleType(simple.element(), depth + 1);
            return new XsdElement(name, ns, required, repeated, s.base(), s.values(), null, doc);
        }
        return untyped(name, ns, required).withOccurs(required, repeated);
    }

    private record Simple(String base, List<String> values) {
    }

    private Simple simpleType(Element simpleType, int depth) {
        var restriction = children(simpleType, XSD, "restriction");
        if (restriction.isEmpty() || depth > MAX_DEPTH) {
            return new Simple("string", List.of()); // list and union: text
        }
        var r = restriction.getFirst();
        var values = children(r, XSD, "enumeration").stream().map(e -> e.getAttribute("value")).toList();
        var base = qname(r, r.getAttribute("base"));
        if (XSD.equals(base.ns())) {
            return new Simple(base.local(), values);
        }
        var parent = schemaGlobal("simpleType", base);
        if (parent == null) {
            return new Simple("string", values);
        }
        var inherited = simpleType(parent.element(), depth + 1);
        return new Simple(inherited.base(), values.isEmpty() ? inherited.values() : values);
    }

    /** The elements a complex type contains, its base type's first. */
    private List<XsdElement> content(Element complexType, Schema schema, int depth) {
        var out = new ArrayList<XsdElement>();
        if (depth > MAX_DEPTH) {
            return out;
        }
        for (var cc : children(complexType, XSD, "complexContent")) {
            for (var derivation : children(cc)) {
                if ("extension".equals(derivation.getLocalName())) {
                    var base = qname(derivation, derivation.getAttribute("base"));
                    var parent = XSD.equals(base.ns()) ? null : schemaGlobal("complexType", base);
                    if (parent != null) {
                        out.addAll(content(parent.element(), parent.schema(), depth + 1));
                    }
                }
                particles(derivation, schema, depth, false, out);
            }
        }
        for (var sc : children(complexType, XSD, "simpleContent")) {
            // Text with attributes: the text is what a model fills in.
            out.add(new XsdElement("value", null, true, false, "string", null, null,
                    "The element's text content"));
        }
        particles(complexType, schema, depth, false, out);
        return out;
    }

    private void particles(Element parent, Schema schema, int depth, boolean optional, List<XsdElement> out) {
        for (var child : children(parent)) {
            if (!XSD.equals(child.getNamespaceURI())) {
                continue;
            }
            switch (child.getLocalName()) {
                case "sequence", "all" -> particles(child, schema, depth,
                        optional || "0".equals(child.getAttribute("minOccurs")), out);
                // One of the choices is sent; each is therefore optional for the model.
                case "choice" -> particles(child, schema, depth, true, out);
                case "group" -> {
                    var q = qname(child, child.getAttribute("ref"));
                    var group = schemaGlobal("group", q);
                    if (group != null) {
                        particles(group.element(), group.schema(), depth + 1, optional, out);
                    }
                }
                case "element" -> {
                    var e = element(child, schema, false, depth + 1);
                    out.add(optional ? e.withOccurs(false, e.repeated()) : e);
                }
                default -> { /* any, attribute, annotation: not part of what is sent */ }
            }
        }
    }

    private XsdElement untyped(String name, String ns, boolean required) {
        // A type this parser could not see (an import it could not follow): an empty complex
        // element, described to the model as an object it may fill freely.
        return new XsdElement(name, ns, required, false, null, null, null,
                "Its type is not in the WSDL as given");
    }

    // ── lookups and DOM helpers ──────────────────────────────────────────────────────────────

    private Element global(String ns, String kind, QName name) {
        for (var definition : definitions) {
            var tns = definition.getAttribute("targetNamespace");
            if (!name.ns().equals(tns) && !(name.ns().isEmpty() && tns.isEmpty())) {
                continue;
            }
            for (var candidate : children(definition, ns, kind)) {
                if (name.local().equals(candidate.getAttribute("name"))) {
                    return candidate;
                }
            }
        }
        // Lenient: many WSDLs get their own prefixes wrong. A unique local-name match will do.
        Element only = null;
        for (var definition : definitions) {
            for (var candidate : children(definition, ns, kind)) {
                if (name.local().equals(candidate.getAttribute("name"))) {
                    if (only != null) {
                        return null;
                    }
                    only = candidate;
                }
            }
        }
        return only;
    }

    private Located schemaGlobal(String kind, QName name) {
        for (var schema : schemas) {
            var tns = schema.targetNamespace() == null ? "" : schema.targetNamespace();
            if (!tns.equals(name.ns())) {
                continue;
            }
            for (var candidate : children(schema.element(), XSD, kind)) {
                if (name.local().equals(candidate.getAttribute("name"))) {
                    return new Located(candidate, schema);
                }
            }
        }
        return null;
    }

    private static QName qname(Element context, String value) {
        if (value == null || value.isEmpty()) {
            return new QName("", "");
        }
        var colon = value.indexOf(':');
        var prefix = colon < 0 ? null : value.substring(0, colon);
        var local = colon < 0 ? value : value.substring(colon + 1);
        var ns = context.lookupNamespaceURI(prefix);
        return new QName(ns == null ? "" : ns, local);
    }

    private static String documentation(Element el) {
        for (var child : children(el)) {
            if ("documentation".equals(child.getLocalName())) {
                var text = child.getTextContent().trim().replaceAll("\\s+", " ");
                return text.isEmpty() ? null : text;
            }
            if ("annotation".equals(child.getLocalName())) {
                var doc = documentation(child);
                if (doc != null) {
                    return doc;
                }
            }
        }
        return null;
    }

    static List<Element> children(Element parent) {
        var out = new ArrayList<Element>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e) {
                out.add(e);
            }
        }
        return out;
    }

    static List<Element> children(Element parent, String ns, String localName) {
        var out = new ArrayList<Element>();
        for (var e : children(parent)) {
            if (localName.equals(e.getLocalName()) && ns.equals(e.getNamespaceURI())) {
                out.add(e);
            }
        }
        return out;
    }

    /** Namespace-aware and closed to DTDs and external entities: a WSDL comes from elsewhere. */
    static Document parseXml(String xml) {
        try {
            var factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            var builder = factory.newDocumentBuilder();
            builder.setErrorHandler(null);
            return builder.parse(new InputSource(new StringReader(xml)));
        } catch (Exception e) {
            throw new WsdlException("Not well-formed XML: " + e.getMessage(), e);
        }
    }
}
