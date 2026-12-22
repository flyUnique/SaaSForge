package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.fileparsing.core.workspace.FileParseIssueSeverity;

import java.util.Objects;

public record AddFileParseIssueCommand(
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long stageReceiptId,
        Long groupId,
        Long candidateItemId,
        Long artifactId,
        String issueCode,
        FileParseIssueSeverity severity,
        boolean retryable,
        String safeMessage,
        String privateDetailRef,
        String actorType,
        Long actorId,
        String actorRef
) {

    public AddFileParseIssueCommand {
        tenantId = FileParseWorkspaceCommandSupport.requireId(tenantId, "tenantId");
        sourceAppId = FileParseWorkspaceCommandSupport.requireId(sourceAppId, "sourceAppId");
        requestId = FileParseWorkspaceCommandSupport.requireId(requestId, "requestId");
        stageReceiptId = FileParseWorkspaceCommandSupport.optionalId(stageReceiptId, "stageReceiptId");
        groupId = FileParseWorkspaceCommandSupport.optionalId(groupId, "groupId");
        candidateItemId = FileParseWorkspaceCommandSupport.optionalId(candidateItemId, "candidateItemId");
        artifactId = FileParseWorkspaceCommandSupport.optionalId(artifactId, "artifactId");
        issueCode = FileParseWorkspaceCommandSupport.requireText(issueCode, "issueCode");
        severity = Objects.requireNonNull(severity, "severity must not be null");
        safeMessage = FileParseWorkspaceCommandSupport.requireText(safeMessage, "safeMessage");
        privateDetailRef = FileParseWorkspaceCommandSupport.optionalText(privateDetailRef, "privateDetailRef");
        actorType = FileParseWorkspaceCommandSupport.requireText(actorType, "actorType");
        actorRef = FileParseWorkspaceCommandSupport.optionalText(actorRef, "actorRef");
    }
}
