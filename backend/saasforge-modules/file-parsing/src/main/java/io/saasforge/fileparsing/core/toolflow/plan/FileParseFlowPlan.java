package io.saasforge.fileparsing.core.toolflow.plan;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record FileParseFlowPlan(String compilerVersion, FileParseFlowDefinition definition, FileParseStageCode stageCode,
        FileParseFlowPortSchema inputSchema, Map<String, FileParseFlowPortSchema> nodeSchemas,
        Map<String, FileParseFlowExpressionPlan> expressions, List<ToolDependency> tools,
        Map<String, FileParseFlowToolTargetBinding> targetBindings, FileParseFlowLimits limits, Cost cost, String digest) {
    public FileParseFlowPlan(String compilerVersion, FileParseFlowDefinition definition, FileParseStageCode stageCode,
            FileParseFlowPortSchema inputSchema, Map<String, FileParseFlowPortSchema> nodeSchemas,
            Map<String, FileParseFlowExpressionPlan> expressions, List<ToolDependency> tools,
            FileParseFlowLimits limits, Cost cost, String digest) {
        this(compilerVersion, definition, stageCode, inputSchema, nodeSchemas, expressions, tools, Map.of(), limits, cost, digest);
    }
    public FileParseFlowPlan {
        compilerVersion = FileParseFlowContracts.version(compilerVersion); Objects.requireNonNull(definition); Objects.requireNonNull(stageCode);
        Objects.requireNonNull(inputSchema); nodeSchemas = Map.copyOf(nodeSchemas); expressions = Map.copyOf(expressions);
        tools = List.copyOf(tools); Objects.requireNonNull(limits); Objects.requireNonNull(cost); digest = FileParseFlowContracts.digest(digest);
        targetBindings = Map.copyOf(targetBindings);
        if (targetBindings.size() > 256) throw new IllegalArgumentException("FLOW_TARGET_BINDING_BUDGET");
        targetBindings.keySet().forEach(FileParseFlowContracts::id);
    }
    public FileParseFlowPlan bindTargets(Map<String, FileParseFlowToolTargetBinding> targets) {
        if (!targetBindings.isEmpty()) {
            if (!targetBindings.equals(targets)) throw new IllegalArgumentException("FLOW_TARGET_BINDING_IMMUTABLE");
            return this;
        }
        if (targets.isEmpty()) return this;
        String boundDigest = io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(
                io.saasforge.common.json.JsonContractSupport.strictMapper().valueToTree(Map.of("structuralPlanDigest", digest, "nativeTargets", targets)));
        return new FileParseFlowPlan(compilerVersion, definition, stageCode, inputSchema, nodeSchemas, expressions, tools, targets, limits, cost, boundDigest);
    }
    @com.fasterxml.jackson.annotation.JsonIgnore
    public Map<String, FileParseFlowToolTargetBinding.Reference> targetReferences() {
        var references = new java.util.TreeMap<String, FileParseFlowToolTargetBinding.Reference>();
        targetBindings.forEach((id, binding) -> references.put(id, binding.reference()));
        return java.util.Collections.unmodifiableMap(references);
    }
    public record ToolDependency(String code, String version, String implementationDigest, String descriptorDigest) {
        public ToolDependency {
            code = FileParseFlowContracts.code(code); version = FileParseFlowContracts.version(version);
            implementationDigest = FileParseFlowContracts.digest(implementationDigest); descriptorDigest = FileParseFlowContracts.digest(descriptorDigest);
        }
    }
    public record Cost(long staticNodes, long dynamicNodes, long toolAttempts, long expressionEvaluations, long persistedOutputBytes) { }
}
