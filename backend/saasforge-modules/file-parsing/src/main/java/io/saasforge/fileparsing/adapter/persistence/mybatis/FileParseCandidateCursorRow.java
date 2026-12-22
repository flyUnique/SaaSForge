package io.saasforge.fileparsing.adapter.persistence.mybatis;

import java.time.Instant;

public class FileParseCandidateCursorRow {
    Long requestId;
    Long candidateItemId;
    String profileCode;
    String bizType;
    String bizId;
    String inputFileCode;
    String requestStatus;
    String requestSafeSummary;
    String candidateState;
    String candidateDigest;
    Integer qualityScore;
    Integer issueCount;
    Integer blockingIssueCount;
    String candidateSafeSummary;
    Long versionNo;
    Instant createdAt;
    Instant updatedAt;
}
