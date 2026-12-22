package io.saasforge.fileparsing.core.flow;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.saasforge.common.json.JsonValues;
import java.util.List;
import java.util.Map;

/** Frozen execution configuration, separate from editable business JSON. */
public record FileParseUnitPlan(
        String unitCode, Long groupId, List<Long> artifactIds,
        Long profileVersionId, String businessHandlerCode,
        String processorCode, String processorVersion,
        Map<String, Object> parameters, String inputDigest,
        @JsonInclude(JsonInclude.Include.NON_NULL) String parentUnitCode,
        FileParseUnitKind kind,
        @JsonInclude(JsonInclude.Include.NON_NULL) FileParseRepairSource repairSource,
        @JsonInclude(JsonInclude.Include.NON_NULL) FileParseDerivedInputBinding derivedInputBinding,
        @JsonInclude(JsonInclude.Include.NON_NULL) FileParseBusinessRouteBinding routingBinding
) {
    public boolean usesFlowHost() {
        return io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(
                io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT, processorCode, processorVersion);
    }
    /** Native routing evidence remains in the frozen plan/digest, outside the Flow configuration namespaces. */
    public Map<String,Object> processorParameters() {
        if(!usesFlowHost())return parameters;
        var configured=new java.util.LinkedHashMap<>(parameters);configured.remove("_fileParseDecision");
        io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.nativeParameters(configured);
        return Map.copyOf(configured);
    }
    public FileParseUnitPlan(String unitCode, Long groupId, List<Long> artifactIds, Long profileVersionId,
            String businessHandlerCode, String processorCode, String processorVersion, Map<String, Object> parameters,
            String inputDigest, String parentUnitCode, FileParseUnitKind kind, FileParseRepairSource repairSource) {
        this(unitCode, groupId, artifactIds, profileVersionId, businessHandlerCode, processorCode, processorVersion,
                parameters, inputDigest, parentUnitCode, kind, repairSource, null);
    }
    public FileParseUnitPlan(String unitCode, Long groupId, List<Long> artifactIds, Long profileVersionId,
            String businessHandlerCode, String processorCode, String processorVersion, Map<String, Object> parameters,
            String inputDigest, String parentUnitCode, FileParseUnitKind kind, FileParseRepairSource repairSource,
            FileParseDerivedInputBinding derivedInputBinding) {
        this(unitCode, groupId, artifactIds, profileVersionId, businessHandlerCode, processorCode, processorVersion,
                parameters, inputDigest, parentUnitCode, kind, repairSource, derivedInputBinding, null);
    }

    public FileParseUnitPlan {
        if (routingBinding != null && kind != FileParseUnitKind.ROOT) {
            throw new IllegalArgumentException("only a routed root may carry a business route binding");
        }
        if (derivedInputBinding != null && (kind == FileParseUnitKind.ROOT
                || !derivedInputBinding.sources().stream().map(FileParseDerivedInputBinding.Source::artifactId).toList().equals(artifactIds)))
            throw new IllegalArgumentException("derived inputs require exact child artifact identities");
        if (unitCode == null || !unitCode.matches("[A-Za-z0-9_.:-]{1,160}")
                || groupId == null || groupId < 1 || profileVersionId == null || profileVersionId < 1) {
            throw new IllegalArgumentException("unit requires valid identity, group and Profile version");
        }
        for (String code : List.of(businessHandlerCode, processorCode, processorVersion, inputDigest)) {
            if (code == null || code.isBlank() || !code.equals(code.trim())) {
                throw new IllegalArgumentException("unit configuration must be explicit");
            }
        }
        if (kind == null || kind == FileParseUnitKind.ROOT && (parentUnitCode != null || repairSource != null)
                || kind == FileParseUnitKind.STRATEGY && (parentUnitCode == null || repairSource != null)
                || kind == FileParseUnitKind.REPAIR && (parentUnitCode == null || repairSource == null)) {
            throw new IllegalArgumentException("unit kind requires its explicit parent and repair source contract");
        }
        artifactIds = List.copyOf(artifactIds);
        if (artifactIds.isEmpty() || artifactIds.stream().anyMatch(id -> id == null || id < 1)
                || artifactIds.stream().distinct().count() != artifactIds.size()) {
            throw new IllegalArgumentException("unit requires distinct positive source artifacts");
        }
        parameters = JsonValues.immutableJsonMap(parameters == null ? Map.of() : parameters, "unit parameters");
        if (parentUnitCode != null && (!parentUnitCode.matches("[A-Za-z0-9_.:-]{1,160}")
                || parentUnitCode.equals(unitCode))) {
            throw new IllegalArgumentException("attempt requires a distinct canonical parent unit code");
        }
    }
}
