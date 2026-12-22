package io.saasforge.fileparsing.core.stage;

import io.saasforge.fileparsing.core.workspace.FileParseIssue;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public record FileParseProcessorResult(
        FileParseStageOutcome outcome,
        Map<String, Object> safePayload,
        List<FileParseIssue> issues,
        List<Long> createdArtifactIds,
        List<Long> createdGroupIds,
        List<Long> createdCandidateItemIds,
        Optional<Long> checkpointId
) {

    public FileParseProcessorResult(
            FileParseStageOutcome outcome,
            Map<String, Object> safePayload,
            List<FileParseIssue> issues
    ) {
        this(outcome, safePayload, issues, List.of(), List.of(), List.of(), Optional.empty());
    }

    public FileParseProcessorResult {
        if (outcome == null) {
            throw new IllegalArgumentException("outcome must not be null");
        }
        safePayload = safePayload == null ? Map.of() : Map.copyOf(safePayload);
        issues = issues == null ? List.of() : List.copyOf(issues);
        createdArtifactIds = positiveIds(createdArtifactIds, "createdArtifactIds");
        createdGroupIds = positiveIds(createdGroupIds, "createdGroupIds");
        createdCandidateItemIds = positiveIds(createdCandidateItemIds, "createdCandidateItemIds");
        checkpointId = checkpointId == null ? Optional.empty() : checkpointId;
        checkpointId.ifPresent(id -> {
            if (id < 1) {
                throw new IllegalArgumentException("checkpointId must be positive");
            }
        });
        if (outcome == FileParseStageOutcome.WAITING_CONFIRMATION && checkpointId.isEmpty()) {
            throw new IllegalArgumentException("waiting confirmation result requires checkpointId");
        }
    }

    public static FileParseProcessorResult success(Map<String, Object> safePayload) {
        return new FileParseProcessorResult(FileParseStageOutcome.SUCCEEDED, safePayload, List.of());
    }

    public FileParseProcessorResult withCreatedCandidateItemIds(List<Long> itemIds) {
        return new FileParseProcessorResult(
                outcome,
                safePayload,
                issues,
                createdArtifactIds,
                createdGroupIds,
                itemIds,
                checkpointId
        );
    }

    public FileParseProcessorResult withCreatedArtifactIds(List<Long> artifactIds) {
        return new FileParseProcessorResult(
                outcome,
                safePayload,
                issues,
                artifactIds,
                createdGroupIds,
                createdCandidateItemIds,
                checkpointId
        );
    }

    public FileParseProcessorResult withCreatedGroupIds(List<Long> groupIds) {
        return new FileParseProcessorResult(
                outcome,
                safePayload,
                issues,
                createdArtifactIds,
                groupIds,
                createdCandidateItemIds,
                checkpointId
        );
    }

    private static List<Long> positiveIds(List<Long> values, String fieldName) {
        List<Long> safeValues = values == null ? List.of() : List.copyOf(values);
        if (safeValues.stream().anyMatch(id -> id == null || id < 1)) {
            throw new IllegalArgumentException(fieldName + " must contain only positive ids");
        }
        return safeValues;
    }
}
