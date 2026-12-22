package io.saasforge.fileparsing.core.toolflow.plan;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;

import java.util.Objects;

/** Publication metadata of a native StageContract; executable guards are registered separately. */
public record FileParseFlowStageSchema(String code, String version, String implementationDigest, FileParseStageCode stage,
        FileParseFlowPortSchema input, FileParseFlowPortSchema output) {
    public FileParseFlowStageSchema {
        code = FileParseFlowContracts.code(code); version = FileParseFlowContracts.version(version);
        implementationDigest = FileParseFlowContracts.digest(implementationDigest);
        Objects.requireNonNull(stage); Objects.requireNonNull(input); Objects.requireNonNull(output);
    }
    public String digest() { return CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(this)); }
}
