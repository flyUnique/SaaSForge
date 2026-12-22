package io.saasforge.fileparsing.core.stage;

public record CompletedArtifactRef(
        String fileCode,
        String artifactRole,
        String contentType,
        long sizeBytes,
        String checksumSha256
) {

    public CompletedArtifactRef {
        FileParseStageContractValidation.requireText(fileCode, "fileCode");
        FileParseStageContractValidation.requireText(artifactRole, "artifactRole");
        FileParseStageContractValidation.requireContentType(contentType, "contentType");
        FileParseStageContractValidation.requireNonNegativeLong(sizeBytes, "sizeBytes");
        FileParseStageContractValidation.requireSha256(checksumSha256, "checksumSha256");
    }
}
