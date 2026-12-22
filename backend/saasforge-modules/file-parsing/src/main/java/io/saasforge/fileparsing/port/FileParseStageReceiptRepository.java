package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface FileParseStageReceiptRepository {

    Optional<FileParseFlowOpenReceipt> findOpenFlow(Long tenantId,Long sourceAppId,Long requestId,Long parentJobId,FileParseStageCode stageCode);

    boolean deferFlowNodes(FileParseFlowReceiptFence fence,List<io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef> flows,
            Instant nextRunAt,String reason,Instant now);

    void saveFlowStageOutput(FileParseFlowReceiptFence fence,FileParseStageOutput output,Instant now);

    boolean completeFlowNodes(FileParseFlowReceiptFence fence,FileParseStageReceiptStatus status,String outputDigest,
            Map<String,Object> outputArtifactRefs,Map<String,Object> safeMetrics,String errorCode,boolean retryable,Instant now);

    void save(FileParseStageReceiptSnapshot receipt);

    List<FileParseDispatchScope> findDispatchPendingScopes(int limit);

    /** Sensitive stage boundary data, never a generic task summary or timeline field. */
    void saveStageOutput(
            Long tenantId,
            Long sourceAppId,
            Long receiptId,
            long expectedVersionNo,
            FileParseStageOutput output
    );

    List<FileParseStageReceiptSnapshot> claimDispatchPending(Long tenantId, Long sourceAppId, int limit);

    Optional<FileParseStageReceiptSnapshot> claimDispatchPendingById(
            Long tenantId,
            Long sourceAppId,
            Long receiptId
    );

    Optional<FileParseStageReceiptSnapshot> findById(
            Long tenantId,
            Long sourceAppId,
            Long receiptId
    );

    default Optional<FileParseStageReceiptSnapshot> findPreparedByIdForUpdate(
            Long tenantId, Long sourceAppId, Long requestId, Long receiptId) {
        throw new UnsupportedOperationException("Exact prepared receipt lock unavailable");
    }

    default Optional<FileParseStageReceiptSnapshot> tryFindWaitingCallbackByIdForUpdate(Long tenantId, Long sourceAppId, Long receiptId) {
        throw new UnsupportedOperationException("Exact callback receipt lock unavailable");
    }

    Optional<FileParseStageReceiptSnapshot> findByStageAttempt(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            FileParseStageCode stageCode,
            int stageAttempt
    );

    Optional<FileParseStageReceiptSnapshot> findByInvocationCodeForUpdate(
            Long tenantId,
            String invocationCode
    );

    boolean transitionDispatchPending(
            Long tenantId,
            Long receiptId,
            long expectedVersionNo,
            FileParseStageReceiptStatus nextStatus,
            Instant dispatchedAt,
            String errorCode,
            boolean retryable,
            Map<String, Object> safeMetrics
    );

    default boolean claimRemoteDispatchPublication(Long tenantId, Long sourceAppId, Long receiptId, long expectedVersionNo,
            Instant dispatchedAt, String dispatchReference, Long dispatchJobId, int dispatchAttempt) {
        throw new UnsupportedOperationException("Remote receipt publication unavailable");
    }

    default boolean recordRemoteDispatchOutcome(Long tenantId, Long sourceAppId, Long receiptId, long expectedVersionNo,
            boolean acceptanceUnknown, String providerRequestId) {
        throw new UnsupportedOperationException("Remote receipt outcome recording unavailable");
    }

    boolean transitionWaitingCallback(
            Long tenantId,
            Long receiptId,
            long expectedVersionNo,
            FileParseStageReceiptStatus nextStatus,
            String outputDigest,
            Map<String, Object> outputArtifactRefs,
            Map<String, Object> safeMetrics,
            String errorCode,
            boolean retryable,
            Instant completedAt
    );

    boolean completePrepared(
            Long tenantId,
            Long sourceAppId,
            Long receiptId,
            long expectedVersionNo,
            FileParseStageReceiptStatus nextStatus,
            String outputDigest,
            Map<String, Object> outputArtifactRefs,
            Map<String, Object> safeMetrics,
            String errorCode,
            boolean retryable,
            Instant completedAt
    );

    boolean resolveWaitingConfirmation(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long asyncJobId,
            FileParseStageCode stageCode,
            int stageOrder,
            int stageAttempt,
            FileParseStageReceiptStatus nextStatus,
            Instant completedAt
    );

    int cancelDispatchPendingByJob(
            Long tenantId,
            Long sourceAppId,
            Long asyncJobId,
            int jobAttempt,
            Instant now
    );

    int cancelActiveByRequest(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Instant now
    );

    Optional<FileParseStageReceiptSnapshot> findLatestByRequestId(
            Long tenantId,
            Long sourceAppId,
            Long requestId
    );

    default Optional<FileParseStageReceiptSnapshot> findSuccessfulPreprocessPagePublication(
            FileParseStageReceiptSnapshot current, Long artifactId) {
        return Optional.empty();
    }

    List<FileParseStageReceiptSnapshot> findLatestByRequestIds(
            Long tenantId,
            Long sourceAppId,
            List<Long> requestIds
    );

    List<FileParseStageReceiptSnapshot> findByRequestId(
            Long tenantId,
            Long sourceAppId,
            Long requestId
    );
}
