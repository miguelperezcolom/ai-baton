package io.mateu.baton.commons.wsdl;

import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Between a model's JSON and a SOAP service's XML, both ways.
 *
 * <p>A model fills in one JSON object whose properties are the request element's children (for
 * document/literal wrapped, the operation's parameters), and is handed back the response element
 * as JSON. Neither side ever sees an envelope or a namespace prefix.
 */
public final class SoapCodec {

    private static final String WSSE = "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd";
    private static final String PASSWORD_TEXT = "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-username-token-profile-1.0#PasswordText";
    private static final String XSI = "http://www.w3.org/2001/XMLSchema-instance";

    private static final Set<String> INTEGERS = Set.of("int", "integer", "long", "short", "byte",
            "unsignedInt", "unsignedLong", "unsignedShort", "unsignedByte", "nonNegativeInteger",
            "nonPositiveInteger", "positiveInteger", "negativeInteger");
    private static final Set<String> NUMBERS = Set.of("decimal", "float", "double");

    private SoapCodec() {
    }

    // ── what the model is shown ──────────────────────────────────────────────────────────────

    /** The JSON Schema of the object a model fills in to call {@code operation}. */
    public static Map<String, Object> inputSchema(SoapOperation operation) {
        var input = operation.input();
        var schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        if (input == null) {
            schema.put("properties", Map.of());
            return schema;
        }
        if (input.isSimple()) {
            schema.put("properties", Map.of(input.name(), schemaOf(input, 0)));
            schema.put("required", List.of(input.name()));
            return schema;
        }
        var properties = new LinkedHashMap<String, Object>();
        var required = new ArrayList<String>();
        for (var child : input.children()) {
            properties.put(child.name(), schemaOf(child, 0));
            if (child.required()) {
                required.add(child.name());
            }
        }
        schema.put("properties", properties);
        schema.put("required", required);
        return schema;
    }

    private static Map<String, Object> schemaOf(XsdElement element, int depth) {
        var item = new LinkedHashMap<String, Object>();
        if (element.isSimple()) {
            var type = element.simpleType();
            item.put("type", "boolean".equals(type) ? "boolean"
                    : INTEGERS.contains(type) ? "integer"
                    : NUMBERS.contains(type) ? "number" : "string");
            switch (type) {
                case "date" -> item.put("format", "date");
                case "dateTime" -> item.put("format", "date-time");
                case "time" -> item.put("format", "time");
                default -> { }
            }
            if (!element.enumeration().isEmpty()) {
                item.put("enum", element.enumeration());
            }
        } else {
            item.put("type", "object");
            if (depth < 10 && !element.children().isEmpty()) {
                var properties = new LinkedHashMap<String, Object>();
                var required = new ArrayList<String>();
                for (var child : element.children()) {
                    properties.put(child.name(), schemaOf(child, depth + 1));
                    if (child.required()) {
                        required.add(child.name());
                    }
                }
                item.put("properties", properties);
                if (!required.isEmpty()) {
                    item.put("required", required);
                }
            }
        }
        if (element.documentation() != null) {
            item.put("description", element.documentation());
        }
        if (element.repeated()) {
            var array = new LinkedHashMap<String, Object>();
            array.put("type", "array");
            array.put("items", item);
            return array;
        }
        return item;
    }

    // ── the request ──────────────────────────────────────────────────────────────────────────

    /** A WS-Security UsernameToken, for services that authenticate in the SOAP header. */
    public record UsernameToken(String username, String password) {
    }

    /**
     * The whole envelope for one call.
     *
     * @param arguments what the model filled in, shaped by {@link #inputSchema(SoapOperation)}
     * @param token     a UsernameToken to put in the header, or null
     */
    public static String envelope(SoapOperation operation, Map<String, Object> arguments,
                                  UsernameToken token) {
        var args = arguments == null ? Map.<String, Object>of() : arguments;
        var prefixes = new LinkedHashMap<String, String>();
        var body = new StringBuilder();
        var input = operation.input();
        if (input != null) {
            Object value = input.isSimple() ? args.get(input.name()) : args;
            write(input, value, prefixes, body);
        }
        var env = operation.version().envelopeNamespace();
        var out = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>");
        out.append("<soap:Envelope xmlns:soap=\"").append(env).append('"');
        prefixes.forEach((ns, prefix) ->
                out.append(" xmlns:").append(prefix).append("=\"").append(escape(ns)).append('"'));
        out.append('>');
        if (token != null) {
            out.append("<soap:Header><wsse:Security soap:mustUnderstand=\"")
                    .append(operation.version() == SoapVersion.SOAP_11 ? "1" : "true")
                    .append("\" xmlns:wsse=\"").append(WSSE).append("\"><wsse:UsernameToken>")
                    .append("<wsse:Username>").append(escape(token.username())).append("</wsse:Username>")
                    .append("<wsse:Password Type=\"").append(PASSWORD_TEXT).append("\">")
                    .append(escape(token.password())).append("</wsse:Password>")
                    .append("</wsse:UsernameToken></wsse:Security></soap:Header>");
        }
        out.append("<soap:Body>").append(body).append("</soap:Body></soap:Envelope>");
        return out.toString();
    }

