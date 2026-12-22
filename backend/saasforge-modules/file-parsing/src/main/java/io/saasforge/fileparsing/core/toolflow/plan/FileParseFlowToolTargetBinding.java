package io.saasforge.fileparsing.core.toolflow.plan;

import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import java.util.Objects;

/** Server-qualified exact target. Credentials and transport addresses are never part of this public frozen reference. */
public record FileParseFlowToolTargetBinding(Long consumerAppId, String toolCode, String toolVersion, String parametersDigest,
        Kind kind, String targetCode, String targetVersion, String targetDefinitionDigest, String bindingDigest,
        ExpressionImplementationManifest implementation) {
    public enum Kind { PREPROCESS, OCR, AI, REMOTE_TOOL, BUSINESS_READ }
    public FileParseFlowToolTargetBinding {
        consumerAppId = FileParseFlowContracts.positiveId(consumerAppId);
        toolCode = FileParseFlowContracts.code(toolCode); toolVersion = FileParseFlowContracts.version(toolVersion);
        parametersDigest = FileParseFlowContracts.digest(parametersDigest); Objects.requireNonNull(kind);
        targetCode = FileParseFlowContracts.text(targetCode, "native target code");
        if (targetCode.length() > 128) throw new IllegalArgumentException("native target code exceeds its budget");
        targetVersion = FileParseFlowContracts.version(targetVersion);
        targetDefinitionDigest = FileParseFlowContracts.digest(targetDefinitionDigest); bindingDigest = FileParseFlowContracts.digest(bindingDigest);
        Objects.requireNonNull(implementation);
    }
    public Reference reference() {
        return new Reference(consumerAppId, toolCode, toolVersion, parametersDigest, kind, targetCode, targetVersion,
                targetDefinitionDigest, bindingDigest, implementation.digest());
    }
    /** Compact immutable Run header; complete SDK/algorithm manifests stay in the exact Profile/Debug definition. */
    public record Reference(Long consumerAppId, String toolCode, String toolVersion, String parametersDigest, Kind kind,
            String targetCode, String targetVersion, String targetDefinitionDigest, String bindingDigest, String implementationDigest) {
        public Reference {
            consumerAppId = FileParseFlowContracts.positiveId(consumerAppId); toolCode = FileParseFlowContracts.code(toolCode);
            toolVersion = FileParseFlowContracts.version(toolVersion); parametersDigest = FileParseFlowContracts.digest(parametersDigest);
            Objects.requireNonNull(kind); targetCode = FileParseFlowContracts.text(targetCode, "native target code");
            if (targetCode.length() > 128) throw new IllegalArgumentException("native target code exceeds its budget");
            targetVersion = FileParseFlowContracts.version(targetVersion); targetDefinitionDigest = FileParseFlowContracts.digest(targetDefinitionDigest);
            bindingDigest = FileParseFlowContracts.digest(bindingDigest);
            if (implementationDigest == null || !implementationDigest.matches("sha256:[a-f0-9]{64}"))
                throw new IllegalArgumentException("native expression-style implementation manifest digest required");
        }
    }
}
