package io.saasforge.fileparsing.core.quality;

import io.saasforge.common.json.JsonValues;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Frozen bounded post-transform repair configuration, independent of runtime identities and providers. */
public final class PostQualityConfiguration {
    private static final ObjectMapper RULE_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Set<String> WRAPPERS = Set.of("document.route", "document.repair-attempt", "document.post-quality-repair");
    private static final Set<FileParseStageCode> PURE_STAGES = Set.of(FileParseStageCode.CLEAN, FileParseStageCode.MAP,
            FileParseStageCode.AGGREGATE);

    private PostQualityConfiguration() { }

    public static List<Round> parse(Map<String, Object> matchParameters, ObjectMapper mapper) {
        JsonNode root = mapper.valueToTree(matchParameters);
        QualityJsonBounds.requireBounded(root, 48, 100_000, 2 * 1024 * 1024);
        QualityJsonBounds.requireObject(root, Set.of("repair"));
        if (!root.has("repair")) return List.of();
        JsonNode repair = root.get("repair");
        QualityJsonBounds.requireObject(repair, Set.of("rounds"));
        JsonNode rounds = repair.path("rounds");
        if (!rounds.isArray() || rounds.isEmpty() || rounds.size() > 2)
            throw new IllegalArgumentException("post-quality repair requires one or two explicit rounds");
        List<Round> result = new ArrayList<>();
        Set<String> codes = new HashSet<>();
        for (JsonNode entry : rounds) {
            QualityJsonBounds.requireObject(entry, Set.of("code", "processorCode", "processorVersion", "parameters", "inputRecipe", "frozenFlow"));
            String code = text(entry, "code", 64);
            String processor = text(entry, "processorCode", 128);
            String version = text(entry, "processorVersion", 64);
            if (!codes.add(code) || ExtractionStrategyConfiguration.recursive(processor) || WRAPPERS.contains(processor))
                throw new IllegalArgumentException("repair round codes must be distinct and delegates cannot recurse");
            JsonNode parameters = entry.get("parameters");
            if (parameters == null || !parameters.isObject()) throw new IllegalArgumentException("repair delegate parameters must be an explicit object");
            if (!io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(FileParseStageCode.EXTRACT, processor, version))
                QualityJsonBounds.requireBounded(entry, 24, 10_000, 65_536);
            var frozen = entry.path("frozenFlow").isMissingNode() || entry.path("frozenFlow").isNull() ? null
                    : io.saasforge.common.json.JsonContractSupport.readContract(entry.path("frozenFlow"),
                            io.saasforge.fileparsing.core.toolflow.plan.FileParseFrozenFlowBinding.class);
            result.add(new Round(code, processor, version, mapper.convertValue(parameters, new TypeReference<Map<String, Object>>() { }),
                    io.saasforge.fileparsing.core.preprocess.FileParseInputRecipe.parse(entry.get("inputRecipe"), mapper), frozen));
        }
        if (result.stream().noneMatch(Round::usesFlowHost)) QualityJsonBounds.requireBounded(root, 24, 10_000, 65_536);
        return List.copyOf(result);
    }

    public static boolean required(FileParseProfileVersion profile) {
        for (var stage : profile.stageConfig()) {
            if (stage.skipped()) continue;
            if (stage.stageCode() == FileParseStageCode.BUSINESS_MATCH
                    && io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.nativeParameters(stage).containsKey("repair")) return true;
            if (stage.stageCode() == FileParseStageCode.MAP && pendingMapping(stage)) return true;
        }
        return false;
    }

    public static Map<String, Object> matchParameters(FileParseProfileVersion target, FileParseProfileVersion root) {
        var source = matchSource(target, root);
        var stage = source.stageConfig().stream().filter(value -> !value.skipped() && value.stageCode() == FileParseStageCode.BUSINESS_MATCH).findFirst().orElseThrow();
        return io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.nativeParameters(stage);
    }
    public static FileParseProfileVersion matchSource(FileParseProfileVersion target, FileParseProfileVersion root) {
        if (!target.appId().equals(root.appId())) throw new IllegalArgumentException("quality policy cannot cross Apps");
        if (ownsRepairPolicy(target.stageConfig())) return target;
        var rootMatches = root.stageConfig().stream()
                .filter(stage -> !stage.skipped() && stage.stageCode() == FileParseStageCode.BUSINESS_MATCH).toList();
        if (rootMatches.size() != 1) throw new IllegalArgumentException("root Profile requires one active BUSINESS_MATCH stage");
        return root;
    }

