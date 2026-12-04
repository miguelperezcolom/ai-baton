package io.mateu.baton.controlplane.application.usecases.flow;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * A flow's definition: what Baton accepts, what it stores and what it publishes.
 *
 * <p>Accepted as YAML or JSON (JSON is YAML), stored as canonical JSON, published as YAML. Whatever
 * the author wrote, the flow's id and name win over the definition's own {@code id} and
 * {@code name}: the catalogue is what an operator reads, and a definition published under another
 * id would be a second workflow nobody catalogued.
 *
 * <p>Checked against EventConductor's own JSON Schema (vendored in {@code /eventconductor}), so a
 * definition the engine would refuse is refused here, at save time, in front of its author, and not
 * at import time in the engine's log.
 */
@Component
public class FlowDefinitions {

    private static final YAMLMapper YAML = (YAMLMapper) new YAMLMapper(YAMLFactory.builder()
            .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
            .enable(YAMLGenerator.Feature.MINIMIZE_QUOTES)
            .enable(YAMLGenerator.Feature.INDENT_ARRAYS_WITH_INDICATOR)
            .build());
    private static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    private static final int MAX_REPORTED_ERRORS = 8;

    private final Schema schema;

    public FlowDefinitions() {
        try (InputStream in = FlowDefinitions.class.getResourceAsStream("/eventconductor/workflow-definition-schema.json")) {
            if (in == null) {
                throw new IllegalStateException("The vendored workflow definition schema is missing");
            }
            var node = new tools.jackson.databind.ObjectMapper().readTree(in);
            schema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_7).getSchema(node);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("The vendored workflow definition schema cannot be read", e);
        }
    }

    /** A definition to start from: a start and an end, joined. */
    public static Map<String, Object> skeleton(String name) {
        var start = new LinkedHashMap<String, Object>();
        start.put("id", "start");
        start.put("type", "START");
        start.put("name", "Start");
        var end = new LinkedHashMap<String, Object>();
        end.put("id", "end");
        end.put("type", "END");
        end.put("name", "Done");
        end.put("preconditionStepId", "start");
        var definition = new LinkedHashMap<String, Object>();
        definition.put("name", name);
        definition.put("steps", List.of(start, end));
        return definition;
    }

    /**
     * The canonical JSON of {@code text} (YAML or JSON, blank for a new flow) as flow {@code flowId}
     * named {@code flowName}.
     *
     * @throws IllegalArgumentException when it is not a definition, with what is wrong
     */
    public String normalize(String flowId, String flowName, String text) {
        Map<String, Object> definition = text == null || text.isBlank() ? skeleton(flowName) : parse(text);
        var ordered = new LinkedHashMap<String, Object>();
        ordered.put("id", flowId);
        ordered.put("name", flowName);
        definition.forEach((k, v) -> {
            if (!"id".equals(k) && !"name".equals(k) && !"$schema".equals(k)) {
                ordered.put(k, v);
            }
        });
        validate(ordered);
        FlowOperations.of(ordered);
        try {
            return JSON.writeValueAsString(ordered);
        } catch (Exception e) {
            throw new IllegalArgumentException("The definition cannot be written as JSON");
        }
    }

    /**
     * The definition as the YAML file it is published as: its gateway steps stamped with the flow's
     * id (see {@link FlowOperations}), which the operations gateway checks.
     */
    public String toYaml(String json) {
        try {
            var definition = parse(json);
            FlowOperations.stamp(definition, String.valueOf(definition.get("id")));
            return "# Published by Baton. Edit the flow in Baton's console or its GitOps repository, not here.\n"
                    + YAML.writeValueAsString(definition);
        } catch (Exception e) {
            throw new IllegalArgumentException("The stored definition is not JSON");
        }
    }

    /** The definition as YAML for a person to read and edit, without the published file's header. */
    public String toEditableYaml(String json) {
        if (json == null || json.isBlank()) {
            return "";
        }
        try {
            return YAML.writeValueAsString(JSON.readTree(json));
        } catch (Exception e) {
            return json;
        }
    }

    /**
     * {@code text} (YAML or JSON) as JSON, WITHOUT checking it: what the graph editor draws while a
     * definition is still being written. Saving is what checks.
     *
     * @throws IllegalArgumentException when it is not even a YAML or JSON object
     */
    public String draftJson(String text) {
        try {
            return JSON.writeValueAsString(text == null || text.isBlank() ? Map.of("steps", List.of()) : parse(text));
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("The definition cannot be written as JSON");
        }
    }

    /** The definition as a map, for a caller that reads it (the listing's trigger and step count). */
    /** A definition as JSON, its keys in the order they have (a step reads id, type, name first). */
    public static String write(Map<String, Object> definition) {
        try {
            return JSON.writeValueAsString(definition);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalArgumentException("Not a definition: " + e.getOriginalMessage(), e);
        }
    }

    public static Map<String, Object> read(String json) {
        try {
            return json == null || json.isBlank() ? Map.of() : parse(json);
        } catch (IllegalArgumentException e) {
            return Map.of();
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parse(String text) {
        Object value;
        try {
            value = YAML.readValue(text, Object.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("The definition is neither valid YAML nor JSON: "
                    + firstLine(e.getMessage()));
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("A definition is an object with at least 'steps'");
        }
        return new LinkedHashMap<>((Map<String, Object>) map);
    }

    private void validate(Map<String, Object> definition) {
        List<String> problems = new ArrayList<>();
        try {
            var node = new tools.jackson.databind.ObjectMapper().readTree(JSON.writeValueAsString(definition));
            for (var error : schema.validate(node)) {
                problems.add(error.toString());
            }
        } catch (Exception e) {
            throw new IllegalArgumentException("The definition cannot be checked: " + firstLine(e.getMessage()));
        }
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException("The definition is not a valid EventConductor workflow: "
                    + problems.stream().limit(MAX_REPORTED_ERRORS).collect(Collectors.joining("; "))
                    + (problems.size() > MAX_REPORTED_ERRORS ? " (and " + (problems.size() - MAX_REPORTED_ERRORS) + " more)" : ""));
        }
    }

    private static String firstLine(String message) {
        if (message == null) {
            return "";
        }
        var newline = message.indexOf('\n');
        return newline < 0 ? message : message.substring(0, newline);
    }
}
