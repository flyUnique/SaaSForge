package io.saasforge.fileparsing.application.debug;

import io.saasforge.common.json.JsonValues;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Author configuration only: native identities and frozen dependencies are resolved at publication. */
final class FileParseDebugDemoFlows {
    private static final Map<String, Object> EXTRACTION = load();

    private FileParseDebugDemoFlows() { }

    static Map<String, Object> extraction() {
        return EXTRACTION;
    }

    private static Map<String, Object> load() {
        try (var stream = FileParseDebugDemoFlows.class.getResourceAsStream("/file-parsing/demo-flow-v4.json")) {
            if (stream == null) throw new IllegalStateException("built-in demo Flow resource is missing");
            Map<String, Object> value = new JsonMapper().readValue(new String(stream.readAllBytes(), StandardCharsets.UTF_8), new TypeReference<>() { });
            return JsonValues.immutableJsonMap(value, "demo author Flow");
        } catch (IOException failure) {
            throw new IllegalStateException("built-in demo Flow resource cannot be read", failure);
        }
    }
}
