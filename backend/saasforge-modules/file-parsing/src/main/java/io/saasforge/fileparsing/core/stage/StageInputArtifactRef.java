package io.saasforge.fileparsing.core.stage;

import java.net.URI;
import java.time.Instant;
import java.util.Map;

public record StageInputArtifactRef(
        String fileCode,
        String artifactRole,
        String safeFilename,
        String contentType,
        long sizeBytes,
        String checksumSha256,
        URI downloadUrl,
        Map<String, String> downloadHeaders,
        Instant expiresAt
) {

    public StageInputArtifactRef {
        FileParseStageContractValidation.requireText(fileCode, "fileCode");
        FileParseStageContractValidation.requireText(artifactRole, "artifactRole");
        FileParseStageContractValidation.requireSafeFilename(safeFilename, "safeFilename");
        FileParseStageContractValidation.requireContentType(contentType, "contentType");
        FileParseStageContractValidation.requireNonNegativeLong(sizeBytes, "sizeBytes");
        FileParseStageContractValidation.requireSha256(checksumSha256, "checksumSha256");
        FileParseStageContractValidation.requireHttpUri(downloadUrl, "downloadUrl");
        downloadHeaders = FileParseStageContractValidation.copyStringMap(downloadHeaders, "downloadHeaders");
        FileParseStageContractValidation.requireInstant(expiresAt, "expiresAt");
    }
}
