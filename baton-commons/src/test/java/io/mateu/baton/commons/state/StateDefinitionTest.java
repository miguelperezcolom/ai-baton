package io.mateu.baton.commons.state;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StateDefinitionTest {

    static Map<String, Object> booking() {
        var m = new LinkedHashMap<String, Object>();
        m.put("destination", Map.of("type", "string", "description", "City or hotel", "maxLength", 100));
        m.put("checkIn", "date");
        m.put("nights", Map.of("type", "integer", "min", 1, "max", 30));
        m.put("budget", Map.of("type", "number", "min", 0));
        m.put("board", Map.of("type", "enum", "values", List.of("RO", "BB", "HB", "FB")));
        m.put("confirmed", "boolean");
        m.put("tags", Map.of("type", "list", "items", "string", "max", 3));
        m.put("language", Map.of("type", "string", "scope", "user", "pattern", "[a-z]{2}"));
        return m;
    }

    @Test
    void reads_a_declaration_and_writes_it_back() {
        var state = StateDefinition.parse(booking());
        assertEquals(8, state.fields().size());
        assertEquals(StateDefinition.Scope.USER, state.field("language").scope());
        assertEquals(List.of("language"), state.fields(StateDefinition.Scope.USER).stream()
                .map(StateDefinition.Field::name).toList());
        var again = StateDefinition.parse(state.toMap());
        assertEquals(state, again);
        assertEquals(Map.of("type", "integer", "min", 1L, "max", 30L), state.toMap().get("nights"));
    }

    @Test
    void refuses_what_it_cannot_honour_with_the_field_and_why() {
        assertEquals("state.nights: min 5 is greater than max 3", refused(Map.of("nights",
                Map.of("type", "integer", "min", 5, "max", 3))));
        assertTrue(refused(Map.of("x", "text")).startsWith("state.x: unknown type 'text'"));
        assertEquals("state.board: an enum needs its values: values: [A, B]", refused(Map.of("board", "enum")));
        assertTrue(refused(Map.of("x", Map.of("type", "string", "colour", "red"))).startsWith("state.x: unknown key 'colour'"));
        assertEquals("state.x: scope is conversation or user, not 'forever'",
                refused(Map.of("x", Map.of("type", "string", "scope", "forever"))));
        assertEquals("state.x: a list needs the type of its items: items: string", refused(Map.of("x", "list")));
        assertTrue(refused(Map.of("2x", "string")).startsWith("state.2x: a field name"));
        assertTrue(refused(Map.of("x", Map.of("type", "string", "pattern", "(")))
                .startsWith("state.x: pattern is not a valid regular expression"));
        assertEquals("state.x: min and max are for integer, number and list fields",
                refused(Map.of("x", Map.of("type", "string", "min", 1))));
        var many = new LinkedHashMap<String, Object>();
        for (int i = 0; i <= StateDefinition.MAX_FIELDS; i++) {
            many.put("f" + i, "string");
        }
        assertEquals("state: at most 50 fields, not 51", refused(many));
    }

    @Test
    void an_update_is_checked_put_in_normal_form_and_split_by_scope() {
        var state = StateDefinition.parse(booking());
        var changes = new LinkedHashMap<String, Object>();
        changes.put("nights", "3");
        changes.put("budget", 450);
        changes.put("checkIn", "2027-05-03");
        changes.put("confirmed", "true");
        changes.put("tags", List.of("sea", "quiet"));
        changes.put("destination", null);
        changes.put("language", "es");
        var update = state.check(changes);
        assertTrue(update.valid(), update.errors().toString());
        assertEquals(3L, update.conversation().get("nights"));
        assertEquals(450.0, update.conversation().get("budget"));
        assertEquals("2027-05-03", update.conversation().get("checkIn"));
        assertEquals(true, update.conversation().get("confirmed"));
        assertEquals(List.of("sea", "quiet"), update.conversation().get("tags"));
        assertTrue(update.conversation().containsKey("destination"));
        assertNull(update.conversation().get("destination"));
        assertEquals(Map.of("language", "es"), update.user());
    }

    @Test
    void an_invalid_update_says_every_reason() {
        var state = StateDefinition.parse(booking());
        var update = state.check(Map.of("nights", 40, "board", "AI", "checkIn", "tomorrow", "guests", 2,
                "tags", List.of("a", "b", "c", "d"), "language", "spanish"));
        assertFalse(update.valid());
        assertEquals(6, update.errors().size(), update.errors().toString());
        assertTrue(update.errors().contains("nights: 40 is more than 30"), update.errors().toString());
        assertTrue(update.errors().contains("board: 'AI' is not one of [RO, BB, HB, FB]"), update.errors().toString());
        assertTrue(update.errors().stream().anyMatch(e -> e.startsWith("guests: not a field")), update.errors().toString());
        assertTrue(update.errors().contains("tags: 4 items, between 0 and 3 expected"), update.errors().toString());
        assertTrue(update.errors().contains("language: 'spanish' does not match [a-z]{2}"), update.errors().toString());
    }

    @Test
    void the_tool_schema_makes_every_field_optional_and_clearable() {
        var schema = StateDefinition.parse(booking()).updateSchema();
        @SuppressWarnings("unchecked")
        var properties = (Map<String, Map<String, Object>>) schema.get("properties");
        assertEquals(List.of("integer", "null"), properties.get("nights").get("type"));
        assertEquals(1L, properties.get("nights").get("minimum"));
        assertEquals(List.of("RO", "BB", "HB", "FB"), properties.get("board").get("enum"));
        assertEquals("date", properties.get("checkIn").get("format"));
        assertEquals(3, properties.get("tags").get("maxItems"));
        assertTrue(String.valueOf(properties.get("language").get("description")).contains("across conversations"));
        assertFalse(schema.containsKey("required"));
    }

    private static String refused(Map<String, ?> raw) {
        return assertThrows(IllegalArgumentException.class, () -> StateDefinition.parse(raw)).getMessage();
    }
}
