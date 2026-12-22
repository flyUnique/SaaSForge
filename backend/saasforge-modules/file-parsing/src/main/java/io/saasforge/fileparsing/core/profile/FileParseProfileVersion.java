package io.saasforge.fileparsing.core.profile;

import tools.jackson.databind.JsonNode;

import java.util.List;

public record FileParseProfileVersion(
        Long profileVersionId,
        Long profileId,
        Long appId,
        String profileCode,
        int versionNo,
        String businessHandlerCode,
        Status status,
        FileParseProfileDefinition.InputPolicy inputPolicy,
        List<FileParseProfileDefinition.StageDefinition> stageConfig,
        JsonNode outputSchema,
        FileParseProfileDefinition.QualityPolicy qualityPolicy,
        FileParseProfileDefinition.ReviewPolicy reviewPolicy,
        FileParseProfileDefinition.RetentionPolicy retentionPolicy,
        String contentHash
) {

    public FileParseProfileVersion {
        if (appId == null) {
            throw new IllegalArgumentException("appId must not be null");
        }
        requireText(profileCode, "profileCode must not be blank");
        if (versionNo < 1) {
            throw new IllegalArgumentException("versionNo must be positive");
        }
        requireText(businessHandlerCode, "businessHandlerCode must not be blank");
        if (status == null) {
            throw new IllegalArgumentException("status must not be null");
        }
        if (inputPolicy == null) {
            throw new IllegalArgumentException("inputPolicy must not be null");
        }
        stageConfig = stageConfig == null ? List.of() : List.copyOf(stageConfig);
        if (status == Status.PUBLISHED && stageConfig.stream().anyMatch(stage ->
                io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(stage.stageCode(), stage.processorCode(), stage.processorVersion())
                        && stage.frozenFlow() == null)) throw new IllegalArgumentException("published Flow Host requires a server frozen binding");
        if (status == Status.PUBLISHED && stageConfig.stream().flatMap(stage ->
                io.saasforge.fileparsing.core.quality.PostQualityConfiguration.rounds(stage).stream())
                .anyMatch(round -> round.usesFlowHost() && round.frozenFlow() == null))
            throw new IllegalArgumentException("published repair Flow requires a server frozen binding");
        outputSchema = outputSchema == null ? null : outputSchema.deepCopy();
        if (qualityPolicy == null) {
            throw new IllegalArgumentException("qualityPolicy must not be null");
        }
        if (reviewPolicy == null) {
            throw new IllegalArgumentException("reviewPolicy must not be null");
        }
        if (retentionPolicy == null) {
            throw new IllegalArgumentException("retentionPolicy must not be null");
        }
        requireContentHash(contentHash);
    }

    public static FileParseProfileVersion published(
            Long appId,
            String profileCode,
            int versionNo,
            String businessHandlerCode,
            FileParseProfileDefinition definition,
            String contentHash
    ) {
        return new FileParseProfileVersion(
                null,
                null,
                appId,
                profileCode,
                versionNo,
                businessHandlerCode,
                Status.PUBLISHED,
                definition.inputPolicy(),
                definition.stages(),
                definition.outputSchema(),
                definition.qualityPolicy(),
                definition.reviewPolicy(),
                definition.retentionPolicy(),
                contentHash
        );
    }

    @Override
    public JsonNode outputSchema() {
        return outputSchema == null ? null : outputSchema.deepCopy();
    }

    public FileParseProfileVersion withProfileId(Long nextProfileId) {
        return new FileParseProfileVersion(
                profileVersionId,
                nextProfileId,
                appId,
                profileCode,
                versionNo,
                businessHandlerCode,
                status,
                inputPolicy,
                stageConfig,
                outputSchema,
                qualityPolicy,
                reviewPolicy,
                retentionPolicy,
                contentHash
        );
    }

    public FileParseProfileVersion withProfileVersionId(Long nextProfileVersionId) {
        return new FileParseProfileVersion(
                nextProfileVersionId,
                profileId,
                appId,
                profileCode,
                versionNo,
                businessHandlerCode,
                status,
                inputPolicy,
                stageConfig,
                outputSchema,
                qualityPolicy,
                reviewPolicy,
                retentionPolicy,
                contentHash
        );
    }

    public enum Status {
        DRAFT,
        PUBLISHED,
        RETIRED
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(message);
        }
    }

    private static void requireContentHash(String value) {
        if (value == null || !value.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("contentHash must be 64 lowercase hex characters");
        }
    }
}
