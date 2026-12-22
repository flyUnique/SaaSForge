package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.stage.FileParseStorageProof;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import java.util.Objects;
import java.time.Instant;
import java.util.Set;

public record ResolveFileParseInputArtifactCommand(
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        String fileCode,
        String inputDigest,
        Set<String> allowedContentTypes,
        FileParseArtifactRole artifactRole,
        Instant expiresNoLaterThan,
        FileParseStorageProof storageProof
) {

    public ResolveFileParseInputArtifactCommand(Long tenantId,Long sourceAppId,Long requestId,String fileCode,String inputDigest,Set<String> allowedContentTypes) {
        this(tenantId,sourceAppId,requestId,fileCode,inputDigest,allowedContentTypes,FileParseArtifactRole.INPUT);
    }

    public ResolveFileParseInputArtifactCommand(Long tenantId,Long sourceAppId,Long requestId,String fileCode,String inputDigest,Set<String> allowedContentTypes,FileParseArtifactRole artifactRole) {
        this(tenantId,sourceAppId,requestId,fileCode,inputDigest,allowedContentTypes,artifactRole,null);
    }

    public ResolveFileParseInputArtifactCommand(Long tenantId, Long sourceAppId, Long requestId, String fileCode,
            String inputDigest, Set<String> allowedContentTypes, FileParseArtifactRole artifactRole, Instant expiresNoLaterThan) {
        this(tenantId, sourceAppId, requestId, fileCode, inputDigest, allowedContentTypes, artifactRole, expiresNoLaterThan, null);
    }

    public ResolveFileParseInputArtifactCommand {
        Objects.requireNonNull(artifactRole,"artifactRole must not be null");
        tenantId = requireId(tenantId, "tenantId");
        sourceAppId = requireId(sourceAppId, "sourceAppId");
        requestId = requireId(requestId, "requestId");
        fileCode = requireText(fileCode, "fileCode");
        inputDigest = requireDigest(inputDigest);
        if (allowedContentTypes == null || allowedContentTypes.isEmpty()) {
            throw new IllegalArgumentException("allowedContentTypes must not be empty");
        }
        allowedContentTypes.forEach(value -> requireText(value, "allowedContentTypes must not contain blank values"));
        allowedContentTypes = Set.copyOf(allowedContentTypes);
    }

    private static Long requireId(Long value, String fieldName) {
        Objects.requireNonNull(value, fieldName + " must not be null");
        if (value <= 0) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
        return value;
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    private static String requireDigest(String value) {
        String digest = requireText(value, "inputDigest");
        if (!digest.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("inputDigest must be 64 lowercase hex characters");
        }
        return digest;
    }
}
