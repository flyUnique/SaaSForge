package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;

import java.time.Instant;
import java.util.Objects;

public record FileParseRequestSnapshot(
        Long requestId,
        Long tenantId,
        Long sourceAppId,
        Long profileId,
        Long profileVersionId,
        String profileCode,
        String businessHandlerCode,
        String inputFileCode,
        String inputDigest,
        String bizType,
        String bizId,
        Long asyncJobId,
        String idempotencyKey,
        FileParseSubmissionMode submissionMode,
        FileParseStageCode currentStageCode,
        int inputItemCount,
        int artifactCount,
        int groupCount,
        int candidateItemCount,
        int blockingIssueCount,
        int warningIssueCount,
        FileParseRequestStatus status,
        String requestedByType,
        Long requestedById,
        Instant createdAt,
        Instant candidateReadyAt,
        Instant terminalAt,
        Long activeCheckpointId,
        boolean detailStatusRevealed,
        long versionNo
) {

    public FileParseRequestSnapshot(
            Long requestId,
            Long tenantId,
            Long sourceAppId,
            Long profileId,
            Long profileVersionId,
            String profileCode,
            String businessHandlerCode,
            String inputFileCode,
            String inputDigest,
            String bizType,
            String bizId,
            Long asyncJobId,
            String idempotencyKey,
            FileParseSubmissionMode submissionMode,
            FileParseStageCode currentStageCode,
            int inputItemCount,
            int artifactCount,
            int groupCount,
            int candidateItemCount,
            int blockingIssueCount,
            int warningIssueCount,
            FileParseRequestStatus status,
            String requestedByType,
            Long requestedById,
            Instant createdAt,
            Instant candidateReadyAt,
            Instant terminalAt,
            Long activeCheckpointId,
            long versionNo
    ) {
        this(
                requestId,
                tenantId,
                sourceAppId,
                profileId,
                profileVersionId,
                profileCode,
                businessHandlerCode,
                inputFileCode,
                inputDigest,
                bizType,
                bizId,
                asyncJobId,
                idempotencyKey,
                submissionMode,
                currentStageCode,
                inputItemCount,
                artifactCount,
                groupCount,
                candidateItemCount,
                blockingIssueCount,
                warningIssueCount,
                status,
                requestedByType,
                requestedById,
                createdAt,
                candidateReadyAt,
                terminalAt,
                activeCheckpointId,
                false,
                versionNo
        );
    }

    public FileParseRequestSnapshot {
        requestId = requireId(requestId, "requestId");
        tenantId = requireId(tenantId, "tenantId");
        sourceAppId = requireId(sourceAppId, "sourceAppId");
        profileId = requireId(profileId, "profileId");
        profileVersionId = requireId(profileVersionId, "profileVersionId");
        profileCode = requireText(profileCode, "profileCode");
        businessHandlerCode = requireText(businessHandlerCode, "businessHandlerCode");
        inputFileCode = requireText(inputFileCode, "inputFileCode");
        inputDigest = requireText(inputDigest, "inputDigest");
        bizType = requireText(bizType, "bizType");
        bizId = requireText(bizId, "bizId");
        asyncJobId = requireId(asyncJobId, "asyncJobId");
        idempotencyKey = requireText(idempotencyKey, "idempotencyKey");
        submissionMode = Objects.requireNonNull(submissionMode, "submissionMode must not be null");
        requireNonNegative(inputItemCount, "inputItemCount");
        requireNonNegative(artifactCount, "artifactCount");
        requireNonNegative(groupCount, "groupCount");
        requireNonNegative(candidateItemCount, "candidateItemCount");
        requireNonNegative(blockingIssueCount, "blockingIssueCount");
        requireNonNegative(warningIssueCount, "warningIssueCount");
        status = Objects.requireNonNull(status, "status must not be null");
        requireActiveCheckpoint(status, activeCheckpointId);
        requestedByType = requireText(requestedByType, "requestedByType");
        createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
    }

    private static Long requireId(Long value, String fieldName) {
        return Objects.requireNonNull(value, fieldName + " must not be null");
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    private static void requireActiveCheckpoint(FileParseRequestStatus status, Long activeCheckpointId) {
        if (status == FileParseRequestStatus.WAITING_CONFIRMATION) {
            if (activeCheckpointId == null || activeCheckpointId < 1) {
                throw new IllegalArgumentException("activeCheckpointId must be positive while waiting confirmation");
            }
        } else if (activeCheckpointId != null) {
            throw new IllegalArgumentException("activeCheckpointId must be null outside waiting confirmation");
        }
    }

    private static void requireNonNegative(int value, String fieldName) {
        if (value < 0) {
            throw new IllegalArgumentException(fieldName + " must not be negative");
        }
    }
}
