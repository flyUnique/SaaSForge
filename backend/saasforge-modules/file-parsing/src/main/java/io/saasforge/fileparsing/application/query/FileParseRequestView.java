package io.saasforge.fileparsing.application.query;

import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record FileParseRequestView(
        Long requestId,
        String profileCode,
        String bizType,
        String bizId,
        String inputFileCode,
        FileParseRequestStatus status,
        int inputItemCount,
        int artifactCount,
        int groupCount,
        int candidateItemCount,
        int blockingIssueCount,
        int warningIssueCount,
        Integer qualityScore,
        Integer issueCount,
        Map<String, Object> safeSummary,
        List<FileParseArtifactView> artifacts,
        List<FileParseGroupView> groups,
        List<FileParseIssueView> issues,
        List<FileParseStageTimelineView> stageTimeline,
        Long activeCheckpointId,
        boolean retryEligible,
        boolean cancelEligible,
        boolean detailStatusRevealed,
        Long asyncJobId,
        Instant createdAt,
        Instant candidateReadyAt,
        Instant terminalAt,
        long versionNo,
        FileParseStageCode currentStageCode,
        FileParseTimingAnalysisView timingAnalysis
) {

    public FileParseRequestView(
            Long requestId,
            String profileCode,
            String bizType,
            String bizId,
            String inputFileCode,
            FileParseRequestStatus status,
            int inputItemCount,
            int artifactCount,
            int groupCount,
            int candidateItemCount,
            int blockingIssueCount,
            int warningIssueCount,
            Integer qualityScore,
            Integer issueCount,
            Map<String, Object> safeSummary,
            List<FileParseArtifactView> artifacts,
            List<FileParseGroupView> groups,
            List<FileParseIssueView> issues,
            List<FileParseStageTimelineView> stageTimeline,
            Long activeCheckpointId,
            boolean retryEligible,
            boolean cancelEligible,
            boolean detailStatusRevealed,
            Long asyncJobId,
            Instant createdAt,
            Instant candidateReadyAt,
            Instant terminalAt,
            long versionNo
    ) {
        this(
                requestId,
                profileCode,
                bizType,
                bizId,
                inputFileCode,
                status,
                inputItemCount,
                artifactCount,
                groupCount,
                candidateItemCount,
                blockingIssueCount,
                warningIssueCount,
                qualityScore,
                issueCount,
                safeSummary,
                artifacts,
                groups,
                issues,
                stageTimeline,
                activeCheckpointId,
                retryEligible,
                cancelEligible,
                detailStatusRevealed,
                asyncJobId,
                createdAt,
                candidateReadyAt,
                terminalAt,
                versionNo,
                null,
                null
        );
    }

    public FileParseRequestView(
            Long requestId,
            String profileCode,
            String bizType,
            String bizId,
            String inputFileCode,
            FileParseRequestStatus status,
            int inputItemCount,
            int artifactCount,
            int groupCount,
            int candidateItemCount,
            int blockingIssueCount,
            int warningIssueCount,
            Integer qualityScore,
            Integer issueCount,
            Map<String, Object> safeSummary,
            List<FileParseArtifactView> artifacts,
            List<FileParseGroupView> groups,
            List<FileParseIssueView> issues,
            List<FileParseStageTimelineView> stageTimeline,
            Long activeCheckpointId,
            boolean retryEligible,
            boolean cancelEligible,
            Long asyncJobId,
            Instant createdAt,
            Instant candidateReadyAt,
            Instant terminalAt,
            long versionNo
    ) {
        this(
                requestId,
                profileCode,
                bizType,
                bizId,
                inputFileCode,
                status,
                inputItemCount,
                artifactCount,
                groupCount,
                candidateItemCount,
                blockingIssueCount,
                warningIssueCount,
                qualityScore,
                issueCount,
                safeSummary,
                artifacts,
                groups,
                issues,
                stageTimeline,
                activeCheckpointId,
                retryEligible,
                cancelEligible,
                false,
                asyncJobId,
                createdAt,
                candidateReadyAt,
                terminalAt,
                versionNo,
                null,
                null
        );
    }

    public FileParseRequestView {
        requestId = Objects.requireNonNull(requestId, "requestId must not be null");
        profileCode = requireText(profileCode, "profileCode");
        bizType = requireText(bizType, "bizType");
        bizId = requireText(bizId, "bizId");
        inputFileCode = requireText(inputFileCode, "inputFileCode");
        status = Objects.requireNonNull(status, "status must not be null");
        requireNonNegative(inputItemCount, "inputItemCount");
        requireNonNegative(artifactCount, "artifactCount");
        requireNonNegative(groupCount, "groupCount");
        requireNonNegative(candidateItemCount, "candidateItemCount");
        requireNonNegative(blockingIssueCount, "blockingIssueCount");
        requireNonNegative(warningIssueCount, "warningIssueCount");
        safeSummary = safeSummary == null ? Map.of() : Map.copyOf(safeSummary);
        artifacts = artifacts == null ? List.of() : List.copyOf(artifacts);
        groups = groups == null ? List.of() : List.copyOf(groups);
        issues = issues == null ? List.of() : List.copyOf(issues);
        stageTimeline = stageTimeline == null ? List.of() : List.copyOf(stageTimeline);
        asyncJobId = Objects.requireNonNull(asyncJobId, "asyncJobId must not be null");
        createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    private static void requireNonNegative(int value, String fieldName) {
        if (value < 0) {
            throw new IllegalArgumentException(fieldName + " must not be negative");
        }
    }
}
