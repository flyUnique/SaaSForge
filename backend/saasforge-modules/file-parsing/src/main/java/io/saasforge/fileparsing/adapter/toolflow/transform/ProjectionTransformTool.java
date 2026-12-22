package io.saasforge.fileparsing.adapter.toolflow.transform;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor;
import io.saasforge.fileparsing.core.transform.FileParseProjectionInput;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.core.transform.FileParseTransformEngine;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** A single registered pure transform, with its source frame, retained problems and trace kept outside candidate JSON. */
public final class ProjectionTransformTool implements FileParseTool {
    private final FileParseProjectionTransformRegistry transforms;
    private final FileParseProjectionDescriptor transform;
    private final FileParseToolDescriptor descriptor;

    public ProjectionTransformTool(String code, FileParseProjectionTransformRegistry transforms, String transformCode, String version) {
        this.transforms = Objects.requireNonNull(transforms); this.transform = transforms.require(transformCode, version);
        var contract = FileParseToolSchemas.object(Map.of("projection", projectionSchema()), Set.of("projection"));
        descriptor = new FileParseToolDescriptor(code, version,io.saasforge.fileparsing.adapter.toolflow.FileParseBuiltinToolDigests.bind( Sha256Digests.framed(transform.implementationDigest(),
                io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(transform)),
                FileParseImplementationDigests.of(ProjectionTransformTool.class, FileParseProjectionTransformRegistry.class,
                        FileParseProjectionInput.class, io.saasforge.fileparsing.core.transform.FileParseAggregationInputs.class, io.saasforge.fileparsing.core.transform.FileParseProjectionBounds.class,
                        FileParseToolSchemas.class, io.saasforge.fileparsing.core.toolflow.schema.FileParseProjectionFrameSchema.class, FileParseFlowPortSchema.class, FileParseToolInput.class, FileParseToolResult.class,
                        io.saasforge.fileparsing.core.crypto.CanonicalJson.class, JsonContractSupport.class,
                        io.saasforge.fileparsing.core.quality.QualityJsonBounds.class))),
                Set.of(transform.stage()), Set.of(FileParseExecutionTarget.IN_PROCESS), contract, transform.parameterSchema(), contract,
                FileParseToolDescriptor.EffectClass.PURE, FileParseToolDescriptor.ResourceLimits.defaults(), Set.of(),
                FileParseToolDescriptor.ReplayContract.PURE_RECOMPUTE,
                Set.of(FileParseDebugRecords.Mode.PARSE_COMPARE, FileParseDebugRecords.Mode.RULE_REPLAY), Set.of(), "projection-transform/v1",
                new FileParseToolDescriptor.RetryContract(Set.of(), 1, false, false), Set.of());
    }

    @Override public FileParseToolDescriptor descriptor() { return descriptor; }

    public static JsonNode projectionSchema() {
        return io.saasforge.fileparsing.core.toolflow.schema.FileParseProjectionFrameSchema.projection();
    }

    @Override public FileParseToolResult execute(FileParseToolInput input, FileParseToolExecutionContext context) {
        if (!(context instanceof FileParseToolExecutionContext.Pure)) throw new IllegalArgumentException("FLOW_PURE_PROJECTION_CONTEXT_REQUIRED");
        var json = JsonContractSupport.strictMapper();
        var value = json.valueToTree(input.values());
        new FileParseFlowPortSchema(descriptor.inputSchema()).validateValue(value);
        new FileParseFlowPortSchema(descriptor.parameterSchema()).validateValue(json.valueToTree(input.parameters()));
        var frame = value.path("projection");
        io.saasforge.fileparsing.core.toolflow.schema.FileParseProjectionFrameSchema.requireSourceOwnership(frame);
        var candidates = json.convertValue(frame.path("candidates"), new TypeReference<List<FileParseProjectionInput.Candidate>>() { });
        var retained = json.convertValue(frame.path("retainedProblems"), new TypeReference<List<FileParseTransformEngine.Problem>>() { });
        requireSources(frame, candidates);
        var stage = transforms.freeze(new StageDefinition(transform.stage(), transform.code(), transform.exactVersion(), "local-only-v1", 1, false, input.parameters()));
        var output = (ObjectNode) frame.deepCopy();
        var results = new ArrayList<FileParseProjectionInput.Candidate>();
        var problems = new ArrayList<>(retained);
        var problemSources = new ArrayList<JsonNode>(); frame.path("problemSources").forEach(item -> problemSources.add(item.deepCopy()));
        var traces = new ArrayList<JsonNode>(); frame.path("transformations").forEach(trace -> traces.add(trace.deepCopy()));
        var executions = new ArrayList<JsonNode>(); frame.path("executions").forEach(execution -> executions.add(execution.deepCopy()));
        var batches = transform.stage() == FileParseStageCode.AGGREGATE ? List.of(candidates) : candidates.stream().map(List::of).toList();
        for (var batch : batches) {
            // Retained authority is outside each candidate algorithm and cannot be deleted or attributed to another root.
            var configured=json.valueToTree(input.parameters()).path("rules");
            var collected=transform.stage()==FileParseStageCode.AGGREGATE
                    ?io.saasforge.fileparsing.core.transform.FileParseAggregationInputs.prepare(batch,
                            configured.isObject()?(ObjectNode)configured:json.createObjectNode(),json)
                    :new io.saasforge.fileparsing.core.transform.FileParseAggregationInputs.Prepared(batch,List.of());
            for(int index=0;index<collected.traces().size();index++) {
                ObjectNode trace=json.valueToTree(collected.traces().get(index));trace.put("rootCode",batch.get(index).rootCode());traces.add(trace);
            }
            var prepared = new FileParseProjectionInput(collected.candidates(), json.valueToTree(input.parameters()), List.of());
            var result = transforms.execute(stage, prepared); var refs = new LinkedHashSet<String>(); batch.forEach(candidate -> refs.addAll(candidate.sourceRefs()));
            results.add(new FileParseProjectionInput.Candidate(batch.getFirst().rootCode(), List.copyOf(refs), result.value()));
            for (var problem : result.problems()) {
                if (problem.repair() != null && transform.stage() == FileParseStageCode.AGGREGATE)
                    throw new IllegalArgumentException("FLOW_PROJECTION_DEFERRED_ROOT_REQUIRED");
                if (problem.repair() != null) problemSources.add(json.valueToTree(Map.of("problemIndex", problems.size(),
                        "problemDigest", io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(json.valueToTree(problem)), "rootCode", batch.getFirst().rootCode())));
                problems.add(problem);
            }
            for (var trace : result.transformations()) {
                int index = transform.stage() == FileParseStageCode.AGGREGATE ? Integer.parseInt(trace.sourcePointer().substring(1).split("/", 2)[0]) : 0;
                ObjectNode qualified = json.valueToTree(trace); qualified.put("rootCode", batch.get(index).rootCode()); traces.add(qualified);
            }
            executions.add(transforms.evidence(stage, prepared, result));
        }
        output.set("candidates", json.valueToTree(results)); output.set("retainedProblems", json.valueToTree(problems));
        output.set("problemSources", json.valueToTree(problemSources)); output.set("transformations", json.valueToTree(traces));
        output.set("executions", json.valueToTree(executions));
        var response = json.createObjectNode().set("projection", output);
        new FileParseFlowPortSchema(descriptor.outputSchema()).validateValue(response);
        return FileParseToolResult.success(response);
    }

    private static void requireSources(JsonNode frame, List<FileParseProjectionInput.Candidate> candidates) {
        var roots = new LinkedHashSet<String>();
        for (var code : frame.path("source").path("rootCodes")) if (!roots.add(code.asString()))
            throw new IllegalArgumentException("FLOW_PROJECTION_SOURCE_ROOT_DUPLICATE");
        var refs = new LinkedHashSet<String>();
        for (var artifact : frame.path("source").path("artifacts")) if (!refs.add(artifact.has("toolDebugArtifactId") ? "tool-debug-artifact:" + artifact.path("toolDebugArtifactId").asString() : "artifact:" + artifact.path("artifactId").asString()))
            throw new IllegalArgumentException("FLOW_PROJECTION_SOURCE_ARTIFACT_DUPLICATE");
        if (roots.isEmpty() || refs.isEmpty() || candidates.isEmpty() || candidates.stream()
                .map(FileParseProjectionInput.Candidate::rootCode).distinct().count() != candidates.size() || candidates.stream()
                .anyMatch(candidate -> !roots.contains(candidate.rootCode()) || candidate.sourceRefs().isEmpty() || !refs.containsAll(candidate.sourceRefs())))
            throw new IllegalArgumentException("FLOW_PROJECTION_SOURCE_MISMATCH");
        var positions = new LinkedHashSet<Integer>();
        for (var source : frame.path("problemSources")) {
            int index = source.path("problemIndex").intValue();
            if (!positions.add(index) || !roots.contains(source.path("rootCode").asString()) || index < 0 || index >= frame.path("retainedProblems").size()
                    || !source.path("problemDigest").asString().equals(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(frame.path("retainedProblems").get(index))))
                throw new IllegalArgumentException("FLOW_PROJECTION_PROBLEM_SOURCE_MISMATCH");
        }
    }
}
