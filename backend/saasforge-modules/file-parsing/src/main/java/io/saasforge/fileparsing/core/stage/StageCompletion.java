package io.saasforge.fileparsing.core.stage;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public record StageCompletion(
        String invocationCode,
        Long requestId,
        FileParseStageCode stageCode,
        int stageAttempt,
        FileParseStageOutcome status,
        List<CompletedArtifactRef> completedArtifacts,
        String outputDigest,
        Map<String, Object> safePayload,
        Map<String, Object> safeMetrics,
        FileParseSafeError safeError
) {

    public StageCompletion {
        FileParseStageContractValidation.requireText(invocationCode, "invocationCode");
        FileParseStageContractValidation.requireId(requestId, "requestId");
        if (stageCode == null) {
            throw new IllegalArgumentException("stageCode must not be null");
        }
        FileParseStageContractValidation.requirePositiveInt(stageAttempt, "stageAttempt");
        if (status == null) {
            throw new IllegalArgumentException("status must not be null");
        }
        completedArtifacts = completedArtifacts == null ? List.of() : List.copyOf(completedArtifacts);
        requireNoDuplicateFileCodes(completedArtifacts);
        safePayload = FileParseStageContractValidation.copySafeObjectMap(safePayload, "safePayload", false);
        safeMetrics = FileParseStageContractValidation.copySafeObjectMap(safeMetrics, "safeMetrics", false);
        if (isNonFailureOutcome(status)) {
            FileParseStageContractValidation.requireOutputDigest(outputDigest, "outputDigest");
            if (safeError != null) {
                throw new IllegalArgumentException("safeError must be null for non-failed completion");
            }
        } else {
            if (safeError == null) {
                throw new IllegalArgumentException("safeError must not be null for failed completion");
            }
            if (!completedArtifacts.isEmpty()) {
                throw new IllegalArgumentException("completedArtifacts must be empty for failed completion");
            }
            if (outputDigest != null) {
                FileParseStageContractValidation.requireOutputDigest(outputDigest, "outputDigest");
            }
        }
    }

    public static StageCompletion succeeded(
            String invocationCode,
            Long requestId,
            FileParseStageCode stageCode,
            int stageAttempt,
            List<CompletedArtifactRef> completedArtifacts,
            String outputDigest,
            Map<String, Object> safePayload,
            Map<String, Object> safeMetrics
    ) {
        return new StageCompletion(
                invocationCode,
                requestId,
                stageCode,
                stageAttempt,
                FileParseStageOutcome.SUCCEEDED,
                completedArtifacts,
                outputDigest,
                safePayload,
                safeMetrics,
                null
        );
    }

    public static StageCompletion partiallySucceeded(
            String invocationCode,
            Long requestId,
            FileParseStageCode stageCode,
            int stageAttempt,
            List<CompletedArtifactRef> completedArtifacts,
            String outputDigest,
            Map<String, Object> safePayload,
            Map<String, Object> safeMetrics
    ) {
        return new StageCompletion(
                invocationCode,
                requestId,
                stageCode,
                stageAttempt,
                FileParseStageOutcome.PARTIALLY_SUCCEEDED,
                completedArtifacts,
                outputDigest,
                safePayload,
                safeMetrics,
                null
        );
    }

    public static StageCompletion waitingConfirmation(
            String invocationCode,
            Long requestId,
            FileParseStageCode stageCode,
            int stageAttempt,
            List<CompletedArtifactRef> completedArtifacts,
            String outputDigest,
            Map<String, Object> safePayload,
            Map<String, Object> safeMetrics
    ) {
        return new StageCompletion(
                invocationCode,
                requestId,
                stageCode,
                stageAttempt,
                FileParseStageOutcome.WAITING_CONFIRMATION,
                completedArtifacts,
                outputDigest,
                safePayload,
                safeMetrics,
                null
        );
    }

    public static StageCompletion failed(
            String invocationCode,
            Long requestId,
            FileParseStageCode stageCode,
            int stageAttempt,
            FileParseSafeError safeError,
            Map<String, Object> safeMetrics
    ) {
        return new StageCompletion(
                invocationCode,
                requestId,
                stageCode,
                stageAttempt,
                FileParseStageOutcome.FAILED,
                List.of(),
                null,
                Map.of(),
                safeMetrics,
                safeError
        );
    }

    private static void requireNoDuplicateFileCodes(List<CompletedArtifactRef> artifacts) {
        Set<String> seen = new HashSet<>();
        for (CompletedArtifactRef artifact : artifacts) {
            if (!seen.add(artifact.fileCode())) {
                throw new IllegalArgumentException("duplicate fileCode: " + artifact.fileCode());
            }
        }
    }

    private static boolean isNonFailureOutcome(FileParseStageOutcome status) {
        return status == FileParseStageOutcome.SUCCEEDED
                || status == FileParseStageOutcome.PARTIALLY_SUCCEEDED
                || status == FileParseStageOutcome.WAITING_CONFIRMATION
                || status == FileParseStageOutcome.SKIPPED;
    }
}
