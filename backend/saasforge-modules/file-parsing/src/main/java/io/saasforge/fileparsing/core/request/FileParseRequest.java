package io.saasforge.fileparsing.core.request;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;

import java.util.Objects;

public final class FileParseRequest {

    private final Long requestId;
    private FileParseRequestStatus status;
    private FileParseStageCode currentStageCode;
    private Long activeCheckpointId;
    private long versionNo;

    private FileParseRequest(
            Long requestId,
            FileParseRequestStatus status,
            FileParseStageCode currentStageCode,
            Long activeCheckpointId,
            long versionNo
    ) {
        this.requestId = Objects.requireNonNull(requestId, "requestId must not be null");
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.currentStageCode = currentStageCode;
        requireActiveCheckpoint(status, activeCheckpointId);
        this.activeCheckpointId = activeCheckpointId;
        this.versionNo = versionNo;
    }

    public static FileParseRequest created(Long requestId) {
        return new FileParseRequest(requestId, FileParseRequestStatus.CREATED, null, null, 0);
    }

    public static FileParseRequest rehydrate(Long requestId, FileParseRequestStatus status, long versionNo) {
        return rehydrate(requestId, status, null, null, versionNo);
    }

    public static FileParseRequest rehydrate(
            Long requestId,
            FileParseRequestStatus status,
            Long activeCheckpointId,
            long versionNo
    ) {
        return rehydrate(requestId, status, null, activeCheckpointId, versionNo);
    }

    public static FileParseRequest rehydrate(
            Long requestId,
            FileParseRequestStatus status,
            FileParseStageCode currentStageCode,
            Long activeCheckpointId,
            long versionNo
    ) {
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
        return new FileParseRequest(requestId, status, currentStageCode, activeCheckpointId, versionNo);
    }

    public Long requestId() {
        return requestId;
    }

    public FileParseRequestStatus status() {
        return status;
    }

    public long versionNo() {
        return versionNo;
    }

    public Long activeCheckpointId() {
        return activeCheckpointId;
    }

    public FileParseStageCode currentStageCode() {
        return currentStageCode;
    }

    public void markCandidateReady() {
        requireNonTerminal();
        requireStatus(FileParseRequestStatus.CREATED, "candidate can only be marked ready from CREATED");
        transitionTo(FileParseRequestStatus.CANDIDATE_READY);
    }

    public void markProcessing(FileParseStageCode stageCode) {
        requireNonTerminal();
        requireStageCode(stageCode);
        requireStatus(FileParseRequestStatus.CREATED, "request must be CREATED before processing");
        this.currentStageCode = stageCode;
        transitionTo(FileParseRequestStatus.PROCESSING);
    }

    public void markWaitingCallback(Long receiptId) {
        requireNonTerminal();
        requirePositive(receiptId, "receiptId must be positive");
        requireStatus(FileParseRequestStatus.PROCESSING, "request must be PROCESSING before waiting callback");
        transitionTo(FileParseRequestStatus.WAITING_CALLBACK);
    }

    public void markWaitingConfirmation(Long checkpointId) {
        requireNonTerminal();
        requirePositive(checkpointId, "checkpointId must be positive");
        requireStatus(FileParseRequestStatus.PROCESSING, "request must be PROCESSING before waiting confirmation");
        this.activeCheckpointId = checkpointId;
        transitionTo(FileParseRequestStatus.WAITING_CONFIRMATION);
    }

    public void resumeProcessing(FileParseStageCode stageCode) {
        requireNonTerminal();
        requireStageCode(stageCode);
        if (status != FileParseRequestStatus.WAITING_CALLBACK && status != FileParseRequestStatus.WAITING_CONFIRMATION) {
            throw new IllegalStateException("request must be waiting before processing (current=" + status + ")");
        }
        this.activeCheckpointId = null;
        this.currentStageCode = stageCode;
        transitionTo(FileParseRequestStatus.PROCESSING);
    }

