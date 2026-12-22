package io.saasforge.fileparsing.core.toolflow.plan;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;

import java.util.Map;
import java.util.Objects;

/** Server-generated dependency closure stored only in the native immutable Profile version. */
public record FileParseFrozenFlowBinding(String schemaVersion, String compilerVersion,
        ExpressionImplementationManifest compilerImplementation, String definitionDigest, String stageContractDigest,
        StageContractReference stageContract, FileParseFlowPlan plan) {
    public static final String VERSION = "file-parse-frozen-flow/v1";
    public FileParseFrozenFlowBinding {
        if (!VERSION.equals(schemaVersion)) throw new IllegalArgumentException("unsupported frozen flow binding");
        compilerVersion = FileParseFlowContracts.version(compilerVersion); Objects.requireNonNull(compilerImplementation); Objects.requireNonNull(plan);
        definitionDigest = FileParseFlowContracts.digest(definitionDigest); stageContractDigest = FileParseFlowContracts.digest(stageContractDigest);
        Objects.requireNonNull(stageContract);
        if (!stageContractDigest.equals(stageContract.descriptorDigest())) throw new IllegalArgumentException("frozen StageContract digest differs from its reference");
        if (!compilerVersion.equals(plan.compilerVersion()) || !definitionDigest.equals(plan.definition().digest()))
            throw new IllegalArgumentException("frozen flow identity does not match its plan");
    }
    public String digest() {
        return CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(Map.of("version", schemaVersion, "compiler", compilerVersion,
                "implementation", compilerImplementation.digest(), "definition", definitionDigest, "stageContract", stageContractDigest, "stageReference", stageContract, "plan", plan.digest())));
    }
    public record StageContractReference(String code, String version, String implementationDigest, String descriptorDigest) {
        public StageContractReference {
            code = FileParseFlowContracts.code(code); version = FileParseFlowContracts.version(version);
            implementationDigest = FileParseFlowContracts.digest(implementationDigest); descriptorDigest = FileParseFlowContracts.digest(descriptorDigest);
        }
    }
}
