package io.saasforge.fileparsing;

import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageOutput;

import java.util.HashMap;
import java.util.List;
import java.util.Optional;

public abstract class StageOutputMemory implements FileParseStageReceiptRepository {
    private final java.util.Map<List<Long>, FileParseStageOutput> stageOutputs = new HashMap<>();

    @Override public Optional<io.saasforge.fileparsing.port.FileParseFlowOpenReceipt> findOpenFlow(Long tenant,Long app,Long request,Long job,io.saasforge.fileparsing.core.stage.FileParseStageCode stage) { return Optional.empty(); }
    @Override public boolean deferFlowNodes(io.saasforge.fileparsing.port.FileParseFlowReceiptFence fence,List<io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef> flows,
            java.time.Instant next,String reason,java.time.Instant now) { throw new AssertionError("No Flow wait state in this ordinary-stage fixture"); }
    @Override public void saveFlowStageOutput(io.saasforge.fileparsing.port.FileParseFlowReceiptFence fence,FileParseStageOutput output,java.time.Instant now) {
        saveStageOutput(fence.receipt().tenantId(),fence.receipt().sourceAppId(),fence.receipt().receiptId(),fence.receipt().versionNo(),output);
    }
    @Override public boolean completeFlowNodes(io.saasforge.fileparsing.port.FileParseFlowReceiptFence fence,io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus status,String digest,
            java.util.Map<String,Object> refs,java.util.Map<String,Object> metrics,String error,boolean retryable,java.time.Instant now) { throw new AssertionError("No Flow completion state in this ordinary-stage fixture"); }

    @Override
    public void saveStageOutput(
            Long tenantId,
            Long sourceAppId,
            Long receiptId,
            long expectedVersionNo,
            FileParseStageOutput output
    ) {
        if (stageOutputs.putIfAbsent(List.of(tenantId, sourceAppId, receiptId), output) != null) {
            throw new IllegalStateException("stage output no longer accepts completion");
        }
    }

    public Optional<FileParseStageOutput> findStageOutput(Long tenantId, Long sourceAppId, Long receiptId) {
        return Optional.ofNullable(stageOutputs.get(List.of(tenantId, sourceAppId, receiptId)));
    }

        @Override
        public void save(io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot receipt) {
            throw new AssertionError("Unused repository capability: save");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot> claimDispatchPending(Long tenantId, Long sourceAppId, int limit) {
            throw new AssertionError("Unused repository capability: claimDispatchPending");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseDispatchScope> findDispatchPendingScopes(int limit) {
            throw new AssertionError("Unused repository capability: findDispatchPendingScopes");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot> claimDispatchPendingById(
            Long tenantId,
            Long sourceAppId,
            Long receiptId
    ) {
            throw new AssertionError("Unused repository capability: claimDispatchPendingById");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot> findById(
            Long tenantId,
            Long sourceAppId,
            Long receiptId
    ) {
            throw new AssertionError("Unused repository capability: findById");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot> findByStageAttempt(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            io.saasforge.fileparsing.core.stage.FileParseStageCode stageCode,
            int stageAttempt
    ) {
            throw new AssertionError("Unused repository capability: findByStageAttempt");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot> findByInvocationCodeForUpdate(
            Long tenantId,
            String invocationCode
    ) {
            throw new AssertionError("Unused repository capability: findByInvocationCodeForUpdate");
        }

        @Override
        public boolean transitionDispatchPending(
            Long tenantId,
            Long receiptId,
            long expectedVersionNo,
            io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus nextStatus,
            java.time.Instant dispatchedAt,
            String errorCode,
            boolean retryable,
            java.util.Map<String, Object> safeMetrics
    ) {
            throw new AssertionError("Unused repository capability: transitionDispatchPending");
        }

        @Override
        public boolean transitionWaitingCallback(
            Long tenantId,
            Long receiptId,
            long expectedVersionNo,
            io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus nextStatus,
            String outputDigest,
            java.util.Map<String, Object> outputArtifactRefs,
            java.util.Map<String, Object> safeMetrics,
            String errorCode,
            boolean retryable,
            java.time.Instant completedAt
    ) {
            throw new AssertionError("Unused repository capability: transitionWaitingCallback");
        }

        @Override
        public boolean completePrepared(
            Long tenantId,
            Long sourceAppId,
            Long receiptId,
            long expectedVersionNo,
            io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus nextStatus,
            String outputDigest,
            java.util.Map<String, Object> outputArtifactRefs,
            java.util.Map<String, Object> safeMetrics,
            String errorCode,
            boolean retryable,
            java.time.Instant completedAt
    ) {
            throw new AssertionError("Unused repository capability: completePrepared");
        }

        @Override
        public boolean resolveWaitingConfirmation(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long asyncJobId,
            io.saasforge.fileparsing.core.stage.FileParseStageCode stageCode,
            int stageOrder,
            int stageAttempt,
            io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus nextStatus,
            java.time.Instant completedAt
    ) {
            throw new AssertionError("Unused repository capability: resolveWaitingConfirmation");
        }

        @Override
        public int cancelDispatchPendingByJob(
            Long tenantId,
            Long sourceAppId,
            Long asyncJobId,
            int jobAttempt,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: cancelDispatchPendingByJob");
        }

        @Override
        public int cancelActiveByRequest(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: cancelActiveByRequest");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot> findLatestByRequestId(
            Long tenantId,
            Long sourceAppId,
            Long requestId
    ) {
            throw new AssertionError("Unused repository capability: findLatestByRequestId");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot> findLatestByRequestIds(
            Long tenantId,
            Long sourceAppId,
            java.util.List<Long> requestIds
    ) {
            throw new AssertionError("Unused repository capability: findLatestByRequestIds");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot> findByRequestId(
            Long tenantId,
            Long sourceAppId,
            Long requestId
    ) {
            throw new AssertionError("Unused repository capability: findByRequestId");
        }
}