    /** The same immutable policy-source rule is used by native persistence ownership checks. */
    public static boolean ownsRepairPolicy(List<FileParseProfileDefinition.StageDefinition> stages) {
        var targetMatches = stages.stream()
                .filter(stage -> !stage.skipped() && stage.stageCode() == FileParseStageCode.BUSINESS_MATCH).toList();
        if (targetMatches.size() > 1) throw new IllegalArgumentException("target Profile has ambiguous active BUSINESS_MATCH stages");
        if (!targetMatches.isEmpty() && io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.nativeParameters(targetMatches.getFirst()).containsKey("repair"))
            return true;
        return false;
    }

    public static void validatePipeline(FileParseProfileVersion profile, ObjectMapper mapper) {
        validatePipeline(profile, mapper, FileParseProjectionTransformRegistry.builtins(mapper));
    }
    public static void validatePipeline(FileParseProfileVersion profile, ObjectMapper mapper, FileParseProjectionTransformRegistry transforms) {
        if (!required(profile)) return;
        var active = profile.stageConfig().stream().filter(stage -> !stage.skipped()).toList();
        var match = require(active, FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "2");
        if (parse(io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.nativeParameters(match), mapper).isEmpty()) throw new IllegalArgumentException("repairOnInvalid requires explicit post-quality repair rounds");
        var extraction = active.stream().filter(stage -> stage.stageCode() == FileParseStageCode.EXTRACT).toList();
        if (extraction.size() != 1) throw new IllegalArgumentException("post-quality configuration requires one active EXTRACT stage");
        boolean routed = active.stream().anyMatch(stage -> stage.stageCode() == FileParseStageCode.ROUTE
                || "document.routed-extract".equals(stage.processorCode()));
        if (routed) validateReplayStages(profile, transforms);
        else {
            String processor = extraction.getFirst().processorCode();
            if (WRAPPERS.contains(processor) || ExtractionStrategyConfiguration.ATTEMPT_PROCESSOR.equals(processor))
                throw new IllegalArgumentException("post-quality target extraction must be a concrete processor or strategy");
            validatePureStages(active, false, transforms);
        }
    }

    public static void validateReplayStages(FileParseProfileVersion profile) {
        validateReplayStages(profile, FileParseProjectionTransformRegistry.builtins(RULE_MAPPER));
    }
    public static void validateReplayStages(FileParseProfileVersion profile, FileParseProjectionTransformRegistry transforms) {
        var active = profile.stageConfig().stream().filter(stage -> !stage.skipped()).toList();
        require(active, FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "2");
        require(active, FileParseStageCode.ROUTE, "document.route", "1");
        require(active, FileParseStageCode.EXTRACT, "document.routed-extract", "1");
        validatePureStages(active, true, transforms);
    }

    private static void validatePureStages(List<FileParseProfileDefinition.StageDefinition> active, boolean replayRoot, FileParseProjectionTransformRegistry transforms) {
        for (var stage : active) {
            if (replayRoot && stage.stageCode() == FileParseStageCode.NORMALIZE)
                throw new IllegalArgumentException("post-quality document repair cannot replay NORMALIZE");
            if (!PURE_STAGES.contains(stage.stageCode())) continue;
            if (io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(stage)) {
                if (!io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.nativeParameters(stage).isEmpty())
                    throw new IllegalArgumentException("pure Flow has no native policy parameters");
                if (stage.frozenFlow() != null) io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.verifyFrozenPure(stage);
                else io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition.parse(RULE_MAPPER.valueToTree(stage.safeParameters().get("flow")));
            } else transforms.binding(stage);
        }
    }

    private static FileParseProfileDefinition.StageDefinition require(List<FileParseProfileDefinition.StageDefinition> active,
            FileParseStageCode code, String processor, String version) {
        var stages = active.stream().filter(stage -> stage.stageCode() == code).toList();
        if (stages.size() != 1 || !(processor.equals(stages.getFirst().processorCode()) && version.equals(stages.getFirst().processorVersion())
                || io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(stages.getFirst())))
            throw new IllegalArgumentException("post-quality repair requires active " + code + " " + processor + "@" + version);
        return stages.getFirst();
    }

    private static boolean pendingMapping(Map<String, Object> parameters) {
        JsonNode rules = RULE_MAPPER.valueToTree(parameters.get("rules"));
        QualityJsonBounds.requireBounded(rules, 24, 10_000, 65_536);
        return pendingFields(rules);
    }
    private static boolean pendingMapping(FileParseProfileDefinition.StageDefinition stage) {
        if (!io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(stage)) return pendingMapping(stage.safeParameters());
        var definition = stage.frozenFlow() == null
                ? io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition.parse(RULE_MAPPER.valueToTree(stage.safeParameters().get("flow")))
                : stage.frozenFlow().plan().definition();
        return pendingMapping(definition.body());
    }
    private static boolean pendingMapping(io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition node) {
        if (node instanceof io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Tool tool && pendingMapping(tool.parameters())) return true;
        return node.children().stream().anyMatch(PostQualityConfiguration::pendingMapping);
    }

