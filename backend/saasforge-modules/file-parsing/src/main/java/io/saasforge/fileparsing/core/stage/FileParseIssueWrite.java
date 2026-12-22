package io.saasforge.fileparsing.core.stage;

import io.saasforge.fileparsing.core.workspace.FileParseIssueSeverity;

public record FileParseIssueWrite(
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
}
