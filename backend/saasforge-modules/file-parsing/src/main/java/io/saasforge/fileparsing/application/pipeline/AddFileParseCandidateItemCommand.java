package io.saasforge.fileparsing.application.pipeline;

import tools.jackson.databind.JsonNode;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;

import java.util.Map;
import java.util.Objects;

public record AddFileParseCandidateItemCommand(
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

    public AddFileParseCandidateItemCommand {
        tenantId = FileParseWorkspaceCommandSupport.requireId(tenantId, "tenantId");
        sourceAppId = FileParseWorkspaceCommandSupport.requireId(sourceAppId, "sourceAppId");
        requestId = FileParseWorkspaceCommandSupport.requireId(requestId, "requestId");
        profileVersionId = FileParseWorkspaceCommandSupport.requireId(profileVersionId, "profileVersionId");
        resultId = FileParseWorkspaceCommandSupport.optionalId(resultId, "resultId");
        groupId = FileParseWorkspaceCommandSupport.optionalId(groupId, "groupId");
        itemCode = FileParseWorkspaceCommandSupport.requireText(itemCode, "itemCode");
        schemaVersion = FileParseWorkspaceCommandSupport.requireText(schemaVersion, "schemaVersion");
        candidatePayload = FileParseWorkspaceCommandSupport.safeJson(candidatePayload);
        candidateDigest = FileParseWorkspaceCommandSupport.requireText(candidateDigest, "candidateDigest");
        if (qualityScore != null && (qualityScore < 0 || qualityScore > 100)) {
            throw new IllegalArgumentException("qualityScore must be between 0 and 100");
        }
        FileParseWorkspaceCommandSupport.requireNonNegative(issueCount, "issueCount");
        FileParseWorkspaceCommandSupport.requireNonNegative(blockingIssueCount, "blockingIssueCount");
        state = Objects.requireNonNull(state, "state must not be null");
        safeSummary = FileParseWorkspaceCommandSupport.safeMap(safeSummary);
        actorType = FileParseWorkspaceCommandSupport.requireText(actorType, "actorType");
        actorRef = FileParseWorkspaceCommandSupport.optionalText(actorRef, "actorRef");
    }
}
