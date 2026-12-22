package io.saasforge.fileparsing.core.preprocess;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import tools.jackson.databind.json.JsonMapper;

public record FileParsePreprocessPlan(String unitCode, Long sourceArtifactId, String inputDigest,
        Integer pageIndex, int order, FileParsePreprocessRecipe recipe, FileParseArtifactRole outputRole,
        FileParseArtifactRelationType relationType, Long maximumBatchOutputBytes,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) PdfRecoveryAttempt recoveryAttempt) {
    public FileParsePreprocessPlan(String unitCode, Long sourceArtifactId, String inputDigest, Integer pageIndex, int order,
            FileParsePreprocessRecipe recipe, FileParseArtifactRole outputRole, FileParseArtifactRelationType relationType, Long maximumBatchOutputBytes) {
        this(unitCode, sourceArtifactId, inputDigest, pageIndex, order, recipe, outputRole, relationType, maximumBatchOutputBytes, null);
    }
    public record PdfRecoveryAttempt(String primaryUnitCode, String primaryPlanDigest, String policyDigest, int attemptIndex) {
        public PdfRecoveryAttempt {
            if (primaryUnitCode == null || primaryUnitCode.isBlank() || primaryPlanDigest == null || !primaryPlanDigest.matches("[0-9a-f]{64}")
                    || policyDigest == null || !policyDigest.matches("[0-9a-f]{64}") || attemptIndex < 1 || attemptIndex > 3)
                throw new IllegalArgumentException("invalid frozen PDF recovery relationship");
        }
    }
    public FileParsePreprocessPlan(String unitCode, Long sourceArtifactId, String inputDigest, Integer pageIndex, int order,
            FileParsePreprocessRecipe recipe, FileParseArtifactRole outputRole, FileParseArtifactRelationType relationType) {
        this(unitCode, sourceArtifactId, inputDigest, pageIndex, order, recipe, outputRole, relationType, null);
    }
    public FileParsePreprocessPlan {
        if (unitCode == null || !unitCode.matches("[A-Za-z0-9_.:-]{1,180}") || sourceArtifactId == null || sourceArtifactId < 1
                || inputDigest == null || !inputDigest.matches("[0-9a-f]{64}") || pageIndex != null && pageIndex < 0 || order < 0)
            throw new IllegalArgumentException("invalid preprocessing plan");
        if (maximumBatchOutputBytes != null && maximumBatchOutputBytes < 1)
            throw new IllegalArgumentException("batch byte budget must be positive");
        java.util.Objects.requireNonNull(recipe);
        java.util.Objects.requireNonNull(outputRole);
        java.util.Objects.requireNonNull(relationType);
    }
    public String digest() { return CanonicalJson.sha256Hex(new JsonMapper().valueToTree(this)); }
}
