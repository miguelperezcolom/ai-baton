package io.mateu.baton.commons.state;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * The state an agent declares (see STATEFUL-CHAT-PLAN.md): typed fields the model reads every turn
 * and changes through {@code update_state}, each lasting for the conversation or for the user.
 *
 * <p>The same class reads the declaration where it is written (the control plane: console and
 * GitOps) and where it is used (the agent runtime), so what one accepts the other understands. It
 * works on plain maps, lists, strings and numbers, as YAML and JSON parsers give them:
 *
 * <pre>
 * destination: {type: string, description: City or hotel}
 * nights:      {type: integer, min: 1, max: 30}
 * board:       {type: enum, values: [RO, BB, HB, FB]}
 * tags:        {type: list, items: string, max: 5}
 * language:    {type: string, scope: user}
 * </pre>
 */
public record StateDefinition(List<Field> fields) {

    public static final int MAX_FIELDS = 50;
    public static final int MAX_DESCRIPTION = 500;
    public static final int MAX_VALUES = 100;
    public static final int MAX_STRING = 4_000;
    public static final int MAX_LIST = 200;
    private static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,63}");
    private static final Set<String> KEYS = Set.of("type", "description", "scope", "min", "max", "maxLength",
            "values", "pattern", "items");

    public enum Type {
        STRING, INTEGER, NUMBER, BOOLEAN, DATE, DATETIME, ENUM, LIST;

        String json() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public enum Scope { CONVERSATION, USER }

    /**
     * @param min        for numbers the least value; for a list its least size
     * @param max        for numbers the greatest value; for a list its greatest size
     * @param items      for a list: the type of its items (not a list)
     * @param values     for an enum, or a list of enum items: the values allowed
     */
    public record Field(String name, Type type, String description, Scope scope, Double min, Double max,
                        Integer maxLength, List<String> values, String pattern, Type items) {
    }

    public StateDefinition {
        fields = fields == null ? List.of() : List.copyOf(fields);
    }

    public static StateDefinition empty() {
        return new StateDefinition(List.of());
    }

    public boolean isEmpty() {
        return fields.isEmpty();
    }

    public List<Field> fields(Scope scope) {
        return fields.stream().filter(f -> f.scope() == scope).toList();
    }

    public Field field(String name) {
        return fields.stream().filter(f -> f.name().equals(name)).findFirst().orElse(null);
    }

    // ---- the declaration ---------------------------------------------------------------------

    /**
     * Reads a declaration, refusing what it cannot honour with the field and the reason.
     *
     * @throws IllegalArgumentException e.g. {@code state.nights: min 5 is greater than max 3}
     */
    public static StateDefinition parse(Map<String, ?> raw) {
        if (raw == null || raw.isEmpty()) {
            return empty();
        }
        if (raw.size() > MAX_FIELDS) {
            throw invalid("state", "at most " + MAX_FIELDS + " fields, not " + raw.size());
        }
        var fields = new ArrayList<Field>();
        for (var e : raw.entrySet()) {
            var name = e.getKey();
            if (name == null || !NAME.matcher(name).matches()) {
                throw invalid("state." + name, "a field name is a letter, then letters, digits or _ (up to 64)");
            }
            fields.add(field(name, e.getValue()));
        }
        return new StateDefinition(fields);
    }

    private static Field field(String name, Object spec) {
        var where = "state." + name;
        Map<?, ?> m;
        if (spec instanceof String s) {
            m = Map.of("type", s);  // nights: integer
        } else if (spec instanceof Map<?, ?> map) {
            m = map;
        } else {
            throw invalid(where, "a type (string, integer…) or {type: …, …}");
        }
        for (var key : m.keySet()) {
            if (!KEYS.contains(String.valueOf(key))) {
                throw invalid(where, "unknown key '" + key + "' (" + String.join(", ", KEYS.stream().sorted().toList()) + ")");
            }
        }
        var type = type(where, m.get("type"), true);
        var description = text(where, "description", m.get("description"));
        if (description != null && description.length() > MAX_DESCRIPTION) {
            throw invalid(where, "description longer than " + MAX_DESCRIPTION + " characters");
        }
        var scopeText = text(where, "scope", m.get("scope"));
        Scope scope;
        try {
            scope = scopeText == null ? Scope.CONVERSATION : Scope.valueOf(scopeText.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw invalid(where, "scope is conversation or user, not '" + scopeText + "'");
        }
        var min = number(where, "min", m.get("min"));
        var max = number(where, "max", m.get("max"));
        var maxLength = m.get("maxLength") == null ? null : integer(where, "maxLength", m.get("maxLength"));
        var values = values(where, m.get("values"));
        var pattern = text(where, "pattern", m.get("pattern"));
        var items = type(where, m.get("items"), false);

        var numeric = type == Type.INTEGER || type == Type.NUMBER || type == Type.LIST;
        if ((min != null || max != null) && !numeric) {
            throw invalid(where, "min and max are for integer, number and list fields");
        }
        if (min != null && max != null && min > max) {
            throw invalid(where, "min " + fmt(min) + " is greater than max " + fmt(max));
        }
        if (type == Type.LIST && min != null && min < 0) {
            throw invalid(where, "a list's min size cannot be negative");
        }
        if (maxLength != null && (maxLength < 1 || maxLength > MAX_STRING)) {
            throw invalid(where, "maxLength is between 1 and " + MAX_STRING);
        }
        var stringy = type == Type.STRING || (type == Type.LIST && items == Type.STRING);
        if ((maxLength != null || pattern != null) && !stringy) {
            throw invalid(where, "maxLength and pattern are for strings");
        }
        if (pattern != null) {
            try {
                Pattern.compile(pattern);
            } catch (PatternSyntaxException e) {
                throw invalid(where, "pattern is not a valid regular expression: " + e.getDescription());
            }
        }
        var enumy = type == Type.ENUM || (type == Type.LIST && items == Type.ENUM);
        if (enumy && values.isEmpty()) {
            throw invalid(where, "an enum needs its values: values: [A, B]");
        }
        if (!enumy && !values.isEmpty()) {
            throw invalid(where, "values are for enum fields");
        }
        if (type == Type.LIST && items == null) {
            throw invalid(where, "a list needs the type of its items: items: string");
        }
        if (type != Type.LIST && items != null) {
            throw invalid(where, "items is for list fields");
        }
        if (items == Type.LIST) {
            throw invalid(where, "a list of lists is not supported");
        }
        return new Field(name, type, description, scope, min, max, maxLength, values, pattern, items);
    }

    /** The declaration as YAML and JSON write it: what {@link #parse} reads back. */
    public Map<String, Object> toMap() {
        var out = new LinkedHashMap<String, Object>();
        for (var f : fields) {
            var m = new LinkedHashMap<String, Object>();
            m.put("type", f.type().json());
            if (f.items() != null) {
                m.put("items", f.items().json());
            }
            if (f.description() != null) {
                m.put("description", f.description());
            }
            if (f.scope() == Scope.USER) {
                m.put("scope", "user");
            }
            if (f.min() != null) {
                m.put("min", plain(f.min()));
            }
            if (f.max() != null) {
                m.put("max", plain(f.max()));
            }
            if (f.maxLength() != null) {
                m.put("maxLength", f.maxLength());
            }
            if (!f.values().isEmpty()) {
                m.put("values", f.values());
            }
            if (f.pattern() != null) {
                m.put("pattern", f.pattern());
            }
            out.put(f.name(), m);
        }
        return out;
    }

    // ---- values ------------------------------------------------------------------------------

    /**
     * The JSON Schema of {@code update_state}'s arguments: every field optional, and {@code null}
     * clears one.
     */
    public Map<String, Object> updateSchema() {
        var properties = new LinkedHashMap<String, Object>();
        for (var f : fields) {
            var schema = schema(f.type(), f, f.values());
            var described = new LinkedHashMap<String, Object>(schema);
            var text = new StringBuilder(f.description() == null ? f.name() : f.description());
            text.append(f.scope() == Scope.USER ? " (kept for this user across conversations)" : "");
            text.append(". null clears it.");
            described.put("description", text.toString());
            var nullable = new LinkedHashMap<String, Object>(described);
            nullable.put("type", List.of(schema.get("type"), "null"));
            properties.put(f.name(), nullable);
        }
        var out = new LinkedHashMap<String, Object>();
        out.put("type", "object");
        out.put("properties", properties);
        out.put("additionalProperties", false);
        return out;
    }

    private static Map<String, Object> schema(Type type, Field f, List<String> values) {
        var m = new LinkedHashMap<String, Object>();
        switch (type) {
            case STRING -> {
                m.put("type", "string");
                if (f.maxLength() != null) {
                    m.put("maxLength", f.maxLength());
                }
                if (f.pattern() != null) {
                    m.put("pattern", f.pattern());
                }
            }
            case INTEGER, NUMBER -> {
                m.put("type", type == Type.INTEGER ? "integer" : "number");
                if (f.min() != null) {
                    m.put("minimum", plain(f.min()));
                }
                if (f.max() != null) {
                    m.put("maximum", plain(f.max()));
                }
            }
            case BOOLEAN -> m.put("type", "boolean");
            case DATE -> {
                m.put("type", "string");
                m.put("format", "date");
            }
            case DATETIME -> {
                m.put("type", "string");
                m.put("format", "date-time");
            }
            case ENUM -> {
                m.put("type", "string");
                m.put("enum", values);
            }
            case LIST -> {
                m.put("type", "array");
                var item = new Field(f.name(), f.items(), null, f.scope(), null, null, f.maxLength(), values,
                        f.pattern(), null);
                m.put("items", schema(f.items(), item, values));
                if (f.min() != null) {
                    m.put("minItems", f.min().intValue());
                }
                if (f.max() != null) {
                    m.put("maxItems", f.max().intValue());
                }
            }
        }
        return m;
    }

    /** What an {@code update_state} call changes, or why it is refused (nothing is applied then). */
    public record Update(Map<String, Object> conversation, Map<String, Object> user, List<String> errors) {

        public boolean valid() {
            return errors.isEmpty();
        }
    }

    /**
     * Checks an update against the declaration and puts each value in its normal form: integers
     * as {@code Long}, numbers as {@code Double}, dates as {@code yyyy-MM-dd}, date-times as ISO-8601
     * with offset. A {@code null} value clears the field. Unknown fields are errors.
     */
    public Update check(Map<String, ?> changes) {
        var conversation = new LinkedHashMap<String, Object>();
        var user = new LinkedHashMap<String, Object>();
        var errors = new ArrayList<String>();
        if (changes == null) {
            return new Update(conversation, user, errors);
        }
        for (var e : changes.entrySet()) {
            var f = field(e.getKey());
            if (f == null) {
                errors.add(e.getKey() + ": not a field of this agent's state ("
                        + String.join(", ", fields.stream().map(Field::name).toList()) + ")");
                continue;
            }
            try {
                var value = e.getValue() == null ? null : normal(f, f.type(), e.getValue());
                (f.scope() == Scope.USER ? user : conversation).put(f.name(), value);
            } catch (IllegalArgumentException ex) {
                errors.add(f.name() + ": " + ex.getMessage());
            }
        }
        return new Update(conversation, user, errors);
    }

    private static Object normal(Field f, Type type, Object v) {
        return switch (type) {
            case STRING -> {
                var s = string(v);
                if (s.length() > (f.maxLength() != null ? f.maxLength() : MAX_STRING)) {
                    throw new IllegalArgumentException("longer than " + (f.maxLength() != null ? f.maxLength() : MAX_STRING)
                            + " characters");
                }
                if (f.pattern() != null && !Pattern.compile(f.pattern()).matcher(s).matches()) {
                    throw new IllegalArgumentException("'" + s + "' does not match " + f.pattern());
                }
                yield s;
            }
            case INTEGER -> {
                long n;
                if (v instanceof Number num && num.doubleValue() == Math.rint(num.doubleValue())) {
                    n = num.longValue();
                } else if (v instanceof String s && s.strip().matches("-?\\d{1,18}")) {
                    n = Long.parseLong(s.strip());
                } else {
                    throw new IllegalArgumentException("'" + v + "' is not a whole number");
                }
                bounds(f, n);
                yield n;
            }
            case NUMBER -> {
                double n;
                if (v instanceof Number num) {
                    n = num.doubleValue();
                } else {
                    try {
                        n = Double.parseDouble(string(v).strip());
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("'" + v + "' is not a number");
                    }
                }
                if (Double.isNaN(n) || Double.isInfinite(n)) {
                    throw new IllegalArgumentException("'" + v + "' is not a number");
                }
                bounds(f, n);
                yield n;
            }
            case BOOLEAN -> {
                if (v instanceof Boolean b) {
                    yield b;
                }
                var s = string(v).strip().toLowerCase(Locale.ROOT);
                if (s.equals("true") || s.equals("false")) {
                    yield Boolean.parseBoolean(s);
                }
                throw new IllegalArgumentException("'" + v + "' is not true or false");
            }
            case DATE -> {
                try {
                    yield LocalDate.parse(string(v).strip()).toString();
                } catch (DateTimeParseException e) {
                    throw new IllegalArgumentException("'" + v + "' is not a date (yyyy-MM-dd)");
                }
            }
            case DATETIME -> {
                try {
                    yield OffsetDateTime.parse(string(v).strip()).toString();
                } catch (DateTimeParseException e) {
                    throw new IllegalArgumentException("'" + v + "' is not a date-time with its offset (2026-05-03T10:00:00+02:00)");
                }
            }
            case ENUM -> {
                var s = string(v).strip();
                if (!f.values().contains(s)) {
                    throw new IllegalArgumentException("'" + s + "' is not one of " + f.values());
                }
                yield s;
            }
            case LIST -> {
                if (!(v instanceof List<?> list)) {
                    throw new IllegalArgumentException("a list is expected");
                }
                int least = f.min() == null ? 0 : f.min().intValue();
                int most = f.max() == null ? MAX_LIST : Math.min(MAX_LIST, f.max().intValue());
                if (list.size() < least || list.size() > most) {
                    throw new IllegalArgumentException(list.size() + " items, between " + least + " and " + most
                            + " expected");
                }
                var item = new Field(f.name(), f.items(), null, f.scope(), null, null, f.maxLength(), f.values(),
                        f.pattern(), null);
                var out = new ArrayList<Object>(list.size());
                for (var x : list) {
                    if (x == null) {
                        throw new IllegalArgumentException("a list item cannot be null");
                    }
                    out.add(normal(item, f.items(), x));
                }
                yield List.copyOf(out);
            }
        };
    }

    private static void bounds(Field f, double n) {
        if (f.min() != null && n < f.min()) {
            throw new IllegalArgumentException(fmt(n) + " is less than " + fmt(f.min()));
        }
        if (f.max() != null && n > f.max()) {
            throw new IllegalArgumentException(fmt(n) + " is more than " + fmt(f.max()));
        }
    }

    // ---- helpers -----------------------------------------------------------------------------

    private static String string(Object v) {
        if (v instanceof String s) {
            return s;
        }
        if (v instanceof Number || v instanceof Boolean) {
            return String.valueOf(v);
        }
        throw new IllegalArgumentException("a single value is expected, not " + (v instanceof List ? "a list" : "an object"));
    }

    private static Type type(String where, Object v, boolean required) {
        if (v == null) {
            if (required) {
                throw invalid(where, "type is required: string, integer, number, boolean, date, datetime, enum or list");
            }
            return null;
        }
        try {
            return Type.valueOf(String.valueOf(v).strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw invalid(where, "unknown type '" + v + "': string, integer, number, boolean, date, datetime, enum or list");
        }
    }

    private static String text(String where, String key, Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Map || v instanceof List) {
            throw invalid(where, key + " is text");
        }
        var s = String.valueOf(v).strip();
        return s.isEmpty() ? null : s;
    }

    private static Double number(String where, String key, Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(v).strip());
        } catch (NumberFormatException e) {
            throw invalid(where, key + " is a number");
        }
    }

    private static Integer integer(String where, String key, Object v) {
        var d = number(where, key, v);
        if (d != Math.rint(d)) {
            throw invalid(where, key + " is a whole number");
        }
        return d.intValue();
    }

    private static List<String> values(String where, Object v) {
        if (v == null) {
            return List.of();
        }
        if (!(v instanceof List<?> list)) {
            throw invalid(where, "values is a list: values: [A, B]");
        }
        if (list.size() > MAX_VALUES) {
            throw invalid(where, "at most " + MAX_VALUES + " values");
        }
        var out = new ArrayList<String>();
        for (var x : list) {
            if (x == null || x instanceof Map || x instanceof List) {
                throw invalid(where, "each value is a single word or number");
            }
            var s = String.valueOf(x).strip();
            if (!s.isEmpty() && !out.contains(s)) {
                out.add(s);
            }
        }
        return List.copyOf(out);
    }

    private static Object plain(double d) {
        return d == Math.rint(d) && Math.abs(d) < 1e15 ? (Object) (long) d : (Object) d;
    }

    private static String fmt(double d) {
        return String.valueOf(plain(d));
    }

    private static IllegalArgumentException invalid(String where, String why) {
        return new IllegalArgumentException(where + ": " + why);
    }
}