    private static void write(XsdElement element, Object value, Map<String, String> prefixes,
                              StringBuilder out) {
        if (value == null) {
            return;
        }
        if (element.repeated() && value instanceof List<?> list) {
            var single = element.withOccurs(element.required(), false);
            for (var item : list) {
                write(single, item, prefixes, out);
            }
            return;
        }
        var tag = element.namespace() == null || element.namespace().isEmpty() ? element.name()
                : prefixes.computeIfAbsent(element.namespace(), ns -> "ns" + prefixes.size())
                        + ":" + element.name();
        out.append('<').append(tag).append('>');
        if (element.isSimple() || element.children().isEmpty()) {
            if (value instanceof Map<?, ?> || value instanceof List<?>) {
                // An untyped element: the model passed structure. Its fields become elements.
                writeLoose(value, out);
            } else {
                out.append(escape(String.valueOf(value)));
            }
        } else if (value instanceof Map<?, ?> map) {
            for (var child : element.children()) {
                write(child, map.get(child.name()), prefixes, out);
            }
        } else {
            out.append(escape(String.valueOf(value)));
        }
        out.append("</").append(tag).append('>');
    }

    private static void writeLoose(Object value, StringBuilder out) {
        if (value instanceof Map<?, ?> map) {
            map.forEach((k, v) -> {
                var name = String.valueOf(k).replaceAll("[^A-Za-z0-9_.-]", "_");
                if (v instanceof List<?> list) {
                    for (var item : list) {
                        out.append('<').append(name).append('>');
                        writeLoose(item, out);
                        out.append("</").append(name).append('>');
                    }
                } else {
                    out.append('<').append(name).append('>');
                    writeLoose(v, out);
                    out.append("</").append(name).append('>');
                }
            });
        } else if (value != null) {
            out.append(escape(String.valueOf(value)));
        }
    }

    static String escape(String text) {
        if (text == null) {
            return "";
        }
        var out = new StringBuilder(text.length());
        for (var c : text.toCharArray()) {
            switch (c) {
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '&' -> out.append("&amp;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&apos;");
                default -> {
                    // Characters XML 1.0 cannot carry at all are dropped rather than sent broken.
                    if (c >= 0x20 || c == '\t' || c == '\n' || c == '\r') {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }

    // ── the response ─────────────────────────────────────────────────────────────────────────

    /**
     * What came back: a fault with its message, or the body's element as plain JSON values (maps,
     * lists, strings, null).
     */
    public record Response(boolean fault, String faultMessage, Object body) {
    }

    public static Response read(String xml) {
        var root = WsdlParser.parseXml(xml).getDocumentElement();
        if (!"Envelope".equals(root.getLocalName())) {
            throw new WsdlException("The service did not answer with a SOAP envelope.");
        }
        var body = WsdlParser.children(root).stream().filter(e -> "Body".equals(e.getLocalName()))
                .findFirst().orElseThrow(() -> new WsdlException("The SOAP answer has no Body."));
        var content = WsdlParser.children(body);
        if (content.isEmpty()) {
            return new Response(false, null, null);
        }
        var first = content.getFirst();
        if ("Fault".equals(first.getLocalName())) {
            return new Response(true, faultMessage(first), toJson(first));
        }
        var result = new LinkedHashMap<String, Object>();
        for (var element : content) {
            result.put(element.getLocalName(), toJson(element));
        }
        return new Response(false, null, result);
    }

    private static String faultMessage(Element fault) {
        for (var child : WsdlParser.children(fault)) {
            if ("faultstring".equals(child.getLocalName())) {
                return child.getTextContent().trim();
            }
            if ("Reason".equals(child.getLocalName())) {
                return child.getTextContent().trim();
            }
        }
        return fault.getTextContent().trim();
    }

    private static Object toJson(Element element) {
        if ("true".equals(element.getAttributeNS(XSI, "nil"))) {
            return null;
        }
        var children = WsdlParser.children(element);
        var attributes = new LinkedHashMap<String, Object>();
        var attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            var a = attrs.item(i);
            var ns = a.getNamespaceURI();
            if ("http://www.w3.org/2000/xmlns/".equals(ns) || XSI.equals(ns)) {
                continue;
            }
            attributes.put("@" + (a.getLocalName() != null ? a.getLocalName() : a.getNodeName()), a.getNodeValue());
        }
        if (children.isEmpty()) {
            var text = element.getTextContent();
            if (attributes.isEmpty()) {
                return text;
            }
            attributes.put("value", text);
            return attributes;
        }
        var out = new LinkedHashMap<String, Object>(attributes);
        for (var child : children) {
            var name = child.getLocalName();
            var value = toJson(child);
            if (out.containsKey(name)) {
                var existing = out.get(name);
                if (existing instanceof RepeatedValues list) {
                    list.add(value);
                } else {
                    var list = new RepeatedValues();
                    list.add(existing);
                    list.add(value);
                    out.put(name, list);
                }
            } else {
                out.put(name, value);
            }
        }
        return out;
    }

    /** A list made from repeated elements, told apart from a single element's value. */
    private static final class RepeatedValues extends ArrayList<Object> {
    }
}
