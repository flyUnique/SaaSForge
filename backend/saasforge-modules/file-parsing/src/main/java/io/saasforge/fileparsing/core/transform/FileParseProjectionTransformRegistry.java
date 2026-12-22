package io.saasforge.fileparsing.core.transform;

import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Draft202012;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.quality.QualityJsonBounds;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseProjectionTransform;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Single bounded execution and dependency gate for trusted pure Java transformations. */
public final class FileParseProjectionTransformRegistry {
    public static final Set<FileParseStageCode> STAGES = Set.of(FileParseStageCode.CLEAN, FileParseStageCode.MAP, FileParseStageCode.AGGREGATE);
    private static final Set<String> RESERVED = Set.of("groupId", "unitCode", "selectedUnitCode", "profileVersionId",
            "tenantId", "sourceAppId", "requestId", "generation", "leaseToken", "proof", "qualityDecision");
    private final Map<String, FileParseProjectionTransform> transforms;
    private final Map<String, FileParseProjectionDescriptor> descriptors;
    private final ObjectMapper mapper;

    public FileParseProjectionTransformRegistry(Collection<FileParseProjectionTransform> plugins, ObjectMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper);
        Map<String, FileParseProjectionTransform> indexed = new LinkedHashMap<>();
        Map<String, FileParseProjectionDescriptor> identities = new LinkedHashMap<>();
        for (var plugin : plugins) {
            var descriptor = Objects.requireNonNull(plugin.descriptor());
            String key = key(descriptor.code(), descriptor.exactVersion());
            if (indexed.putIfAbsent(key, plugin) != null) throw new IllegalArgumentException("duplicate pure transform: " + key);
            identities.put(key, descriptor);
            SchemaRegistry.withDialect(Draft202012.getInstance()).getSchema(descriptor.parameterSchema());
        }
        this.transforms = Map.copyOf(indexed);
        this.descriptors = Map.copyOf(identities);
    }
    public static boolean isBuiltin(String code) { return Set.of("builtin.clean", "builtin.map", "builtin.aggregate").contains(code); }

    public static FileParseProjectionTransformRegistry builtins(ObjectMapper mapper) {
        return new FileParseProjectionTransformRegistry(STAGES.stream()
                .<FileParseProjectionTransform>map(stage -> new BuiltinFileParseProjectionTransform(stage, mapper)).toList(), mapper);
    }
    public List<FileParseProjectionDescriptor> list() { return List.copyOf(descriptors.values()); }
    public FileParseProjectionDescriptor require(String code, String version) {
        var descriptor = descriptors.get(key(code, version));
        if (descriptor == null) throw new IllegalArgumentException("pure transform unavailable: " + code + "@" + version);
        if (!descriptor.equals(transforms.get(key(code, version)).descriptor()))
            throw new IllegalArgumentException("pure transform descriptor changed after registration");
        return descriptor;
    }
    public FileParseTransformBinding binding(StageDefinition stage) {
        var descriptor = require(stage.processorCode(), stage.processorVersion());
        if (stage.stageCode() != descriptor.stage()) throw new IllegalArgumentException("pure transform stage mismatch");
        JsonNode parameters = mapper.valueToTree(stage.safeParameters());
        bound(parameters, descriptor.limits());
        if (!SchemaRegistry.withDialect(Draft202012.getInstance()).getSchema(descriptor.parameterSchema()).validate(parameters).isEmpty())
            throw new IllegalArgumentException("pure transform safeParameters violate parameter Schema");
        return new FileParseTransformBinding(descriptor.code(), descriptor.exactVersion(), descriptor.implementationDigest(),
                descriptor.stage(), CanonicalJson.sha256Hex(descriptor.parameterSchema()), CanonicalJson.sha256Hex(parameters),
                CanonicalJson.sha256Hex(mapper.valueToTree(descriptor)));
    }
    public StageDefinition freeze(StageDefinition stage) {
        if (io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(stage)) { verify(stage); return stage; }
        var binding = binding(stage);
        if (stage.frozenTransform() != null && !stage.frozenTransform().equals(binding))
            throw new IllegalArgumentException("supplied frozen transform differs from server registered dependency");
        return new StageDefinition(stage.stageCode(), stage.processorCode(), stage.processorVersion(), stage.routePolicyCode(),
                stage.weight(), stage.skipped(), stage.safeParameters(), binding);
    }
    public FileParseProfileDefinition freeze(FileParseProfileDefinition definition) {
        var result = definition;
        for (int i = 0; i < definition.stages().size(); i++) {
            var stage = definition.stages().get(i);
            if (!stage.skipped() && STAGES.contains(stage.stageCode())) result = result.withStage(i, freeze(stage));
        }
        return result;
    }
    public void verify(StageDefinition stage) {
        if (io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(stage)) {
            io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.verifyFrozenPure(stage); return;
        }
        if (stage.frozenFlow() != null) throw new IllegalArgumentException("ordinary transform cannot carry a frozen Flow binding");
        if (stage.frozenTransform() == null)
            throw new IllegalArgumentException("transform requires its publication binding");
        var actual = binding(stage);
        if (!stage.frozenTransform().equals(actual))
            throw new IllegalArgumentException("frozen transform implementation, Schema or configuration drift");
    }
    /** Target overrides only a stage that the root actually executes; all callers share this selection. */
    public StageDefinition effectiveStage(FileParseProfileVersion root, FileParseProfileVersion target, FileParseStageCode stage) {
        if (root != null && target != null && !root.appId().equals(target.appId())) throw new IllegalArgumentException("FLOW_EFFECTIVE_STAGE_APP_MISMATCH");
        var rootStage = activeStage(root, stage);
        return effectiveStage(rootStage, target);
    }
    public StageDefinition effectiveStage(StageDefinition rootStage, FileParseProfileVersion target) {
        if (rootStage == null || rootStage.skipped()) return null;
        verify(rootStage);
        var override = activeStage(target, rootStage.stageCode());
        var selected = override == null ? rootStage : override;
        verify(selected);
        return selected;
    }
    public static StageDefinition activeStage(FileParseProfileVersion profile, FileParseStageCode code) {
        if (profile == null) return null;
        var stages = profile.stageConfig().stream().filter(s -> s.stageCode() == code && !s.skipped()).toList();
        if (stages.size() > 1) throw new IllegalArgumentException("pure stages must be unique");
        return stages.isEmpty() ? null : stages.getFirst();
    }
    public FileParseTransformEngine.Result execute(StageDefinition stage, FileParseProjectionInput input) {
        verify(stage);
        var descriptor = require(stage.processorCode(), stage.processorVersion());
        if (!CanonicalJson.sha256Hex(input.parameters()).equals(binding(stage).configurationDigest()))
            throw new IllegalArgumentException("pure execution parameters differ from frozen configuration");
        if (descriptor.stage() != FileParseStageCode.AGGREGATE && input.candidates().size() != 1)
            throw new IllegalArgumentException("CLEAN/MAP require exactly one input root");
        FileParseProjectionBounds.requireInput(input, descriptor.limits(), mapper);
        input.candidates().forEach(candidate -> rejectReserved(candidate.value()));
        var plugin = transforms.get(key(descriptor.code(), descriptor.exactVersion()));
        var first = validateResult(plugin.execute(input), input, descriptor);
        var replay = validateResult(plugin.execute(input), input, descriptor);
        if (!CanonicalJson.sha256Hex(mapper.valueToTree(first)).equals(CanonicalJson.sha256Hex(mapper.valueToTree(replay))))
            throw new IllegalArgumentException("pure transform is non-deterministic");
        return first;
    }
    /** Persist this fact in the stage receipt; a replay compares it and never replaces it. */
    public JsonNode evidence(StageDefinition stage, FileParseProjectionInput input, FileParseTransformEngine.Result result) {
        return mapper.valueToTree(Map.of("binding", binding(stage), "input", input, "roots", input.candidates().stream()
                .map(FileParseProjectionInput.Candidate::rootCode).toList(), "inputDigest", CanonicalJson.sha256Hex(mapper.valueToTree(input)),
                "resultDigest", CanonicalJson.sha256Hex(mapper.valueToTree(result))));
    }

    private FileParseTransformEngine.Result validateResult(FileParseTransformEngine.Result result, FileParseProjectionInput input,
            FileParseProjectionDescriptor descriptor) {
        if (result == null || !result.value().isObject() || result.transformations().size() > descriptor.limits().maximumTraces()
                || result.problems().size() + input.retainedProblems().size() > descriptor.limits().maximumProblems())
            throw new IllegalArgumentException("pure transform result shape or evidence budget invalid");
        FileParseProjectionBounds.requireResult(result, descriptor.limits(), mapper);
        rejectReserved(result.value());
        var outputBudget = new FileParseProjectionBounds.ResultBudget(result.value(), descriptor.limits(), mapper);
        input.retainedProblems().forEach(outputBudget::problem);
        List<FileParseTransformEngine.Trace> traces = new ArrayList<>();
        for (var trace : result.transformations()) {
            String pointer = pointer(trace.sourcePointer());
            int index = 0;
            if (descriptor.stage() == FileParseStageCode.AGGREGATE) {
                if (!pointer.matches("/[0-9]+(?:/.*)?")) throw new IllegalArgumentException("aggregate trace requires its actual input index");
                String[] path = pointer.substring(1).split("/", 2);
                try { index = Integer.parseInt(path[0]); } catch (NumberFormatException invalid) { throw new IllegalArgumentException("invalid input index"); }
                pointer = path.length == 1 ? "" : "/" + path[1];
            }
            if (index >= input.candidates().size()) throw new IllegalArgumentException("trace source is outside real inputs");
            var source = input.candidates().get(index);
            var before = source.value().at(pointer);
            boolean defaulted = isBuiltin(descriptor.code()) && trace.operation() == FileParseTransformEngine.Operation.DEFAULT
                    && before.isMissingNode() && trace.before().isNull();
            if ((!defaulted && (before.isMissingNode() || !canonicalEqual(before, trace.before())))
                    || !source.sourceRefs().containsAll(trace.sourceRefs()))
                throw new IllegalArgumentException("trace must reference its real input value and source");
            pointer(trace.targetPointer());
            var normalized = new FileParseTransformEngine.Trace(trace.sourcePointer(), trace.targetPointer(), trace.ruleId(),
                    trace.ruleVersion(), trace.operation(), source.sourceRefs(), trace.before(), trace.after());
            outputBudget.trace(normalized);
            traces.add(normalized);
        }
        List<FileParseTransformEngine.Problem> problems = new ArrayList<>(input.retainedProblems());
        for (var problem : result.problems()) {
            if (!problem.code().matches("[A-Z][A-Z0-9_]{0,127}") || problem.code().contains("CONTENT_FAILURE")
                    || problem.code().equals("ACCEPT") || problem.message().length() > 4096)
                throw new IllegalArgumentException("transform problems cannot claim content failure or quality acceptance");
            pointer(problem.path());
            if (problem.repair() != null) {
                var repair = problem.repair();
                if (descriptor.stage() != FileParseStageCode.MAP || input.candidates().size() != 1
                        || !canonicalEqual(input.candidates().getFirst().value().at(pointer(repair.sourcePointer())), repair.value())
                        || repair.value().toString().length() > 4096)
                    throw new IllegalArgumentException("deferred mapping requires actual bounded scalar input evidence");
            }
            if (!problems.contains(problem)) {
                outputBudget.problem(problem);
                problems.add(problem);
            }
        }
        var normalized = new FileParseTransformEngine.Result(result.value(), traces, problems);
        FileParseProjectionBounds.requireResult(normalized, descriptor.limits(), mapper);
        return normalized;
    }
    private boolean canonicalEqual(JsonNode first, JsonNode second) { return CanonicalJson.toCanonicalString(first).equals(CanonicalJson.toCanonicalString(second)); }
    private static String pointer(String pointer) {
        if (pointer == null || pointer.length() > 4096 || !pointer.isEmpty() && (!pointer.startsWith("/") || pointer.matches(".*~(?![01]).*")))
            throw new IllegalArgumentException("transform evidence requires a valid JSON pointer");
        return pointer;
    }
    private static void rejectReserved(JsonNode value) {
        if (value.isObject()) for (var entry : value.properties()) {
            if (entry.getKey().startsWith("_fileParse") || RESERVED.contains(entry.getKey()))
                throw new IllegalArgumentException("pure candidate cannot manufacture saasforge identity or proof keys");
            rejectReserved(entry.getValue());
        }
        else if (value.isArray()) value.forEach(FileParseProjectionTransformRegistry::rejectReserved);
    }
    private static void bound(JsonNode value, FileParseProjectionDescriptor.Limits limits) {
        QualityJsonBounds.requireBounded(value, limits.maximumDepth(), limits.maximumNodes(), limits.maximumBytes());
        if (CanonicalJson.toCanonicalBytes(value).length > limits.maximumBytes()) throw new IllegalArgumentException("pure transform byte budget exceeded");
    }
    private static String key(String code, String version) { return code + "@" + version; }
}
