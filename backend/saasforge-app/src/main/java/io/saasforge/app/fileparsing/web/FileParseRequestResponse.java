package io.saasforge.app.fileparsing.web;

import io.saasforge.fileparsing.application.query.FileParseArtifactView;
import io.saasforge.fileparsing.application.query.FileParseGroupView;
import io.saasforge.fileparsing.application.query.FileParseIssueView;
import io.saasforge.fileparsing.application.query.FileParseRequestView;
import io.saasforge.fileparsing.application.query.FileParseStageTimelineView;
import io.saasforge.fileparsing.application.query.FileParseTimingAnalysisView;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record FileParseRequestResponse(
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

    public FileParseRequestResponse {
        requestId = Objects.requireNonNull(requestId, "requestId must not be null");
        profileCode = requireText(profileCode, "profileCode");
        bizType = requireText(bizType, "bizType");
        bizId = requireText(bizId, "bizId");
        inputFileCode = optionalText(inputFileCode);
        status = Objects.requireNonNull(status, "status must not be null");
        requireNonNegative(inputItemCount, "inputItemCount");
        requireNonNegative(artifactCount, "artifactCount");
        requireNonNegative(groupCount, "groupCount");
        requireNonNegative(candidateItemCount, "candidateItemCount");
        requireNonNegative(blockingIssueCount, "blockingIssueCount");
        requireNonNegative(warningIssueCount, "warningIssueCount");
        safeSummary = sanitizeSummary(safeSummary);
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

    static FileParseRequestResponse from(FileParseRequestView view) {
        Objects.requireNonNull(view, "view must not be null");
        return new FileParseRequestResponse(
                view.requestId(),
                view.profileCode(),
                view.bizType(),
                view.bizId(),
                view.inputFileCode(),
                view.status(),
                view.inputItemCount(),
                view.artifactCount(),
                view.groupCount(),
                view.candidateItemCount(),
                view.blockingIssueCount(),
                view.warningIssueCount(),
                view.qualityScore(),
                view.issueCount(),
                view.safeSummary(),
                view.artifacts(),
                view.groups(),
                view.issues(),
                view.stageTimeline(),
                view.activeCheckpointId(),
                view.retryEligible(),
                view.cancelEligible(),
                view.detailStatusRevealed(),
                view.asyncJobId(),
                view.createdAt(),
                view.candidateReadyAt(),
                view.terminalAt(),
                view.versionNo(),
                view.currentStageCode(),
                view.timingAnalysis()
        );
    }

    private static Map<String, Object> sanitizeSummary(Map<String, Object> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> values = new LinkedHashMap<>(source);
        values.remove("candidate");
        values.remove("candidateDigest");
        return Collections.unmodifiableMap(values);
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    private static String optionalText(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private static void requireNonNegative(int value, String fieldName) {
        if (value < 0) {
            throw new IllegalArgumentException(fieldName + " must not be negative");
        }
    }
}
