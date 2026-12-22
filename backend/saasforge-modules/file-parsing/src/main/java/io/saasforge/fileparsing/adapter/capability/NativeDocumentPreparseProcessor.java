package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Classifications are supplied only by published Profile rules. Unmatched groups remain unknown. */
public final class NativeDocumentPreparseProcessor implements FileParseStageProcessor {
    private static final JsonMapper MAPPER = new JsonMapper();
    private final FileParseArtifactPort artifacts;
    public NativeDocumentPreparseProcessor(FileParseArtifactPort artifacts) { this.artifacts = Objects.requireNonNull(artifacts); }
    @Override public FileParseProcessorDescriptor descriptor() {
        return FileParseProcessorDescriptor.builder("builtin.native-preparse", "1", FileParseStageCode.PREPARSE)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS)).inputRoles(Set.of(FileParseArtifactRole.NATIVE_TEXT))
                .safeParameters(MAPPER.readTree("""
                        {"type":"object","additionalProperties":false,"required":["rules"],"properties":{
                          "maxProbeCharacters":{"type":"integer","minimum":1,"maximum":65536},
                          "rules":{"type":"array","minItems":1,"maxItems":100,"items":{"type":"object",
                            "additionalProperties":false,"required":["contains","documentType","confidence"],"properties":{
                              "contains":{"type":"string","minLength":1,"maxLength":1000},
                              "documentType":{"type":"string","minLength":1,"maxLength":100},
                              "confidence":{"type":"number","minimum":0,"maximum":1}}}}}}
                        """)).build();
    }
    @Override public long maximumInputBytes() { return FileParseNativeContent.MAX_BYTES; }
    @Override public long maximumOutputBytes() { return 1024 * 1024; }
    @Override public FileParseProcessorResult execute(FileParseProcessorContext context) {
        if (context.stageCode() != FileParseStageCode.PREPARSE) throw new IllegalArgumentException("native preparse stage mismatch");
        JsonNode parameters = MAPPER.valueToTree(context.safeParameters());
        JsonNode rules = parameters.path("rules");
        int maximum = parameters.path("maxProbeCharacters").asInt(4096);
        if (!rules.isArray() || rules.isEmpty() || rules.size() > 100 || maximum < 1 || maximum > 65536) {
            throw new IllegalArgumentException("native preparse requires bounded published rules");
        }
        for (JsonNode rule : rules) {
            if (rule.path("contains").asText().isBlank() || rule.path("contains").asText().length() > 1000
                    || rule.path("documentType").asText().isBlank() || rule.path("documentType").asText().length() > 100
                    || !rule.path("confidence").isNumber() || rule.path("confidence").decimalValue().signum() < 0
                    || rule.path("confidence").decimalValue().compareTo(BigDecimal.ONE) > 0) {
                throw new IllegalArgumentException("native preparse rule is invalid");
            }
        }
        Map<String, Object> probes = new LinkedHashMap<>();
        for (var group : context.requireWorkspace().groups()) {
            StringBuilder text = new StringBuilder();
            for (var source : FileParseNativeArtifacts.forGroup(context, group.groupId())) {
                String value = FileParseNativeContent.text(FileParseNativeArtifacts.read(context, source, artifacts));
                text.append(value, 0, Math.min(value.length(), maximum - text.length()));
                if (text.length() >= maximum) break;
            }
            JsonNode selected = null;
            for (JsonNode rule : rules) if (text.indexOf(rule.path("contains").asText()) >= 0) {
                if (selected != null) throw new IllegalArgumentException("native classification rules are ambiguous");
                selected = rule;
            }
            probes.put(group.groupId().toString(), selected == null
                    ? Map.of("documentType", "UNKNOWN", "confidence", BigDecimal.ZERO, "matched", false)
                    : Map.of("documentType", selected.path("documentType").asText(), "confidence", selected.path("confidence").decimalValue(), "matched", true));
        }
        if (probes.isEmpty()) throw new IllegalArgumentException("native preparse requires document groups");
        Map<String, Object> output = new LinkedHashMap<>(context.safeInputs());
        output.put("documentProbes", Map.copyOf(probes));
        return FileParseProcessorResult.success(output);
    }
}
