package io.saasforge.fileparsing.core.toolflow.definition;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Exact native host coordinates; ordinary processors are never inferred to be flows. */
public final class FileParseFlowHosts {
    private FileParseFlowHosts() { }
    public static String code(FileParseStageCode stage) { return "flow." + stage.name().toLowerCase(Locale.ROOT).replace('_', '-'); }
    public static boolean isHost(FileParseStageCode stage, String code, String version) { return "1".equals(version) && code(stage).equals(code); }
    public static boolean isHost(StageDefinition stage) { return isHost(stage.stageCode(), stage.processorCode(), stage.processorVersion()); }
    public static Map<String, Object> nativeParameters(StageDefinition stage) {
        return isHost(stage) ? nativeParameters(stage.safeParameters()) : stage.safeParameters();
    }
    /** The graph and mandatory native policy have independent namespaces; neither can override the other. */
    public static Map<String, Object> nativeParameters(Map<String, Object> parameters) {
        if (!Set.of("flow", "contract").containsAll(parameters.keySet())) throw new IllegalArgumentException("FLOW_STAGE_CONFIGURATION_INVALID");
        Object contract = parameters.getOrDefault("contract", Map.of());
        if (!(contract instanceof Map<?, ?> values)) throw new IllegalArgumentException("FLOW_STAGE_CONTRACT_PARAMETERS_INVALID");
        return io.saasforge.common.json.JsonContractSupport.canonicalImmutableMap(values, "Flow native contract");
    }
    /** Native processor/routing views carry policy selections; compiled repair graphs remain owned by the frozen Profile. */
    public static Map<String,Object> processorParameters(FileParseStageCode stage,Map<String,Object> parameters) {
        if(parameters==null || parameters.isEmpty())return Map.of();
        if(stage!=FileParseStageCode.BUSINESS_MATCH || !parameters.containsKey("repair"))return parameters;
        var json=io.saasforge.common.json.JsonContractSupport.strictMapper();
        var copy=json.valueToTree(parameters);boolean changed=false;
        for(var round:copy.path("repair").path("rounds")) {
            if(!round.isObject() || !isHost(FileParseStageCode.EXTRACT,round.path("processorCode").asString(),round.path("processorVersion").asString()))continue;
            if(!round.path("parameters").isObject())throw new IllegalArgumentException("FLOW_REPAIR_PARAMETERS_INVALID");
            ((tools.jackson.databind.node.ObjectNode)round).remove("frozenFlow");
            ((tools.jackson.databind.node.ObjectNode)round.path("parameters")).remove("flow");changed=true;
        }
        return changed?json.convertValue(copy,new tools.jackson.core.type.TypeReference<Map<String,Object>>() {}):parameters;
    }
    public static void verifyFrozenPure(StageDefinition stage) {
        if (!isHost(stage) || !Set.of(FileParseStageCode.CLEAN, FileParseStageCode.MAP, FileParseStageCode.AGGREGATE).contains(stage.stageCode())
                || stage.frozenFlow() == null || stage.frozenTransform() != null || !nativeParameters(stage).isEmpty())
            throw new IllegalArgumentException("FLOW_PURE_FROZEN_BINDING_REQUIRED");
        var definition = FileParseFlowDefinition.parse(io.saasforge.common.json.JsonContractSupport.strictMapper().valueToTree(stage.safeParameters().get("flow")));
        if (stage.frozenFlow().plan().stageCode() != stage.stageCode() || !stage.frozenFlow().plan().targetBindings().isEmpty()
                || !definition.digest().equals(stage.frozenFlow().definitionDigest()))
            throw new IllegalArgumentException("FLOW_PURE_FROZEN_BINDING_DRIFT");
    }
}
