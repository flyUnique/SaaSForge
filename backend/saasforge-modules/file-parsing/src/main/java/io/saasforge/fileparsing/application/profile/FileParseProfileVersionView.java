package io.saasforge.fileparsing.application.profile;

import tools.jackson.databind.JsonNode;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.port.FileParseProfileRepository;

import java.util.List;
import java.util.Objects;

public record FileParseProfileVersionView(
        Long profileVersionId,
        Long profileId,
        String profileCode,
        int versionNo,
        String businessHandlerCode,
        FileParseProfileVersion.Status status,
        FileParseProfileDefinition.InputPolicy inputPolicy,
        List<FileParseProfileDefinition.StageDefinition> stageConfig,
        JsonNode outputSchema,
        FileParseProfileDefinition.QualityPolicy qualityPolicy,
        FileParseProfileDefinition.ReviewPolicy reviewPolicy,
        FileParseProfileDefinition.RetentionPolicy retentionPolicy,
        String contentHash,
        long rowVersionNo
) {

    public FileParseProfileVersionView {
        profileVersionId = Objects.requireNonNull(profileVersionId, "profileVersionId must not be null");
        profileId = Objects.requireNonNull(profileId, "profileId must not be null");
        profileCode = requireText(profileCode, "profileCode");
        if (versionNo < 1) {
            throw new IllegalArgumentException("versionNo must be positive");
        }
        businessHandlerCode = requireText(businessHandlerCode, "businessHandlerCode");
        status = Objects.requireNonNull(status, "status must not be null");
        inputPolicy = Objects.requireNonNull(inputPolicy, "inputPolicy must not be null");
        stageConfig = stageConfig == null ? List.of() : List.copyOf(stageConfig);
        outputSchema = Objects.requireNonNull(outputSchema, "outputSchema must not be null").deepCopy();
        qualityPolicy = Objects.requireNonNull(qualityPolicy, "qualityPolicy must not be null");
        reviewPolicy = Objects.requireNonNull(reviewPolicy, "reviewPolicy must not be null");
        retentionPolicy = Objects.requireNonNull(retentionPolicy, "retentionPolicy must not be null");
        contentHash = requireText(contentHash, "contentHash");
        if (rowVersionNo < 0) {
            throw new IllegalArgumentException("rowVersionNo must not be negative");
        }
    }

    @Override
    public JsonNode outputSchema() {
        return outputSchema.deepCopy();
    }

    static FileParseProfileVersionView from(FileParseProfileRepository.StoredVersion stored) {
        FileParseProfileVersion version = stored.version();
        return new FileParseProfileVersionView(
                version.profileVersionId(),
                version.profileId(),
                version.profileCode(),
                version.versionNo(),
                version.businessHandlerCode(),
                version.status(),
                version.inputPolicy(),
                version.stageConfig(),
                version.outputSchema(),
                version.qualityPolicy(),
                version.reviewPolicy(),
                version.retentionPolicy(),
                version.contentHash(),
                stored.rowVersionNo()
        );
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(fieldName + " must not be blank or untrimmed");
        }
        return value;
    }
}