    public void markCandidateReady(int candidateItemCount, int blockingIssueCount) {
        requireNonTerminal();
        requireNonNegative(candidateItemCount, "candidateItemCount must not be negative");
        requireNonNegative(blockingIssueCount, "blockingIssueCount must not be negative");
        requireStatus(FileParseRequestStatus.PROCESSING, "request must be PROCESSING before candidate ready");
        if (candidateItemCount < 1) {
            throw new IllegalArgumentException("candidateItemCount must be positive when candidate ready");
        }
        if (blockingIssueCount > 0) {
            throw new IllegalArgumentException("candidate ready request cannot have blocking issues");
        }
        transitionTo(FileParseRequestStatus.CANDIDATE_READY);
    }

    public void markPartiallyReady(int readyCount, int failedCount, int blockingIssueCount) {
        requireNonTerminal();
        requireNonNegative(readyCount, "readyCount must not be negative");
        requireNonNegative(failedCount, "failedCount must not be negative");
        requireNonNegative(blockingIssueCount, "blockingIssueCount must not be negative");
        requireStatus(FileParseRequestStatus.PROCESSING, "request must be PROCESSING before partially ready");
        if (readyCount < 1 || (failedCount < 1 && blockingIssueCount < 1)) {
            throw new IllegalArgumentException("partially ready request requires ready and failed or blocking items");
        }
        transitionTo(FileParseRequestStatus.PARTIALLY_READY);
    }

    public void acceptAll() {
        requireNonTerminal();
        requireStatus(FileParseRequestStatus.CANDIDATE_READY, "request must be CANDIDATE_READY before accept all");
        transitionTo(FileParseRequestStatus.ACCEPTED);
    }

    public void acceptPartially() {
        requireNonTerminal();
        requireStatus(FileParseRequestStatus.PARTIALLY_READY, "request must be PARTIALLY_READY before accept partially");
        transitionTo(FileParseRequestStatus.PARTIALLY_ACCEPTED);
    }

    public void fail() {
        requireNonTerminal();
        if (status != FileParseRequestStatus.PROCESSING
                && status != FileParseRequestStatus.WAITING_CALLBACK
                && status != FileParseRequestStatus.WAITING_CONFIRMATION) {
            throw new IllegalStateException("request must be active before fail (current=" + status + ")");
        }
        transitionTo(FileParseRequestStatus.FAILED);
    }

    public void accept() {
        acceptAll();
    }

    public void reject() {
        requireNonTerminal();
        requireStatus(FileParseRequestStatus.CANDIDATE_READY, "request must be CANDIDATE_READY before reject");
        transitionTo(FileParseRequestStatus.REJECTED);
    }

    public void cancel() {
        requireNonTerminal();
        if (status != FileParseRequestStatus.CREATED
                && status != FileParseRequestStatus.PROCESSING
                && status != FileParseRequestStatus.WAITING_CALLBACK
                && status != FileParseRequestStatus.WAITING_CONFIRMATION
                && status != FileParseRequestStatus.CANDIDATE_READY
                && status != FileParseRequestStatus.PARTIALLY_READY
                && status != FileParseRequestStatus.FAILED) {
            throw new IllegalStateException("request must be discardable before cancel (current=" + status + ")");
        }
        transitionTo(FileParseRequestStatus.CANCELLED);
    }

    private void requireStageCode(FileParseStageCode stageCode) {
        if (stageCode == null) {
            throw new IllegalArgumentException("stageCode must not be null");
        }
    }

    private void requirePositive(Long value, String message) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(message);
        }
    }

    private void requireNonNegative(int value, String message) {
        if (value < 0) {
            throw new IllegalArgumentException(message);
        }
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

    private void requireNonTerminal() {
        if (status.isTerminal()) {
            throw new IllegalStateException("file parse request is terminal: " + status);
        }
    }

    private void requireStatus(FileParseRequestStatus expected, String message) {
        if (status != expected) {
            throw new IllegalStateException(message + " (current=" + status + ")");
        }
    }

    private void transitionTo(FileParseRequestStatus next) {
        if (status == FileParseRequestStatus.WAITING_CONFIRMATION
                && next != FileParseRequestStatus.WAITING_CONFIRMATION) {
            this.activeCheckpointId = null;
        }
        this.status = next;
        this.versionNo++;
    }
}
