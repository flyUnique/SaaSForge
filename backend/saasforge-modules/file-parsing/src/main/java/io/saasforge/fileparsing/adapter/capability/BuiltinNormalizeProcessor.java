package io.saasforge.fileparsing.adapter.capability;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseStageProcessor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class BuiltinNormalizeProcessor implements FileParseStageProcessor {

    private final ObjectMapper objectMapper;
    private final java.util.function.Supplier<FileParseNormalizationFlows> flows;

    public BuiltinNormalizeProcessor(ObjectMapper objectMapper) {
        this(objectMapper,()->null);
    }
    public BuiltinNormalizeProcessor(ObjectMapper objectMapper,java.util.function.Supplier<FileParseNormalizationFlows> flows) {
        this.objectMapper=Objects.requireNonNull(objectMapper,"objectMapper must not be null");this.flows=Objects.requireNonNull(flows);
    }

    @Override
    public io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor descriptor() {
        return io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor.builder(
                        "builtin.normalize", "1", FileParseStageCode.NORMALIZE)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                .inputRoles(Set.of(io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.EXTRACTED_JSON))
                .outputRoles(Set.of(io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.EXTRACTED_JSON))
                .build();
    }

    @Override
    public String processorCode() {
        return "builtin.normalize";
    }

    @Override
    public String processorVersion() {
        return "1";
    }

    @Override
    public FileParseStageCode stageCode() {
        return FileParseStageCode.NORMALIZE;
    }

    @Override
    public Set<FileParseExecutionTarget> allowedTargets() {
        return Set.of(FileParseExecutionTarget.IN_PROCESS);
    }

    @Override
    public boolean skippable() {
        return false;
    }

    @Override
    public long maximumInputBytes() {
        return 1024L * 1024L;
    }

    @Override
    public long maximumOutputBytes() {
        return 1024L * 1024L;
    }

    @Override
    public FileParseProcessorResult execute(FileParseProcessorContext context) {
        if (context.stageCode() != stageCode()) {
            throw new IllegalArgumentException("normalize processor received wrong stage");
        }
        var coordinator=flows.get();
        if(coordinator!=null) {var accepted=coordinator.execute(context);if(accepted.isPresent())return accepted.orElseThrow();}
        Map<String, Object> output = new LinkedHashMap<>(context.safeInputs());
        String unitView = context.safeInputs().containsKey("cleanedUnitCandidates") ? "cleanedUnitCandidates"
                : context.safeInputs().containsKey("extractedUnitCandidates") ? "extractedUnitCandidates" : null;
        if (unitView != null) {
            JsonNode rows = objectMapper.valueToTree(context.safeInputs().get(unitView));
            if (!rows.isArray() || rows.isEmpty()) throw new IllegalArgumentException("normalize requires native unit candidates");
            var normalized = objectMapper.createArrayNode();
            var seen = new java.util.HashSet<String>();
            for (JsonNode row : rows) {
                if (!row.isObject() || !row.path("unitCode").isString() || !row.path("unitCode").asString().matches("[A-Za-z0-9_.:-]{1,160}")
                        || !seen.add(row.path("unitCode").asString()) || !row.path("groupId").isString() || !row.path("candidate").isObject())
                    throw new IllegalArgumentException("normalize unit candidate identity is invalid");
                io.saasforge.common.id.InternalIdStrings.requirePositive(row.path("groupId").asString());
                var retained = (tools.jackson.databind.node.ObjectNode) row.deepCopy();
                retained.set("candidate", normalize(row.path("candidate"))); normalized.add(retained);
            }
            output.put(unitView, normalized); return FileParseProcessorResult.success(output);
        }
        String grouped = context.safeInputs().containsKey(FileParseCandidateGroupPayloads.NORMALIZED)
                ? FileParseCandidateGroupPayloads.NORMALIZED : FileParseCandidateGroupPayloads.EXTRACTED;
        if (FileParseCandidateGroupPayloads.contains(context.safeInputs(), grouped)) {
            List<FileParseCandidateGroupPayloads.GroupCandidate> normalized = FileParseCandidateGroupPayloads.read(
                            objectMapper, context.safeInputs(), grouped)
                    .stream()
                    .map(group -> new FileParseCandidateGroupPayloads.GroupCandidate(
                            group.groupId(), normalize(group.candidate())))
                    .toList();
            output.put(FileParseCandidateGroupPayloads.NORMALIZED,
                    FileParseCandidateGroupPayloads.write(normalized));
        } else {
            JsonNode candidate = sourceCandidate(context.safeInputs());
            output.put("normalizedCandidate", normalize(candidate));
        }
        return FileParseProcessorResult.success(output);
    }

    private JsonNode sourceCandidate(Map<String, Object> inputs) {
        Object value = firstPresent(inputs, "normalizedCandidate", "extractedCandidate", "candidateDraft", "candidate");
        if (value == null) {
            throw new IllegalArgumentException("normalize processor requires a candidate payload");
        }
        return value instanceof JsonNode node ? node.deepCopy() : objectMapper.valueToTree(value);
    }

    private static Object firstPresent(Map<String, Object> inputs, String... fieldNames) {
        for (String fieldName : fieldNames) {
            if (inputs.containsKey(fieldName)) {
                return inputs.get(fieldName);
            }
        }
        return null;
    }

    private JsonNode normalize(JsonNode node) {
        return io.saasforge.fileparsing.core.transform.FileParseBuiltinNormalization.normalize(node);
    }
}
