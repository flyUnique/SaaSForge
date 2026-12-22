package io.saasforge.fileparsing.core.stage;

import tools.jackson.databind.JsonNode;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;

import java.util.Map;

public record FileParseCandidateItemWrite(
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long profileVersionId,
        Long resultId,
        Long groupId,
        String itemCode,
        String schemaVersion,
        JsonNode candidatePayload,
        String candidateDigest,
        Integer qualityScore,
        int issueCount,
        int blockingIssueCount,
        FileParseCandidateItemState state,
        Map<String, Object> safeSummary,
        String actorType,
        Long actorId,
        String actorRef
) {
}
