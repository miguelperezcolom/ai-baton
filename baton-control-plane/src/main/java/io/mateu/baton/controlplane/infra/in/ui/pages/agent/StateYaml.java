package io.mateu.baton.controlplane.infra.in.ui.pages.agent;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;

import java.util.Map;

/** The agent form's state field: the declaration as YAML, the way GitOps writes it. */
final class StateYaml {

    private static final YAMLMapper YAML = YAMLMapper.builder()
            .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
            .enable(YAMLGenerator.Feature.MINIMIZE_QUOTES)
            .build();

    private StateYaml() {
    }

    static Map<String, Object> read(String yaml) {
        if (yaml == null || yaml.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> map = YAML.readValue(yaml, new TypeReference<Map<String, Object>>() {});
            return map == null ? Map.of() : map;
        } catch (Exception e) {
            throw new IllegalArgumentException("State is YAML, one field per line, e.g. `nights: {type: integer, min: 1}`: "
                    + e.getMessage().lines().findFirst().orElse(""));
        }
    }

    static String write(Map<String, Object> state) {
        if (state == null || state.isEmpty()) {
            return null;
        }
        try {
            return YAML.writeValueAsString(state);
        } catch (Exception e) {
            return null;
        }
    }
}