    private static boolean pendingFields(JsonNode rules) {
        for (JsonNode field : rules.path("fields")) {
            if (field.path("repairOnInvalid").isBoolean() && field.path("repairOnInvalid").booleanValue()) return true;
            if (pendingFields(field.path("items"))) return true;
        }
        return false;
    }

    public static JsonNode schema(ObjectMapper mapper) {
        ObjectNode root = mapper.createObjectNode().put("type", "object").put("additionalProperties", false);
        ObjectNode repair = root.putObject("properties").putObject("repair").put("type", "object").put("additionalProperties", false);
        repair.putArray("required").add("rounds");
        ObjectNode round = repair.putObject("properties").putObject("rounds").put("type", "array")
                .put("minItems", 1).put("maxItems", 2).putObject("items").put("type", "object").put("additionalProperties", false);
        round.putArray("required").add("code").add("processorCode").add("processorVersion").add("parameters");
        ObjectNode properties = round.putObject("properties");
        properties.putObject("code").put("type", "string").put("pattern", "^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$");
        properties.putObject("processorCode").put("type", "string").put("pattern", "^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$");
        properties.putObject("processorVersion").put("type", "string").put("pattern", "^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$");
        properties.putObject("parameters").put("type", "object");
        properties.putObject("frozenFlow").put("type", "object").put("readOnly", true);
        properties.set("inputRecipe", io.saasforge.fileparsing.core.preprocess.FileParseInputRecipe.schema(mapper));
        return root;
    }

    private static String text(JsonNode entry, String key, int maximum) {
        JsonNode value = entry.get(key);
        if (value == null || !value.isString() || !value.stringValue().matches("[A-Za-z0-9][A-Za-z0-9._-]{0," + (maximum - 1) + "}"))
            throw new IllegalArgumentException("repair round " + key + " must be explicit and bounded");
        return value.stringValue();
    }

    public static List<Round> rounds(FileParseProfileDefinition.StageDefinition stage) {
        if (stage.stageCode() != FileParseStageCode.BUSINESS_MATCH) return List.of();
        var policy = io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.nativeParameters(stage);
        return policy.containsKey("repair") ? parse(policy, RULE_MAPPER) : List.of();
    }
    public static FileParseProfileDefinition.StageDefinition withPolicy(FileParseProfileDefinition.StageDefinition stage, Map<String, Object> policy) {
        var parameters = new java.util.LinkedHashMap<>(stage.safeParameters());
        if (io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(stage)) parameters.put("contract", policy);
        else { parameters.clear(); parameters.putAll(policy); }
        return new FileParseProfileDefinition.StageDefinition(stage.stageCode(), stage.processorCode(), stage.processorVersion(), stage.routePolicyCode(),
                stage.weight(), stage.skipped(), parameters, stage.frozenTransform(), stage.frozenFlow());
    }
    public static FileParseProfileDefinition.StageDefinition logicalStage(FileParseProfileDefinition.StageDefinition stage) {
        if (rounds(stage).stream().noneMatch(round -> round.frozenFlow() != null)) return stage;
        var policy = (ObjectNode) RULE_MAPPER.valueToTree(io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.nativeParameters(stage));
        for (var round : policy.path("repair").path("rounds")) ((ObjectNode) round).remove("frozenFlow");
        return withPolicy(stage, RULE_MAPPER.convertValue(policy, new TypeReference<Map<String, Object>>() { }));
    }
    public record Round(String code, String processorCode, String processorVersion, Map<String, Object> parameters,
            io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe inputRecipe,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            io.saasforge.fileparsing.core.toolflow.plan.FileParseFrozenFlowBinding frozenFlow) {
        public Round(String code, String processorCode, String processorVersion, Map<String, Object> parameters) {
            this(code, processorCode, processorVersion, parameters, null, null);
        }
        public Round(String code, String processorCode, String processorVersion, Map<String, Object> parameters,
                io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe inputRecipe) {
            this(code, processorCode, processorVersion, parameters, inputRecipe, null);
        }
        public Round {
            parameters = JsonValues.immutableJsonMap(parameters, "post-quality repair delegate parameters");
            if (frozenFlow != null && !io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(FileParseStageCode.EXTRACT, processorCode, processorVersion))
                throw new IllegalArgumentException("ordinary repair cannot carry a frozen Flow");
        }
        public boolean usesFlowHost() { return io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(FileParseStageCode.EXTRACT, processorCode, processorVersion); }
    }
}
