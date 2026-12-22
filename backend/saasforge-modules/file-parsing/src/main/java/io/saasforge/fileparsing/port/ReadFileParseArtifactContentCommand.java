package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.stage.FileParseStorageProof;
import io.saasforge.fileparsing.core.stage.FileParsePreprocessStorageProof;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;

import java.util.Objects;
import java.util.Set;

public record ReadFileParseArtifactContentCommand(
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        String fileCode,
        FileParseArtifactRole artifactRole,
        String purpose,
        Set<String> allowedContentTypes,
        FileParseStorageProof storageProof,
        Long artifactId,
        FileParsePreprocessStorageProof.Read preprocessProof
) {

    public ReadFileParseArtifactContentCommand(Long tenantId, Long sourceAppId, Long requestId, String fileCode,
            FileParseArtifactRole artifactRole, String purpose, Set<String> allowedContentTypes) {
        this(tenantId, sourceAppId, requestId, fileCode, artifactRole, purpose, allowedContentTypes, null, null, null);
    }

    public ReadFileParseArtifactContentCommand(Long tenantId, Long sourceAppId, Long requestId, String fileCode,
            FileParseArtifactRole artifactRole, String purpose, Set<String> allowedContentTypes, FileParseStorageProof storageProof) {
        this(tenantId, sourceAppId, requestId, fileCode, artifactRole, purpose, allowedContentTypes, storageProof, null, null);
    }

    public ReadFileParseArtifactContentCommand(Long tenantId, Long sourceAppId, Long requestId, String fileCode,
            FileParseArtifactRole artifactRole, String purpose, Set<String> allowedContentTypes,
            FileParseStorageProof storageProof, Long artifactId) {
        this(tenantId, sourceAppId, requestId, fileCode, artifactRole, purpose, allowedContentTypes, storageProof, artifactId, null);
    }

    public static ReadFileParseArtifactContentCommand preprocess(Long tenantId, Long sourceAppId, Long requestId,
            String fileCode, FileParseArtifactRole role, String purpose, Set<String> contentTypes,
            FileParsePreprocessStorageProof.Read proof) {
        return new ReadFileParseArtifactContentCommand(tenantId, sourceAppId, requestId, fileCode, role, purpose,
                contentTypes, null, null, proof);
    }

    public ReadFileParseArtifactContentCommand {
        requireId(tenantId, "tenantId");
        requireId(sourceAppId, "sourceAppId");
        requireId(requestId, "requestId");
        fileCode = requireText(fileCode, "fileCode");
        artifactRole = Objects.requireNonNull(artifactRole, "artifactRole must not be null");
        purpose = requireText(purpose, "purpose");
        if (artifactId != null) {
            requireId(artifactId, "artifactId");
            boolean profile = artifactRole == FileParseArtifactRole.EVIDENCE && FileParseStorageProof.PROFILE_READ_PURPOSE.equals(purpose);
            boolean unitRaw = storageProof != null && storageProof.unit() != null
                    && artifactRole == FileParseArtifactRole.OCR_RAW && "OCR_CALL_REUSE".equals(purpose);
            if (storageProof == null || !profile && !unitRaw)
                throw new IllegalArgumentException("Exact OCR artifact proof required");
        }
        if (preprocessProof != null) {
            var execution = preprocessProof.execution();
            if (storageProof != null || artifactId != null || !tenantId.equals(execution.tenantId())
                    || !sourceAppId.equals(execution.sourceAppId()) || !requestId.equals(execution.requestId()))
                throw new IllegalArgumentException("Preprocessing read scope differs");
        }
        allowedContentTypes = Set.copyOf(Objects.requireNonNull(
                allowedContentTypes,
                "allowedContentTypes must not be null"
        ));
        if (allowedContentTypes.isEmpty()
                || allowedContentTypes.stream().anyMatch(value -> value == null || value.isBlank())) {
            throw new IllegalArgumentException("allowedContentTypes must not be empty or blank");
        }
    }

    private static void requireId(Long value, String name) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
