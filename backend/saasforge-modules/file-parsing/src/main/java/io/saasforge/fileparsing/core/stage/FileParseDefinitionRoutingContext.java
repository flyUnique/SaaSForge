package io.saasforge.fileparsing.core.stage;

import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import java.util.Map;
import java.util.Objects;

/** Pure configuration contract: no runtime request, tenant, actor, workspace or execution identity. */
public record FileParseDefinitionRoutingContext(Long appId, FileParseStageCode stageCode,
        FileParseProfileDefinition.InputPolicy inputPolicy, Map<String, Object> safeParameters) {
    public FileParseDefinitionRoutingContext {
        if (appId == null || appId <= 0) throw new IllegalArgumentException("A positive definition App is required");
        Objects.requireNonNull(stageCode); Objects.requireNonNull(inputPolicy);
        safeParameters = io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.processorParameters(stageCode,safeParameters);
        safeParameters = FileParseStageContractValidation.copySafeObjectMap(safeParameters, "safeParameters", false);
    }
}
