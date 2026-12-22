package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobInvocationFence;
import io.saasforge.asynctask.core.AsyncJobInvocationLease;
import io.saasforge.asynctask.core.AsyncJobResultWritebackProcessor;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackOperation;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.file.port.SystemFileStorageProof;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteCallbackStorageProof.Callback;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteCallbackStorageProof.Slot;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.CompletedArtifactRef;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** Shared checks for preflight, native admission, and atomic publication of a remote result. */
public final class FileParseRemoteCallbackOwner {
    private FileParseRemoteCallbackOwner() {
    }

    static Callback capture(AsyncJobWritebackContext context, FileParseStageReceiptSnapshot receipt) {
        return new Callback(context, receipt.receiptId(), receipt.requestId(), receipt.requestGeneration(),
                receipt.stageCode(), receipt.stageAttempt(), dispatchReference(receipt), receipt.dispatchedAt());
    }

    public static Instant requireCurrent(Callback callback, AsyncJob job, FileParseStageReceiptSnapshot receipt,
            FileParseRequestSnapshot request, Instant now) {
        var context = callback.context();
        if (!context.allowedOperations().contains(AsyncJobWritebackOperation.RESULT)
                || !context.jobId().equals(job.jobId()) || job.status() != AsyncJobStatus.WAITING_CALLBACK
                || job.timeoutAt() == null
                || !context.tenantId().equals(receipt.tenantId()) || !context.sourceAppId().equals(receipt.sourceAppId())
                || !context.jobId().equals(receipt.asyncJobId()) || context.attempt() != receipt.jobAttempt()
                || !context.invocationCode().equals(receipt.invocationCode())
                || !callback.receiptId().equals(receipt.receiptId()) || !callback.requestId().equals(receipt.requestId())
                || callback.requestGeneration() != receipt.requestGeneration() || callback.stageCode() != receipt.stageCode()
                || callback.stageAttempt() != receipt.stageAttempt()
                || receipt.executionTarget() != FileParseExecutionTarget.MANAGED_FUNCTION
                || receipt.status() != FileParseStageReceiptStatus.WAITING_CALLBACK
                || !callback.dispatchReference().equals(dispatchReference(receipt))
                || !callback.dispatchedAt().equals(receipt.dispatchedAt())
                || receipt.callbackDeadline() == null || !receipt.callbackDeadline().isAfter(now)
                || !context.tenantId().equals(request.tenantId()) || !context.sourceAppId().equals(request.sourceAppId())
                || !context.jobId().equals(request.asyncJobId()) || !callback.requestId().equals(request.requestId())
                || request.status() != FileParseRequestStatus.WAITING_CALLBACK
                || request.versionNo() != callback.requestGeneration() || request.currentStageCode() != callback.stageCode()) {
            throw stale();
        }
        AsyncJobInvocationFence.requireIdentity(job, new AsyncJobInvocationLease(context.tenantId(), context.sourceAppId(),
                context.jobId(), context.attempt(), context.invocationCode(), context.issuedAt(), context.expiresAt()), now);
        FileParseRemoteDispatchOwner.requirePipelineJob(job, request);
        FileParseRemoteDispatchOwner.requirePreparationEvidence(job, receipt);
        return receipt.callbackDeadline().isBefore(context.expiresAt()) ? receipt.callbackDeadline() : context.expiresAt();
    }

    public static Slot requireSlot(FileParseStageReceiptSnapshot receipt, CompletedArtifactRef artifact) {
        if (!(receipt.outputArtifactRefs().get(artifact.fileCode()) instanceof Map<?, ?> slot)
                || !artifact.fileCode().equals(slot.get("fileCode")) || !artifact.artifactRole().equals(slot.get("artifactRole"))
                || !(slot.get("slotCode") instanceof String code) || code.isBlank()
                || !(slot.get("allowedContentTypes") instanceof List<?> types) || types.isEmpty()
                || !artifact.contentType().equals(types.getFirst())
                || !(slot.get("expiresAt") instanceof String expiry)) throw stale();
        long maximum = LongValueContract.nonNegativeNumber(slot.get("maximumBytes"), "maximumBytes");
        if (artifact.sizeBytes() < 1 || artifact.sizeBytes() > maximum) throw stale();
        var contentTypes = new HashSet<String>();
        for (Object value : types) {
            if (!(value instanceof String type) || type.isBlank() || !contentTypes.add(type)) throw stale();
        }
        return new Slot(code, maximum, Instant.parse(expiry), contentTypes);
    }

    private static String dispatchReference(FileParseStageReceiptSnapshot receipt) {
        Object reference = receipt.safeMetrics().get("dispatchReference");
        Object job = receipt.safeMetrics().get("dispatchJobId");
        long attempt = LongValueContract.nonNegativeNumber(receipt.safeMetrics().get("dispatchAttempt"), "dispatchAttempt");
        if (!(job instanceof String jobId) || !jobId.matches("[1-9][0-9]{0,18}") || attempt < 1
                || receipt.dispatchedAt() == null
                || !("file-parse-remote-dispatch:" + jobId + ":attempt:" + attempt + ":receipt:" + receipt.receiptId()).equals(reference))
            throw stale();
        return (String) reference;
    }

    private static IllegalStateException stale() {
        return new IllegalStateException("FILE_PARSE_REMOTE_CALLBACK_NOT_CURRENT");
    }

    /** File publication requires the processor's active writeback transaction and this exact preflight. */
    public static final class Publication implements SystemFileStorageProof {
        private final FileParseRemoteCallbackStorageProof verification;
        private final AsyncJobResultWritebackProcessor.Commit authority;

        Publication(FileParseRemoteCallbackStorageProof verification, AsyncJobResultWritebackProcessor.Commit authority) {
            this.verification = verification;
            this.authority = authority;
        }

        public FileParseRemoteCallbackStorageProof verification() { return verification; }

        public void requirePublishing(AsyncJobResultWritebackProcessor issuer) {
            verification.requirePublishing(authority, issuer);
        }
    }
}
