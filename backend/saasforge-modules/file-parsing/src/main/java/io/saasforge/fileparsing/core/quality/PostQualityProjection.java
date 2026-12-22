package io.saasforge.fileparsing.core.quality;

import io.saasforge.common.json.LongValueContract;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.transform.FileParseTransformEngine;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.core.transform.FileParseCleaningRules;
import io.saasforge.fileparsing.core.transform.FileParseProjectionInput;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Frozen pure-stage replay, with a separate read-only initial receipt source for ordinary NORMALIZE boundaries. */
public final class PostQualityProjection {
    private static final int MAXIMUM_BYTES = 20 * 1024 * 1024;
    private static final int MAXIMUM_EVIDENCE = 10_000;
    private static final List<FileParseStageCode> STAGES = List.of(FileParseStageCode.CLEAN,
            FileParseStageCode.MAP, FileParseStageCode.AGGREGATE);
    private final ObjectMapper mapper;
    private final FileParseProjectionTransformRegistry transforms;

    public PostQualityProjection(ObjectMapper mapper) {
        this(mapper, FileParseProjectionTransformRegistry.builtins(mapper));
    }

    public PostQualityProjection(ObjectMapper mapper, FileParseProjectionTransformRegistry transforms) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.transforms = Objects.requireNonNull(transforms);
    }

    public Result project(FileParseProfileVersion pipeline, Map<Long, FileParseProfileVersion> targetProfiles,
            Map<String, FileParseUnitSnapshot> selected) {
        return project(pipeline, targetProfiles, selected, null);
    }
    public Result project(FileParseProfileVersion pipeline, Map<Long, FileParseProfileVersion> targetProfiles,
            Map<String, FileParseUnitSnapshot> selected, FileParseQualityFlowProjection flows) {
        return projectWithRoots(pipeline, targetProfiles, selected, selected, flows);
    }
    public Result projectWithRoots(FileParseProfileVersion pipeline, Map<Long, FileParseProfileVersion> targetProfiles,
            Map<String, FileParseUnitSnapshot> selected, Map<String, FileParseUnitSnapshot> roots,
            FileParseQualityFlowProjection flows) {
        return project(pipeline, targetProfiles, selected, roots, flows, null);
    }
    public Result projectInitial(FileParseProfileVersion pipeline, Map<Long, FileParseProfileVersion> targetProfiles,
            Map<String, FileParseUnitSnapshot> selected, FileParseQualityFlowProjection flows,
            FileParseInitialNormalizationProjection normalizations) {
        if(normalizations==null || selected==null || selected.values().stream().anyMatch(unit->unit==null || unit.plan().kind()!=FileParseUnitKind.ROOT))
            throw new IllegalArgumentException("initial normalization requires actual ROOT selections and its receipt source");
        return project(pipeline, targetProfiles, selected, selected, flows, normalizations);
    }
    private Result project(FileParseProfileVersion pipeline,Map<Long,FileParseProfileVersion> targetProfiles,
            Map<String,FileParseUnitSnapshot> selected, Map<String, FileParseUnitSnapshot> roots,
            FileParseQualityFlowProjection flows,FileParseInitialNormalizationProjection normalizations) {
        if (pipeline == null || pipeline.appId() == null || targetProfiles == null || selected == null || selected.isEmpty()) {
            throw new IllegalArgumentException("projection requires explicit pipeline, target bindings and selected roots");
        }
        if(normalizations==null)requirePureStages(pipeline);
        else for(var definition:pipeline.stageConfig())if(!definition.skipped() && STAGES.contains(definition.stageCode()))requirePureStage(definition);
        Map<Long, List<UnitValue>> groups = new TreeMap<>();
        FileParseExecutionScope scope = null;
        long inputBytes = 0;
        for (var entry : new TreeMap<>(selected).entrySet()) {
            var unit = entry.getValue();
            String rootCode = entry.getKey();
            if (rootCode == null || !rootCode.matches("[A-Za-z0-9_.:-]{1,160}") || unit == null
                    || unit.state() != FileParseUnitSnapshot.State.SUCCEEDED
                    || !pipeline.appId().equals(unit.scope().sourceAppId())
                    || scope != null && !scope.equals(unit.scope())
                    || unit.plan().kind() == FileParseUnitKind.STRATEGY
                    || unit.plan().kind() == FileParseUnitKind.ROOT && !rootCode.equals(unit.plan().unitCode())
                    || unit.plan().kind() == FileParseUnitKind.REPAIR && (!rootCode.equals(unit.plan().parentUnitCode())
                        || !Objects.equals(unit.parentAttempt(), unit.plan().repairSource().parentAttempt()))) {
                throw new IllegalArgumentException("selected projection input must identify an exact successful same-scope root or repair");
            }
            scope = unit.scope();
            var profile = targetProfiles.get(unit.plan().groupId());
            if (profile == null || !scope.sourceAppId().equals(profile.appId())
                    || !unit.plan().profileVersionId().equals(profile.profileVersionId())
                    || !unit.plan().businessHandlerCode().equals(profile.businessHandlerCode())) {
                throw new IllegalArgumentException("projection target must match the exact selected Profile and Handler binding");
            }
            JsonNode raw = unit.result();
            io.saasforge.fileparsing.core.transform.FileParseProjectionBounds.requireEnvelope(raw,
                    io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor.Limits.DEFAULT);
            inputBytes += CanonicalJson.toCanonicalBytes(raw).length;
            if (inputBytes > MAXIMUM_BYTES || !CanonicalJson.sha256Hex(raw).equals(unit.resultDigest())) {
                throw new IllegalArgumentException("projection raw results exceed the byte budget or have an invalid digest");
            }
            if (unit.createdArtifactIds().stream().anyMatch(id -> id == null || id < 1)) {
                throw new IllegalArgumentException("projection output artifacts must have valid identities");
            }
            groups.computeIfAbsent(unit.plan().groupId(), ignored -> new ArrayList<>())
                    .add(new UnitValue(rootCode, unit, rawCandidate(raw, unit.plan().groupId()), "extractedUnitCandidates"));
        }
        List<Pending> pending = new ArrayList<>();
        List<FileParseTransformEngine.Problem> problems = new ArrayList<>();
        List<JsonNode> traces = new ArrayList<>();
        Map<Long, JsonNode> candidates = new LinkedHashMap<>();
        List<JsonNode> executions = new ArrayList<>();
        List<JsonNode> flowProofs = new ArrayList<>();
        for (var group : groups.entrySet()) {
            List<UnitValue> values = group.getValue();
            int pendingStart = pending.size(), problemStart = problems.size(), traceStart = traces.size(), executionStart = executions.size();
            var stages=normalizations==null?STAGES:List.of(FileParseStageCode.CLEAN,FileParseStageCode.NORMALIZE,FileParseStageCode.MAP,FileParseStageCode.AGGREGATE);
            for (var stage : stages) {
                var rootStage = activeStage(pipeline, stage);
                if (rootStage == null) continue;
                if(stage==FileParseStageCode.NORMALIZE) {
                    var override=activeStage(targetProfiles.get(group.getKey()),stage);var effective=override==null?rootStage:override;
                    var grouped=new LinkedHashMap<String,FileParseUnitSnapshot>();group.getValue().forEach(value->grouped.put(value.rootCode(),value.unit()));
                    var source=values.stream().map(value->new FileParseProjectionInput.Candidate(value.rootCode(),sourceRefs(value.unit()),value.candidate())).toList();
                    var retained=new ArrayList<>(problems.subList(problemStart,problems.size()));pending.subList(pendingStart,pending.size()).forEach(value->retained.add(value.problem()));
                    var input=new FileParseQualityFlowProjection.Input(group.getKey(),effective,source,grouped,retained,pending.subList(pendingStart,pending.size()),
                            traces.subList(traceStart,traces.size()),executions.subList(executionStart,executions.size()));
                    var normalized=normalizations.verify(input,values.getFirst().sourceView());
                    if(normalized==null || normalized.size()!=source.size())throw new IllegalArgumentException("INITIAL_NORMALIZATION_SOURCE_DRIFT");
                    var next=new ArrayList<UnitValue>();
                    for(int index=0;index<source.size();index++) {
                        var before=source.get(index);var after=normalized.get(index);var original=values.get(index);
                        if(after==null || !before.rootCode().equals(after.rootCode()) || !before.sourceRefs().equals(after.sourceRefs()))
                            throw new IllegalArgumentException("INITIAL_NORMALIZATION_SOURCE_DRIFT");
                        bounded(after.value());next.add(new UnitValue(original.rootCode(),original.unit(),after.value(),original.sourceView()));
                    }
                    values=next;continue;
                }
                var effective = transforms.effectiveStage(rootStage, targetProfiles.get(group.getKey()));
                if (io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(effective)) {
                    if (flows == null) throw new IllegalArgumentException("FLOW_QUALITY_PROJECTION_UNAVAILABLE");
                    var retained = new ArrayList<>(problems.subList(problemStart, problems.size()));
                    pending.subList(pendingStart, pending.size()).forEach(value -> retained.add(value.problem()));
                    var grouped = new LinkedHashMap<String, FileParseUnitSnapshot>();
                    group.getValue().forEach(value -> grouped.put(value.rootCode(), value.unit()));
                    var input = new FileParseQualityFlowProjection.Input(group.getKey(), effective, values.stream().map(value ->
                            new FileParseProjectionInput.Candidate(value.rootCode(), sourceRefs(value.unit()), value.candidate())).toList(), grouped,
                            retained, pending.subList(pendingStart, pending.size()), traces.subList(traceStart, traces.size()), executions.subList(executionStart, executions.size()));
                    var output = flows.apply(input);
                    values = acceptFlow(group.getKey(), values, input, output, pending, problems, traces, executions);
                    flowProofs.add(output.proof());
                    if (stage == FileParseStageCode.AGGREGATE) {
                        if (values.size() != 1) throw new IllegalArgumentException("Flow AGGREGATE must produce one candidate per actual group");
                        candidates.put(group.getKey(), values.getFirst().candidate());
                    }
                    continue;
                }
                ObjectNode rules = rules(effective);
                if (stage == FileParseStageCode.AGGREGATE) {
                    candidates.put(group.getKey(), aggregate(group.getKey(), values, effective, rules, pending, problems, traces, executions));
                } else {
                    List<UnitValue> transformed = new ArrayList<>();
                    for (var value : values) {
                        var execution = FileParseCleaningRules.bind(effective, value.unit(), roots.get(value.rootCode()), mapper, transforms);
                        var input = new FileParseProjectionInput(List.of(new FileParseProjectionInput.Candidate(
                                value.rootCode(), sourceRefs(value.unit()), value.candidate())), mapper.valueToTree(execution.safeParameters()), List.of());
                        var result = transforms.execute(execution, input);
                        executions.add(transforms.evidence(execution, input, result));
                        String targetView = stage == FileParseStageCode.CLEAN ? "cleanedUnitCandidates" : "mappedUnitCandidates";
                        record(group.getKey(), value, result, stage, value.sourceView(), targetView, pending, problems, traces);
                        bounded(result.value());
                        transformed.add(new UnitValue(value.rootCode(), value.unit(), result.value(), targetView));
                    }
                    values = transformed;
                }
            }
            if (!candidates.containsKey(group.getKey())) {
                if (values.size() != 1) throw new IllegalArgumentException("multiple root units require an active explicit AGGREGATE stage");
                candidates.put(group.getKey(), values.getFirst().candidate());
            }
        }
        var result = new Result(candidates, pending, problems, traces, executions, flowProofs);
        JsonNode output = mapper.valueToTree(result);
        io.saasforge.fileparsing.core.transform.FileParseProjectionBounds.requireEnvelope(output,
                io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor.Limits.DEFAULT);
        if (CanonicalJson.toCanonicalBytes(output).length > MAXIMUM_BYTES) {
            throw new IllegalArgumentException("projection output exceeds its byte budget");
        }
        return result;
    }

    /** Shared final acceptance for one initial durable group graph and the same graph under quality replay. */
    public FlowAcceptance acceptFlow(FileParseQualityFlowProjection.Input input,FileParseQualityFlowProjection.Output output,String sourceView) {
        Objects.requireNonNull(input);Objects.requireNonNull(output);
        if(!STAGES.contains(input.stage().stageCode()) || !java.util.Set.of("extractedUnitCandidates","cleanedUnitCandidates","mappedUnitCandidates",
                "extractedCandidateGroups","normalizedCandidateGroups").contains(sourceView)
                || input.candidates().stream().map(FileParseProjectionInput.Candidate::rootCode).distinct().count()!=input.candidates().size())
            throw new IllegalArgumentException("FLOW_PROJECTION_INPUT_INVALID");
        var before=new ArrayList<UnitValue>();
        for(var candidate:input.candidates()) {
            var unit=input.selected().get(candidate.rootCode());
            if(unit==null) {
                if(!input.selected().isEmpty() || input.candidates().size()!=1 || !("group-"+input.groupId()).equals(candidate.rootCode())
                        || !java.util.Set.of("extractedCandidateGroups","normalizedCandidateGroups").contains(sourceView) || candidate.sourceRefs().isEmpty())
                    throw new IllegalArgumentException("FLOW_PROJECTION_INPUT_INVALID");
                before.add(new UnitValue(candidate.rootCode(),null,candidate.value(),sourceView,candidate.sourceRefs()));
            } else {
                if(!input.groupId().equals(unit.plan().groupId()))throw new IllegalArgumentException("FLOW_PROJECTION_INPUT_INVALID");
                before.add(new UnitValue(candidate.rootCode(),unit,candidate.value(),sourceView));
            }
        }
        var pending=new ArrayList<Pending>();var problems=new ArrayList<FileParseTransformEngine.Problem>();
        var traces=new ArrayList<JsonNode>();var executions=new ArrayList<JsonNode>();
        var after=acceptFlow(input.groupId(),before,input,output,pending,problems,traces,executions);
        if(input.stage().stageCode()==FileParseStageCode.AGGREGATE && after.size()!=1)throw new IllegalArgumentException("Flow AGGREGATE must produce one candidate per actual group");
        List<FileParseProjectionInput.Candidate> accepted=mapper.convertValue(output.frame().path("candidates"),
                new tools.jackson.core.type.TypeReference<List<FileParseProjectionInput.Candidate>>() { });
        return new FlowAcceptance(accepted,pending,problems,traces,executions);
    }
    public record FlowAcceptance(List<FileParseProjectionInput.Candidate> candidates,List<Pending> pending,List<FileParseTransformEngine.Problem> problems,
            List<JsonNode> traces,List<JsonNode> executions) {
        public FlowAcceptance {candidates=List.copyOf(candidates);pending=List.copyOf(pending);problems=List.copyOf(problems);
            traces=traces.stream().map(JsonNode::deepCopy).toList();executions=executions.stream().map(JsonNode::deepCopy).toList();}
        @Override public List<JsonNode> traces() {return traces.stream().map(JsonNode::deepCopy).toList();}
        @Override public List<JsonNode> executions() {return executions.stream().map(JsonNode::deepCopy).toList();}
    }
    private List<UnitValue> acceptFlow(Long groupId, List<UnitValue> before, FileParseQualityFlowProjection.Input input,
            FileParseQualityFlowProjection.Output output, List<Pending> pending, List<FileParseTransformEngine.Problem> problems,
            List<JsonNode> traces, List<JsonNode> executions) {
        var frame = output.frame();
        var schema = new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(
                io.saasforge.fileparsing.core.toolflow.schema.FileParseProjectionFrameSchema.projection());
        schema.validateValue(frame);
        if (!groupId.toString().equals(frame.path("source").path("groupId").asString())) throw new IllegalArgumentException("FLOW_PROJECTION_GROUP_DRIFT");
        var roots = new java.util.LinkedHashSet<String>(); frame.path("source").path("rootCodes").forEach(code -> roots.add(code.asString()));
        if (roots.size() != frame.path("source").path("rootCodes").size() || !roots.equals(input.selected().isEmpty()?java.util.Set.of("group-"+groupId):input.selected().keySet()))
            throw new IllegalArgumentException("FLOW_PROJECTION_ROOT_COVERAGE_DRIFT");
        prefix(mapper.valueToTree(input.retainedProblems()), frame.path("retainedProblems"));
        prefix(mapper.valueToTree(input.traces()), frame.path("transformations")); prefix(mapper.valueToTree(input.executions()), frame.path("executions"));
        var sources = new LinkedHashMap<Integer, String>();
        for (var source : frame.path("problemSources")) {
            int index = source.path("problemIndex").intValue();
            if (index < 0 || index >= frame.path("retainedProblems").size() || !roots.contains(source.path("rootCode").asString())
                    || sources.putIfAbsent(index, source.path("rootCode").asString()) != null
                    || !source.path("problemDigest").asString().equals(CanonicalJson.sha256Hex(frame.path("retainedProblems").get(index))))
                throw new IllegalArgumentException("FLOW_PROJECTION_PROBLEM_SOURCE_DRIFT");
        }
        for (int index = input.retainedProblems().size(); index < frame.path("retainedProblems").size(); index++) {
            var problem = io.saasforge.common.json.JsonContractSupport.readContract(frame.path("retainedProblems").get(index), FileParseTransformEngine.Problem.class);
            if (problem.repair() == null) problems.add(problem);
            else {
                var root = sources.get(index);
                if (root == null || input.selected().get(root)==null || input.stage().stageCode() == FileParseStageCode.AGGREGATE) throw new IllegalArgumentException("FLOW_PROJECTION_DEFERRED_ROOT_REQUIRED");
                pending.add(new Pending(groupId, root, input.selected().get(root).resultDigest(), problem));
            }
        }
        var byRoot = new LinkedHashMap<String, UnitValue>(); before.forEach(value -> byRoot.put(value.rootCode(), value));
        for (int index = input.traces().size(); index < frame.path("transformations").size(); index++) {
            var qualified = (ObjectNode) frame.path("transformations").get(index).deepCopy(); var root = qualified.path("rootCode").asString(); qualified.remove("rootCode");
            var value = byRoot.get(root); if (value == null) throw new IllegalArgumentException("FLOW_PROJECTION_TRACE_ROOT_DRIFT");
            var trace = io.saasforge.common.json.JsonContractSupport.readContract(qualified, FileParseTransformEngine.Trace.class);
            String view = switch (input.stage().stageCode()) { case CLEAN -> "cleanedUnitCandidates"; case MAP -> "mappedUnitCandidates"; case AGGREGATE -> "normalizedCandidateGroups"; default -> throw new IllegalArgumentException("FLOW_PURE_STAGE_INVALID"); };
            addTrace(decorate(trace, groupId, value, input.stage().stageCode(), value.sourceView(), view), traces);
        }
        for (int index = input.executions().size(); index < frame.path("executions").size(); index++) executions.add(frame.path("executions").get(index).deepCopy());
        var after = new ArrayList<UnitValue>(); var seen = new java.util.HashSet<String>(); var allRefs = new java.util.LinkedHashSet<String>(); before.forEach(value -> allRefs.addAll(value.references()));
        for (JsonNode candidate : frame.path("candidates")) {
            var value = io.saasforge.common.json.JsonContractSupport.readContract(candidate, FileParseProjectionInput.Candidate.class);
            var previous = byRoot.get(value.rootCode());
            if (previous == null || !seen.add(value.rootCode()) || !new java.util.HashSet<>(value.sourceRefs()).equals(
                    input.stage().stageCode() == FileParseStageCode.AGGREGATE ? allRefs : new java.util.HashSet<>(previous.references())))
                throw new IllegalArgumentException("FLOW_PROJECTION_CANDIDATE_SOURCE_DRIFT");
            after.add(new UnitValue(value.rootCode(), previous.unit(), value.value(), input.stage().stageCode() == FileParseStageCode.CLEAN
                    ? "cleanedUnitCandidates" : input.stage().stageCode() == FileParseStageCode.MAP ? "mappedUnitCandidates" : "normalizedCandidateGroups",value.sourceRefs()));
        }
        if (input.stage().stageCode() != FileParseStageCode.AGGREGATE && !seen.equals(byRoot.keySet())
                || pending.size() + problems.size() > MAXIMUM_EVIDENCE || executions.size() > MAXIMUM_EVIDENCE)
            throw new IllegalArgumentException("FLOW_PROJECTION_COVERAGE_OR_BUDGET");
        return after;
    }
    private static void prefix(JsonNode before, JsonNode after) {
        if (!after.isArray() || before.size() > after.size()) throw new IllegalArgumentException("FLOW_PROJECTION_RETAINED_FACTS_MISSING");
        for (int index = 0; index < before.size(); index++) if (!CanonicalJson.sha256Hex(before.get(index)).equals(CanonicalJson.sha256Hex(after.get(index))))
            throw new IllegalArgumentException("FLOW_PROJECTION_RETAINED_FACTS_DRIFT");
    }

    private JsonNode aggregate(Long groupId, List<UnitValue> units, StageDefinition effective, ObjectNode rules, List<Pending> pending,
            List<FileParseTransformEngine.Problem> problems, List<JsonNode> traces, List<JsonNode> executions) {
        var collected=io.saasforge.fileparsing.core.transform.FileParseAggregationInputs.prepare(units.stream().map(unit->
                new FileParseProjectionInput.Candidate(unit.rootCode(),sourceRefs(unit.unit()),unit.candidate())).toList(),rules,mapper);
        for(int index=0;index<collected.traces().size();index++) {
            var unit=units.get(index);addTrace(decorate(collected.traces().get(index),groupId,unit,FileParseStageCode.AGGREGATE,
                    unit.sourceView(),"aggregationInputs"),traces);
        }
        var input = new FileParseProjectionInput(collected.candidates(), mapper.valueToTree(effective.safeParameters()), List.of());
        var result = transforms.execute(effective, input);
        executions.add(transforms.evidence(effective, input, result));
        for (var trace : result.transformations()) {
            String index = trace.sourcePointer().substring(1).split("/", 2)[0];
            var source = units.get(Integer.parseInt(index));
            addTrace(decorate(trace, groupId, source, FileParseStageCode.AGGREGATE,
                    !rules.has("collectAt") ? source.sourceView() : "aggregationInputs", "normalizedCandidateGroups"), traces);
        }
        recordProblems(groupId, null, result, pending, problems);
        bounded(result.value());
        return result.value();
    }

    private void record(Long groupId, UnitValue unit, FileParseTransformEngine.Result result, FileParseStageCode stage,
            String sourceView, String targetView, List<Pending> pending, List<FileParseTransformEngine.Problem> problems,
            List<JsonNode> traces) {
        for (var trace : result.transformations()) addTrace(decorate(trace, groupId, unit, stage, sourceView, targetView), traces);
        recordProblems(groupId, unit, result, pending, problems);
    }

    private void recordProblems(Long groupId, UnitValue unit, FileParseTransformEngine.Result result,
            List<Pending> pending, List<FileParseTransformEngine.Problem> problems) {
        for (var problem : result.problems()) {
            if (problem.repair() == null) problems.add(problem);
            else {
                if (unit == null) throw new IllegalArgumentException("deferred conversion must have its actual root result source");
                pending.add(new Pending(groupId, unit.rootCode(), unit.unit().resultDigest(), problem));
            }
            if (pending.size() + problems.size() > MAXIMUM_EVIDENCE) {
                throw new IllegalArgumentException("projection problem budget exceeded");
            }
        }
    }

    private ObjectNode decorate(FileParseTransformEngine.Trace trace, Long groupId, UnitValue unit,
            FileParseStageCode stage, String sourceView, String targetView) {
        return FileParseProjectionTrace.qualify(mapper, trace, groupId, stage, unit.rootCode(),
                unit.unit() == null ? null : unit.unit().plan().unitCode(), unit.references(), sourceView, targetView);
    }

    private static List<String> sourceRefs(FileParseUnitSnapshot unit) {
        List<String> result = new ArrayList<>();
        unit.plan().artifactIds().forEach(id -> result.add("artifact:" + id));
        unit.createdArtifactIds().forEach(id -> result.add("artifact:" + id));
        return List.copyOf(result);
    }

    private static void addTrace(JsonNode trace, List<JsonNode> traces) {
        if (traces.size() >= MAXIMUM_EVIDENCE) throw new IllegalArgumentException("projection trace budget exceeded");
        traces.add(trace);
    }

    private JsonNode rawCandidate(JsonNode raw, Long groupId) {
        if (raw == null || !raw.isObject()) throw new IllegalArgumentException("unit raw result must be an object");
        JsonNode candidate;
        if (raw.has("extractedCandidateGroups")) {
            JsonNode groups = raw.get("extractedCandidateGroups");
            if (!groups.isArray() || groups.size() != 1 || !groups.get(0).isObject()) {
                throw new IllegalArgumentException("unit raw result must contain exactly its own extracted group");
            }
            JsonNode group = groups.get(0);
            JsonNode identity = group.get("groupId");
            Long actual = LongValueContract.positiveString(identity != null && identity.isTextual() ? identity.textValue() : null, "raw groupId");
            if (!groupId.equals(actual)) throw new IllegalArgumentException("unit raw group does not match its frozen identity");
            candidate = group.get("candidate");
        } else candidate = raw.get("extractedCandidate");
        if (candidate == null || !candidate.isObject()) throw new IllegalArgumentException("unit raw result requires an extracted object candidate");
        bounded(candidate);
        return candidate.deepCopy();
    }

    private ObjectNode rules(StageDefinition effective) {
        JsonNode rules = mapper.valueToTree(effective.safeParameters().get("rules"));
        if (rules.isNull()) rules = mapper.createObjectNode().put("version", "builtin-" + effective.stageCode().name().toLowerCase(Locale.ROOT) + "-1");
        if (!rules.isObject()) throw new IllegalArgumentException("transform rules must be an object");
        bounded(rules);
        return (ObjectNode) rules.deepCopy();
    }

    private static StageDefinition activeStage(FileParseProfileVersion profile, FileParseStageCode stage) {
        var stages = profile.stageConfig().stream().filter(definition -> definition.stageCode() == stage && !definition.skipped()).toList();
        if (stages.size() > 1) throw new IllegalArgumentException("projection stages must be unique");
        return stages.isEmpty() ? null : stages.getFirst();
    }

    private void requirePureStages(FileParseProfileVersion profile) {
        for (var definition : profile.stageConfig()) {
            if (definition.skipped()) continue;
            if (definition.stageCode() == FileParseStageCode.NORMALIZE) {
                throw new IllegalArgumentException("post-quality projection cannot replay NORMALIZE");
            }
            if (STAGES.contains(definition.stageCode())) requirePureStage(definition);
        }
    }

    private void requirePureStage(StageDefinition definition) { transforms.verify(definition); }

    private static void bounded(JsonNode value) {
        QualityJsonBounds.requireBounded(value, 64, 200_000, MAXIMUM_BYTES);
    }

    private record UnitValue(String rootCode, FileParseUnitSnapshot unit, JsonNode candidate, String sourceView,List<String> references) {
        private UnitValue(String rootCode,FileParseUnitSnapshot unit,JsonNode candidate,String sourceView) {this(rootCode,unit,candidate,sourceView,sourceRefs(unit));}
        private UnitValue {references=List.copyOf(references);}
    }

    public record Pending(Long groupId, String unitCode, String sourceResultDigest,
            FileParseTransformEngine.Problem problem) {
        public Pending {
            if (groupId == null || groupId < 1 || unitCode == null || !unitCode.matches("[A-Za-z0-9_.:-]{1,160}")
                    || sourceResultDigest == null || !sourceResultDigest.matches("[a-f0-9]{64}")
                    || problem == null || problem.repair() == null || problem.blocking()) {
                throw new IllegalArgumentException("pending projection evidence requires the exact source and deferred conversion");
            }
        }
        public static Pending fromPayload(JsonNode value) {
            if(value==null || !value.isObject() || !java.util.Set.copyOf(value.propertyNames()).equals(java.util.Set.of("groupId","unitCode","sourceResultDigest","problem"))
                    || !value.path("groupId").isString() || !value.path("unitCode").isString() || !value.path("sourceResultDigest").isString())
                throw new IllegalArgumentException("pending mapping requires canonical typed identities");
            return new Pending(LongValueContract.positiveString(value.path("groupId").asString(),"pending group"),value.path("unitCode").asString(),
                    value.path("sourceResultDigest").asString(),io.saasforge.common.json.JsonContractSupport.readContract(value.path("problem"),FileParseTransformEngine.Problem.class));
        }
        public Map<String,Object> payload(ObjectMapper mapper) {
            return Map.of("groupId",groupId.toString(),"unitCode",unitCode,"sourceResultDigest",sourceResultDigest,
                    "problem",Objects.requireNonNull(mapper).valueToTree(problem));
        }
    }

    public record Result(Map<Long, JsonNode> candidates, List<Pending> pending,
            List<FileParseTransformEngine.Problem> problems, List<JsonNode> traces, List<JsonNode> executions, List<JsonNode> flowProofs) {
        public Result(Map<Long, JsonNode> candidates, List<Pending> pending, List<FileParseTransformEngine.Problem> problems,
                List<JsonNode> traces, List<JsonNode> executions) { this(candidates, pending, problems, traces, executions, List.of()); }
        public Result {
            candidates = copyCandidates(candidates);
            executions = executions.stream().map(JsonNode::deepCopy).toList();
            pending = List.copyOf(pending);
            problems = List.copyOf(problems);
            traces = traces.stream().map(JsonNode::deepCopy).toList();
            flowProofs = flowProofs.stream().map(JsonNode::deepCopy).toList();
        }
        @Override public List<JsonNode> executions() { return executions.stream().map(JsonNode::deepCopy).toList(); }
        @Override public Map<Long, JsonNode> candidates() { return copyCandidates(candidates); }
        @Override public List<JsonNode> traces() { return traces.stream().map(JsonNode::deepCopy).toList(); }
        @Override public List<JsonNode> flowProofs() { return flowProofs.stream().map(JsonNode::deepCopy).toList(); }
        private static Map<Long, JsonNode> copyCandidates(Map<Long, JsonNode> values) {
            Map<Long, JsonNode> copy = new LinkedHashMap<>();
            values.forEach((id, candidate) -> copy.put(id, candidate.deepCopy()));
            return Collections.unmodifiableMap(copy);
        }
    }
}
