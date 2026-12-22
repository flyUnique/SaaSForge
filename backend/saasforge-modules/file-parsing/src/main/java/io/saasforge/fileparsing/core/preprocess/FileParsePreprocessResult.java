package io.saasforge.fileparsing.core.preprocess;

import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;

/** Immutable successful evidence. Historical generation/attempt are never rebased during reuse. */
public record FileParsePreprocessResult(Long unitId, String planDigest, long generation, int attempt,
        FileParseArtifact artifact, FileParseAffineGeometry geometry, FileParseInputItem derivedInput) {
    public FileParsePreprocessResult {
        if (unitId == null || unitId < 1 || attempt < 1 || generation < 0 || planDigest == null || !planDigest.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("invalid preprocess result identity");
        java.util.Objects.requireNonNull(artifact);
        if (artifact.contentType().startsWith("image/")
                && artifact.artifactRole() != io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.ARCHIVE_MEMBER
                && geometry == null) throw new IllegalArgumentException("transformed image requires geometry");
        if (artifact.artifactRole() == io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.ARCHIVE_MEMBER && derivedInput == null)
            throw new IllegalArgumentException("archive result requires its durable derived input");
        if (derivedInput != null && (!derivedInput.inputItemId().equals(artifact.inputItemId())
                || !derivedInput.tenantId().equals(artifact.tenantId()) || !derivedInput.sourceAppId().equals(artifact.sourceAppId())
                || !derivedInput.requestId().equals(artifact.requestId()) || !derivedInput.fileCode().equals(artifact.fileCode())
                || !derivedInput.checksumSha256().equals(artifact.checksumSha256())))
            throw new IllegalArgumentException("derived input binding mismatch");
        if (geometry != null && (!Integer.valueOf(geometry.outputWidth()).equals(artifact.width())
                || !Integer.valueOf(geometry.outputHeight()).equals(artifact.height())))
            throw new IllegalArgumentException("output geometry dimensions mismatch");
    }
}
