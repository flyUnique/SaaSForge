package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection;
import io.saasforge.fileparsing.core.quality.PostQualityProjection;
import io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort;
import io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.stage.FileParseIssueWrite;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.quality.QualityJsonBounds;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.transform.FileParseCleaningRules;
import io.saasforge.fileparsing.core.transform.FileParseTransformEngine;
import io.saasforge.fileparsing.core.transform.TransformRules;
import io.saasforge.fileparsing.core.transform.FileParseProjectionInput;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;
import io.saasforge.fileparsing.core.workspace.FileParseIssueSeverity;
import io.saasforge.fileparsing.port.FileParseDocumentProfilePort;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.common.json.LongValueContract;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class FileParseTransformationProcessor implements FileParseStageProcessor {
    private static final String PENDING_QUALITY = "_fileParsePendingQuality";
    private final FileParseStageCode stage;
    public static final String EXECUTIONS = "_fileParseTransformExecutions";
    private final FileParseProjectionTransformRegistry transforms;
    private final String processorCode;
    private final String processorVersion;
    private final FileParseDocumentProfilePort profiles;
    private final FileParseExecutionUnitRepository units;
    private final ObjectMapper mapper;
    private final java.util.function.Supplier<FileParseProjectionStageFlowPort> flows;
    public FileParseTransformationProcessor(FileParseStageCode stage, FileParseTransformEngine engine,
            FileParseDocumentProfilePort profiles, FileParseExecutionUnitRepository units, ObjectMapper mapper) {
        this("builtin." + stage.name().toLowerCase(java.util.Locale.ROOT), "1", FileParseProjectionTransformRegistry.builtins(mapper), profiles, units, mapper);
        Objects.requireNonNull(engine);
    }
    public FileParseTransformationProcessor(String code, String version, FileParseProjectionTransformRegistry transforms,
            FileParseDocumentProfilePort profiles, FileParseExecutionUnitRepository units, ObjectMapper mapper) {
        this(code, version, transforms, profiles, units, mapper, () -> null);
    }
    public FileParseTransformationProcessor(String code, String version, FileParseProjectionTransformRegistry transforms,
            FileParseDocumentProfilePort profiles, FileParseExecutionUnitRepository units, ObjectMapper mapper,
            java.util.function.Supplier<FileParseProjectionStageFlowPort> flows) {
        this.stage = transforms.require(code, version).stage();
        this.processorCode = code;
        this.processorVersion = version;
        this.transforms = Objects.requireNonNull(transforms);
        this.profiles = Objects.requireNonNull(profiles);
        this.units = Objects.requireNonNull(units);
        this.mapper = Objects.requireNonNull(mapper);
        this.flows = Objects.requireNonNull(flows);
    }
    @Override public FileParseProcessorDescriptor descriptor() {
        return FileParseProcessorDescriptor.builder(processorCode, processorVersion, stage)
                .safeParameters(transforms.require(processorCode, processorVersion).parameterSchema())
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                .inputRoles(Set.of(FileParseArtifactRole.EXTRACTED_JSON))
                .outputRoles(Set.of(FileParseArtifactRole.EXTRACTED_JSON)).build();
    }
    @Override public long maximumInputBytes() { return 20L * 1024 * 1024; }
    @Override public long maximumOutputBytes() { return 20L * 1024 * 1024; }
    @Override public FileParseProcessorResult execute(FileParseProcessorContext context) {
        if (context.stageCode() != stage) throw new IllegalArgumentException("transform stage mismatch");
        var scope = new FileParseExecutionScope(context.tenantId(), context.sourceAppId(), context.requestId());
        Map<String, FileParseUnitSnapshot> bound = new LinkedHashMap<>();
        for (FileParseUnitSnapshot unit : units.findByRequest(scope)) {
            if (!scope.equals(unit.scope()) || unit.state() != FileParseUnitSnapshot.State.SUCCEEDED
                    || unit.plan().kind() != FileParseUnitKind.ROOT || unit.plan().parentUnitCode() != null
                    || unit.resultDigest() == null || !unit.resultDigest().matches("[0-9a-f]{64}")
                    || !unit.resultDigest().equals(CanonicalJson.sha256Hex(unit.result()))) {
                throw new IllegalArgumentException("transformation requires verified successful root units in current request");
            }
            if (bound.putIfAbsent(unit.plan().unitCode(), unit) != null)
                throw new IllegalArgumentException("transformation root unit identities must be unique");
        }
        List<JsonNode> pending = pending(context.safeInputs(), bound);
        if (bound.isEmpty()) return transformGroups(context, scope, pending);
        String sourceField = context.safeInputs().containsKey("mappedUnitCandidates") ? "mappedUnitCandidates"
                : context.safeInputs().containsKey("cleanedUnitCandidates") ? "cleanedUnitCandidates" : "extractedUnitCandidates";
        JsonNode input = mapper.valueToTree(context.safeInputs().get(sourceField));
        if (!input.isArray() || input.isEmpty()) throw new IllegalArgumentException("transform requires unit candidates");
        Set<String> seen = new LinkedHashSet<>();
        Map<Long, List<UnitCandidate>> groups = new java.util.TreeMap<>();
        for (JsonNode item : input) {
            String code = item.path("unitCode").asText();
            var unit = bound.get(code);
            Long groupId = LongValueContract.positiveString(item.path("groupId").isTextual()
                    ? item.path("groupId").asText() : null, "unit groupId");
            if (unit == null || !seen.add(code) || !groupId.equals(unit.plan().groupId()) || !item.path("candidate").isObject()) {
                throw new IllegalArgumentException("unit payload cannot change frozen identity or shape");
            }
            groups.computeIfAbsent(groupId, ignored -> new ArrayList<>()).add(new UnitCandidate(unit, item.path("candidate")));
        }
        if (!seen.equals(bound.keySet())) throw new IllegalArgumentException("unit payload must cover the complete frozen plan");
        Map<String, Object> output = new LinkedHashMap<>(context.safeInputs());
        List<JsonNode> traces = new ArrayList<>();
        List<JsonNode> executions = priorExecutions(context);
        JsonNode previous = mapper.valueToTree(context.safeInputs().getOrDefault("transformationTraces", List.of()));
        previous.forEach(trace -> traces.add(trace.deepCopy()));
        var flowTick = new FlowTick();
        List<JsonNode> flowProofs = new ArrayList<>();
        List<FileParseIssueWrite> issueWrites = new ArrayList<>();
        List<Map<String, Object>> transformed = new ArrayList<>();
        List<FileParseCandidateGroupPayloads.GroupCandidate> aggregated = new ArrayList<>();
        var groupProfiles = profiles.resolveForGroups(scope, new ArrayList<>(groups.keySet()),
                context.requireWorkspace().request().profileVersionId());
        for (Map.Entry<Long, List<UnitCandidate>> group : groups.entrySet()) {
            group.getValue().sort(java.util.Comparator.comparing(value -> value.unit().plan().unitCode()));
            var effective = effectiveStage(context, groupProfiles.get(group.getKey()));
            if (io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(effective)) {
                var selected = new LinkedHashMap<String, FileParseUnitSnapshot>();
                group.getValue().forEach(value -> selected.put(value.unit().plan().unitCode(), value.unit()));
                var values = group.getValue().stream().map(value -> pureCandidate(value.unit(), value.candidate())).toList();
                var accepted = executeFlow(context, group.getKey(), effective, values, selected, sourceField,
                        traces, executions, pending, issueWrites, flowProofs, flowTick);
                if (stage == FileParseStageCode.AGGREGATE) aggregated.add(new FileParseCandidateGroupPayloads.GroupCandidate(
                        group.getKey(), accepted.candidates().getFirst().value()));
                else for (var value : accepted.candidates()) transformed.add(Map.of("unitCode", value.rootCode(),
                        "groupId", group.getKey().toString(), "candidate", value.value()));
                continue;
            }
            ObjectNode effectiveRules = rules(effective);
            if (stage == FileParseStageCode.AGGREGATE) {
                var collected=io.saasforge.fileparsing.core.transform.FileParseAggregationInputs.prepare(
                        group.getValue().stream().map(value->pureCandidate(value.unit(),value.candidate())).toList(),effectiveRules,mapper);
                for(int index=0;index<collected.traces().size();index++) {
                    ObjectNode trace=mapper.valueToTree(collected.traces().get(index));
                    trace.put("groupId",group.getKey().toString()).put("unitCode",group.getValue().get(index).unit().plan().unitCode())
                            .put("stageCode",stage.name()).put("sourceView",sourceField).put("targetView","aggregationInputs");traces.add(trace);
                }
                var pure=collected.candidates();
                var result = execute(effective, pure, executions);
                record(context, group.getKey(), null, result, traces, issueWrites, pending, null);
                for (int traceIndex = 0; traceIndex < result.transformations().size(); traceIndex++) {
                    ObjectNode trace = (ObjectNode) traces.get(traces.size() - result.transformations().size() + traceIndex);
                    String pointer = result.transformations().get(traceIndex).sourcePointer();
                    int inputIndex = Integer.parseInt(pointer.substring(1).split("/", 2)[0]);
                    var sourceUnit = group.getValue().get(inputIndex).unit();
                    trace.put("unitCode", sourceUnit.plan().unitCode());
                    trace.put("sourceView", effectiveRules.has("collectAt") ? "aggregationInputs" : sourceField);
                    trace.set("sourceRefs", sourceRefs(sourceUnit));
                }
                aggregated.add(new FileParseCandidateGroupPayloads.GroupCandidate(group.getKey(), result.value()));
            } else {
                for (UnitCandidate candidate : group.getValue()) {
                    effectiveRules.set("sourceRefs", sourceRefs(candidate.unit()));
                    if (stage == FileParseStageCode.MAP && effectiveRules.has("fields"))
                        pending.removeIf(finding -> finding.path("unitCode").asText().equals(candidate.unit().plan().unitCode()));
                    var source = candidate.unit();
                    var execution = FileParseCleaningRules.bind(effective, source, source, mapper, transforms);
                    var result = execute(execution, List.of(pureCandidate(source, candidate.candidate())), executions);
                    record(context, group.getKey(), candidate.unit(), result, traces, issueWrites, pending, sourceField);
                    transformed.add(Map.of("unitCode", candidate.unit().plan().unitCode(), "groupId", group.getKey().toString(),
                            "candidate", result.value()));
                }
            }
        }
        if (stage == FileParseStageCode.AGGREGATE) output.put(FileParseCandidateGroupPayloads.NORMALIZED,
                FileParseCandidateGroupPayloads.write(aggregated));
        else output.put(stage == FileParseStageCode.CLEAN ? "cleanedUnitCandidates" : "mappedUnitCandidates", List.copyOf(transformed));
        output.put("transformationTraces", List.copyOf(traces));
        output.put(EXECUTIONS, List.copyOf(executions));
        output.put(FileParseStageProofPayloads.FLOW_PROOFS, List.copyOf(flowProofs));
        retainPending(output, pending);
        io.saasforge.fileparsing.core.transform.FileParseProjectionBounds.requireEnvelope(mapper.valueToTree(output),
                io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor.Limits.DEFAULT);
        return new FileParseProcessorResult(FileParseStageOutcome.SUCCEEDED, output, publishIssues(context,issueWrites));
    }

    private PostQualityProjection.FlowAcceptance executeFlow(FileParseProcessorContext context, Long groupId,
            StageDefinition effective, List<FileParseProjectionInput.Candidate> candidates, Map<String, FileParseUnitSnapshot> selected,
            String sourceView, List<JsonNode> traces, List<JsonNode> executions, List<JsonNode> pending,
            List<FileParseIssueWrite> issueWrites, List<JsonNode> proofs, FlowTick tick) {
        var roots = candidates.stream().map(FileParseProjectionInput.Candidate::rootCode).collect(java.util.stream.Collectors.toSet());
        var retainedExecutions = executions.stream().filter(value -> belongsToRoots(value, roots)).toList();
        var retainedProblems = new ArrayList<FileParseTransformEngine.Problem>();
        for (var fact : retainedExecutions) {
            var binding = JsonContractSupport.readContract(fact.path("binding"), io.saasforge.fileparsing.core.transform.FileParseTransformBinding.class);
            var input = JsonContractSupport.readContract(fact.path("input"), FileParseProjectionInput.class);
            Map<String, Object> parameters = mapper.convertValue(input.parameters(), new tools.jackson.core.type.TypeReference<Map<String, Object>>() { });
            var definition = new StageDefinition(binding.stage(), binding.code(), binding.exactVersion(), "local-only-v1", 1, false, parameters, binding);
            var result = transforms.execute(definition, input);
            if (!CanonicalJson.sha256Hex(transforms.evidence(definition, input, result)).equals(CanonicalJson.sha256Hex(fact)))
                throw new IllegalArgumentException("FLOW_PROJECTION_RETAINED_EXECUTION_DRIFT");
            result.problems().stream().filter(problem -> problem.repair() == null).forEach(retainedProblems::add);
        }
        var retainedPending = pending.stream().filter(value -> groupId.toString().equals(value.path("groupId").asText()))
                .map(PostQualityProjection.Pending::fromPayload).toList();
        retainedPending.forEach(value -> retainedProblems.add(value.problem()));
        var retainedTraces = traces.stream().filter(value -> groupId.toString().equals(value.path("groupId").asText())).toList();
        var input = new FileParseQualityFlowProjection.Input(groupId, effective, candidates, selected, retainedProblems,
                retainedPending, retainedTraces, retainedExecutions);
        FileParseQualityFlowProjection.Output output;
        try { output = tick.execute(context, input); }
        catch (io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowPending wait) {
            var anchors = new LinkedHashSet<>(wait.flows());
            for (var retained : proofs) {
                var proof = JsonContractSupport.readContract(retained.path("proof"), io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof.class);
                anchors.add(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(proof.owner().scope(), proof.flowRunId()));
            }
            throw new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowPending(wait.nextRunAt(), wait.reason(), List.copyOf(anchors));
        }
        var accepted = new PostQualityProjection(mapper, transforms).acceptFlow(input, output, sourceView);
        traces.addAll(accepted.traces()); executions.addAll(accepted.executions());
        accepted.pending().forEach(value -> pending.add(mapper.valueToTree(value.payload(mapper))));
        for (var problem : accepted.problems()) issueWrites.add(new FileParseIssueWrite(context.tenantId(), context.sourceAppId(),
                context.requestId(), context.stageReceiptId(), groupId, null, null, "FILE_PARSE_TRANSFORM_" + problem.code(),
                problem.blocking() ? FileParseIssueSeverity.BLOCKING : FileParseIssueSeverity.WARNING, false, problem.message(),
                problem.path(), "SYSTEM", null, "file-parse-transform:" + context.stageReceiptId()));
        proofs.add(mapper.valueToTree(Map.of("groupId", groupId.toString(), "proof", output.proof())));
        return accepted;
    }

    private final class FlowTick {
        private FileParseProjectionStageFlowPort executor;
        private FileParseProcessorContext context;
        FileParseQualityFlowProjection.Output execute(FileParseProcessorContext original, FileParseQualityFlowProjection.Input input) {
            if (executor == null) {
                executor = flows.get();
                if (executor == null) throw new IllegalStateException("FLOW_TRANSFORMATION_EXECUTOR_UNAVAILABLE");
                context = executor.begin(original);
            }
            return executor.execute(context, input);
        }
    }

    private boolean belongsToRoots(JsonNode execution, Set<String> roots) {
        var actual = new LinkedHashSet<String>(); execution.path("roots").forEach(value -> actual.add(value.asText()));
        if (actual.isEmpty()) throw new IllegalArgumentException("FLOW_PROJECTION_EXECUTION_ROOTS_REQUIRED");
        boolean overlap = actual.stream().anyMatch(roots::contains);
        if (overlap && !roots.containsAll(actual)) throw new IllegalArgumentException("FLOW_PROJECTION_EXECUTION_GROUP_DRIFT");
        return overlap;
    }

    private StageDefinition effectiveStage(FileParseProcessorContext context, io.saasforge.fileparsing.core.profile.FileParseProfileVersion target) {
        Objects.requireNonNull(target, "document Profile binding is unavailable");
        var scope = new FileParseExecutionScope(context.tenantId(), context.sourceAppId(), context.requestId());
        var root = profiles.resolve(scope, null, context.requireWorkspace().request().profileVersionId());
        var rootStage = FileParseProjectionTransformRegistry.activeStage(root, stage);
        if (rootStage == null) throw new IllegalArgumentException("transform stage missing from published profile");
        return transforms.effectiveStage(rootStage, target);
    }

    private ObjectNode rules(StageDefinition definition) {
        JsonNode rules = mapper.valueToTree(definition.safeParameters().get("rules"));
        if (rules.isNull()) rules = mapper.createObjectNode().put("version", "builtin-" + stage.name().toLowerCase(java.util.Locale.ROOT) + "-1");
        if (!rules.isObject()) throw new IllegalArgumentException("transform rules must be an object");
        return (ObjectNode) rules.deepCopy();
    }

    private FileParseProjectionInput.Candidate pureCandidate(FileParseUnitSnapshot unit, JsonNode value) {
        List<String> refs = new ArrayList<>();
        sourceRefs(unit).forEach(ref -> refs.add(ref.asText()));
        return new FileParseProjectionInput.Candidate(unit.plan().unitCode(), refs, value);
    }

    private FileParseTransformEngine.Result execute(StageDefinition definition, List<FileParseProjectionInput.Candidate> values, List<JsonNode> executions) {
        if(io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(definition))
            throw new IllegalStateException("FLOW_TRANSFORMATION_EXECUTOR_UNAVAILABLE");
        var input = new FileParseProjectionInput(values, mapper.valueToTree(definition.safeParameters()), List.of());
        var result = transforms.execute(definition, input);
        executions.add(transforms.evidence(definition, input, result));
        return result;
    }

    private List<JsonNode> priorExecutions(FileParseProcessorContext context) {
        var retained = mapper.valueToTree(context.safeInputs().getOrDefault(EXECUTIONS, List.of()));
        io.saasforge.fileparsing.core.transform.FileParseProjectionBounds.requireExecutions(retained, mapper);
        List<JsonNode> result = new ArrayList<>();
        retained.forEach(value -> result.add(value.deepCopy()));
        return result;
    }

    private FileParseProcessorResult transformGroups(FileParseProcessorContext context, FileParseExecutionScope scope, List<JsonNode> pending) {
        var inputs = context.safeInputs();
        boolean grouped = inputs.containsKey(FileParseCandidateGroupPayloads.NORMALIZED) || inputs.containsKey(FileParseCandidateGroupPayloads.EXTRACTED);
        List<GroupValue> source;
        if (grouped) {
            source = FileParseCandidateGroupPayloads.read(mapper, inputs, inputs.containsKey(FileParseCandidateGroupPayloads.NORMALIZED)
                    ? FileParseCandidateGroupPayloads.NORMALIZED : FileParseCandidateGroupPayloads.EXTRACTED)
                    .stream().map(value -> new GroupValue(value.groupId(), value.candidate())).toList();
        } else {
            Object candidate = inputs.containsKey("normalizedCandidate") ? inputs.get("normalizedCandidate") : inputs.get("extractedCandidate");
            JsonNode value = mapper.valueToTree(candidate);
            if (!value.isObject()) throw new IllegalArgumentException("transform requires an object candidate");
            source = List.of(new GroupValue(null, value));
        }
        List<JsonNode> traces = new ArrayList<>();
        List<JsonNode> executions = priorExecutions(context);
        mapper.valueToTree(inputs.getOrDefault("transformationTraces", List.of())).forEach(trace -> traces.add(trace.deepCopy()));
        var flowTick = new FlowTick();
        List<JsonNode> flowProofs = new ArrayList<>();
        List<FileParseIssueWrite> issueWrites = new ArrayList<>();
        List<GroupValue> output = new ArrayList<>();
        var groupProfiles = profiles.resolveForGroups(scope, source.stream().map(GroupValue::groupId).distinct().toList(),
                context.requireWorkspace().request().profileVersionId());
        for (var candidate : source) {
            Long groupId = candidate.groupId();
            if (groupId != null && context.requireWorkspace().groups().stream().noneMatch(group -> groupId.equals(group.groupId()))) {
                throw new IllegalArgumentException("transform group does not belong to request");
            }
            var effective = effectiveStage(context, groupProfiles.get(groupId));
            if (FileParseCleaningRules.isRuleClean(effective)) {
                throw new IllegalArgumentException("rule CLEAN requires a verified route root");
            }
            var rules = rules(effective);
            var refs = rules.putArray("sourceRefs");
            var ids = context.requireWorkspace().groupItems().stream().filter(item -> Objects.equals(groupId, item.groupId()))
                    .map(io.saasforge.fileparsing.core.workspace.FileParseGroupItem::artifactId).toList();
            context.requireWorkspace().artifacts().stream().filter(artifact -> groupId == null || ids.contains(artifact.artifactId()))
                    .forEach(artifact -> refs.add("artifact:" + artifact.artifactId()));
            JsonNode value = candidate.candidate();
            if (stage == FileParseStageCode.AGGREGATE && rules.has("collectAt")) {
                ObjectNode wrapper = mapper.createObjectNode();
                TransformRules.set(wrapper, rules.path("collectAt").asText(), mapper.createArrayNode().add(value));
                value = wrapper;
            }
            List<String> sourceRefs = new ArrayList<>();
            refs.forEach(ref -> sourceRefs.add(ref.asText()));
            if (io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(effective)) {
                if (groupId == null) throw new IllegalArgumentException("FLOW_PROJECTION_REQUIRES_ACTUAL_GROUP");
                var accepted = executeFlow(context, groupId, effective,
                        List.of(new FileParseProjectionInput.Candidate("group-" + groupId, sourceRefs, candidate.candidate())), Map.of(),
                        inputs.containsKey(FileParseCandidateGroupPayloads.NORMALIZED) ? FileParseCandidateGroupPayloads.NORMALIZED : FileParseCandidateGroupPayloads.EXTRACTED,
                        traces, executions, pending, issueWrites, flowProofs, flowTick);
                if (accepted.candidates().size() != 1) throw new IllegalArgumentException("FLOW_STANDALONE_GROUP_COVERAGE");
                output.add(new GroupValue(groupId, accepted.candidates().getFirst().value()));
                continue;
            }
            var result = execute(effective, List.of(new FileParseProjectionInput.Candidate(
                    groupId == null ? "request" : "group-" + groupId, sourceRefs, value)), executions);
            record(context, groupId, null, result, traces, issueWrites, pending, null);
            output.add(new GroupValue(groupId, result.value()));
        }
        Map<String, Object> payload = new LinkedHashMap<>(inputs);
        if (grouped) payload.put(FileParseCandidateGroupPayloads.NORMALIZED, FileParseCandidateGroupPayloads.write(output.stream()
                .map(value -> new FileParseCandidateGroupPayloads.GroupCandidate(value.groupId(), value.candidate())).toList()));
        else payload.put("normalizedCandidate", output.getFirst().candidate());
        payload.put("transformationTraces", List.copyOf(traces));
        payload.put(EXECUTIONS, List.copyOf(executions));
        payload.put(FileParseStageProofPayloads.FLOW_PROOFS, List.copyOf(flowProofs));
        retainPending(payload, pending);
        io.saasforge.fileparsing.core.transform.FileParseProjectionBounds.requireEnvelope(mapper.valueToTree(payload),
                io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor.Limits.DEFAULT);
        return new FileParseProcessorResult(FileParseStageOutcome.SUCCEEDED, payload, publishIssues(context,issueWrites));
    }

    private tools.jackson.databind.node.ArrayNode sourceRefs(FileParseUnitSnapshot unit) {
        var refs = mapper.createArrayNode();
        unit.plan().artifactIds().forEach(id -> refs.add("artifact:" + id));
        unit.createdArtifactIds().forEach(id -> refs.add("artifact:" + id));
        return refs;
    }

    private void record(FileParseProcessorContext context, Long groupId, FileParseUnitSnapshot unit,
            FileParseTransformEngine.Result result, List<JsonNode> traces, List<FileParseIssueWrite> issueWrites, List<JsonNode> pending,
            String sourceView) {
        String unitCode = unit == null ? null : unit.plan().unitCode();
        for (var trace : result.transformations()) {
            ObjectNode value;
            if (unit != null) {
                var refs = new ArrayList<String>(); sourceRefs(unit).forEach(ref -> refs.add(ref.asText()));
                String targetView = stage == FileParseStageCode.CLEAN ? "cleanedUnitCandidates" : "mappedUnitCandidates";
                value = io.saasforge.fileparsing.core.quality.FileParseProjectionTrace.qualify(mapper, trace, groupId, stage,
                        unitCode, unitCode, refs, sourceView, targetView);
            } else {
                value = mapper.valueToTree(trace);
                if (groupId != null) value.put("groupId", groupId.toString());
                value.put("stageCode", stage.name());
            }
            traces.add(value);
        }
        for (var problem : result.problems()) {
            if (problem.repair() != null) {
                if (stage != FileParseStageCode.MAP || unit == null)
                    throw new IllegalArgumentException("pending mapping requires an actual successful root unit");
                pending.add(mapper.valueToTree(new PostQualityProjection.Pending(unit.plan().groupId(),unit.plan().unitCode(),
                        unit.resultDigest(),problem).payload(mapper)));
                continue;
            }
            issueWrites.add(new FileParseIssueWrite(context.tenantId(),
                    context.sourceAppId(), context.requestId(), context.stageReceiptId(), groupId, null, null,
                    "FILE_PARSE_TRANSFORM_" + problem.code(), problem.blocking() ? FileParseIssueSeverity.BLOCKING : FileParseIssueSeverity.WARNING,
                    false, problem.message(), problem.path(), "SYSTEM", null, "file-parse-transform:" + context.stageReceiptId()));
        }
    }

    private List<FileParseIssue> publishIssues(FileParseProcessorContext context,List<FileParseIssueWrite> writes) {
        if(writes.isEmpty())return List.of();
        var writer=context.requireWorkspaceWriter();return writes.stream().map(writer::addIssue).toList();
    }

    private List<JsonNode> pending(Map<String, Object> inputs, Map<String, FileParseUnitSnapshot> bound) {
        JsonNode retained = mapper.valueToTree(inputs.getOrDefault(PENDING_QUALITY, List.of()));
        requirePendingBudget(retained);
        List<JsonNode> result = new ArrayList<>();
        for (JsonNode finding : retained) {
            QualityJsonBounds.requireObject(finding, Set.of("groupId", "unitCode", "sourceResultDigest", "problem"));
            var unit = bound.get(finding.path("unitCode").asText());
            if (finding.size() != 4 || unit == null || !finding.path("unitCode").isString() || !finding.path("groupId").isString()
                    || !unit.plan().groupId().toString().equals(finding.path("groupId").stringValue())
                    || !finding.path("sourceResultDigest").isString()
                    || !unit.resultDigest().equals(finding.path("sourceResultDigest").stringValue()))
                throw new IllegalArgumentException("pending mapping source must match an actual verified root result");
            JsonNode problem = finding.path("problem");
            QualityJsonBounds.requireObject(problem, Set.of("code", "path", "message", "blocking", "repair"));
            QualityJsonBounds.requireObject(problem.path("repair"), Set.of("sourcePointer", "value", "ruleId"));
            if (problem.size() != 5 || problem.path("repair").size() != 3 || !problem.path("blocking").isBoolean())
                throw new IllegalArgumentException("pending mapping requires complete typed scalar evidence");
            PostQualityProjection.Pending.fromPayload(finding);
            result.add(finding.deepCopy());
        }
        return result;
    }

    private void retainPending(Map<String, Object> output, List<JsonNode> pending) {
        requirePendingBudget(mapper.valueToTree(pending));
        if (!pending.isEmpty() || output.containsKey(PENDING_QUALITY)) output.put(PENDING_QUALITY, List.copyOf(pending));
    }

    private static void requirePendingBudget(JsonNode pending) {
        if (!pending.isArray() || pending.size() > 1024) throw new IllegalArgumentException("pending mapping findings exceed their array budget");
        QualityJsonBounds.requireBounded(pending, 24, 10_000, 65_536);
    }

    private record GroupValue(Long groupId, JsonNode candidate) { }

    private record UnitCandidate(FileParseUnitSnapshot unit, JsonNode candidate) { }
}
