package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStepStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseRemoteDispatchStorageProof.Attempt;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

/** Shared owner of the current waiting parent, request, running dispatch and prepared receipt. */
public final class FileParseRemoteDispatchOwner {
    private final AsyncJobRepository jobs;
    private final FileParseRequestRepository requests;
    private final FileParseStageReceiptRepository receipts;
    private final Clock clock;

    public FileParseRemoteDispatchOwner(AsyncJobRepository jobs, FileParseRequestRepository requests,
            FileParseStageReceiptRepository receipts, Clock clock) {
        this.jobs = jobs;
        this.requests = requests;
        this.receipts = receipts;
        this.clock = clock;
    }

    public Current requireCurrent(Attempt attempt, boolean lock) {
        var tenantId = attempt.tenantId();
        var appId = attempt.sourceAppId();
        var requestId = attempt.requestId();
        // Preparation and callback may hold the parent Job before the request. Other FileParse lifecycle
        // paths hold the request first, and preparation can independently reserve a File target. Keep
        // every remote fence nonblocking while the vault transaction already holds its scope rows.
        var parent = findRemoteJob(tenantId, appId, attempt.parentJobId(), lock);
        if (parent.status() != AsyncJobStatus.WAITING_CALLBACK || parent.cancellationRequestedAt() != null
                || parent.timeoutAt() == null || !parent.timeoutAt().isAfter(clock.instant())) throw stale();
        var request = (lock ? requests.tryFindSnapshotByIdForUpdate(tenantId, appId, requestId)
                : requests.findSnapshotById(tenantId, appId, requestId)).orElseThrow(FileParseRemoteDispatchOwner::stale);
        if (!request.asyncJobId().equals(parent.jobId()) || request.status() != FileParseRequestStatus.WAITING_CALLBACK) throw stale();
        requirePipelineJob(parent, request);

        var job = findRemoteJob(tenantId, appId, attempt.jobId(), lock);
        if (job.status() != AsyncJobStatus.RUNNING || job.attempts() != attempt.attemptNo() || job.startedAt() == null
                || Duration.between(attempt.startedAt(), job.startedAt()).abs().compareTo(Duration.ofNanos(1000)) >= 0
                || job.cancellationRequestedAt() != null || job.timeoutAt() == null || !job.timeoutAt().isAfter(clock.instant())) throw stale();
        var receipt = (lock ? receipts.claimDispatchPendingById(tenantId, appId, attempt.receiptId())
                : receipts.findById(tenantId, appId, attempt.receiptId())).orElseThrow(FileParseRemoteDispatchOwner::stale);
        if (!receipt.requestId().equals(requestId) || !receipt.asyncJobId().equals(parent.jobId())
                || receipt.jobAttempt() != parent.attempts() || receipt.versionNo() != attempt.receiptVersion()
                || receipt.requestGeneration() != request.versionNo() || receipt.stageCode() != request.currentStageCode()
                || receipt.status() != FileParseStageReceiptStatus.DISPATCH_PENDING
                || receipt.executionTarget() != FileParseExecutionTarget.MANAGED_FUNCTION
                || receipt.callbackDeadline() == null || !receipt.callbackDeadline().isAfter(clock.instant())) throw stale();
        try {
            FileParseRemoteStageDispatchJobPayload.from(job).requireReceipt(receipt, tenantId, appId);
        } catch (IllegalArgumentException invalid) {
            throw stale();
        }
        requirePreparationEvidence(parent, receipt);
        return new Current(parent, job, receipt);
    }

    public record Current(AsyncJob parent, AsyncJob child, FileParseStageReceiptSnapshot receipt) {
        public Instant grantUntil() {
            return parent.timeoutAt().isBefore(receipt.callbackDeadline()) ? parent.timeoutAt() : receipt.callbackDeadline();
        }
    }

    private AsyncJob findRemoteJob(Long tenantId, Long appId, Long jobId, boolean lock) {
        return (lock ? jobs.tryFindByIdForUpdate(tenantId, appId, jobId) : jobs.findById(tenantId, appId, jobId))
                .orElseThrow(FileParseRemoteDispatchOwner::stale);
    }

    public static void requirePipelineJob(AsyncJob job, FileParseRequestSnapshot request) {
        FileParsePipelineJobPayload payload;
        try { payload = FileParsePipelineJobPayload.from(job); }
        catch (IllegalArgumentException invalid) { throw stale(); }
        if (!request.requestId().equals(payload.requestId()) || !request.profileVersionId().equals(payload.profileVersionId())
                || !request.profileCode().equals(payload.profileCode()) || !request.businessHandlerCode().equals(payload.businessHandlerCode())
                || !request.bizType().equals(payload.bizType()) || !request.bizId().equals(payload.bizId())
                || !request.inputFileCode().equals(payload.inputFileCode()) || !request.inputDigest().equals(payload.inputDigest())) throw stale();
    }

    static void requirePreparationEvidence(AsyncJob parent, FileParseStageReceiptSnapshot receipt) {
        String stage = receipt.stageCode().name().toLowerCase(Locale.ROOT).replace('_', '-');
        if (parent.steps().stream().noneMatch(step -> step.status() == AsyncJobStepStatus.SUCCEEDED
                && ("prepare-cloud-function-" + parent.attempts() + "-" + stage).equals(step.stepName())
                && receipt.receiptId().toString().equals(step.resultPayload().get("receiptId"))
                && receipt.invocationCode().equals(step.resultPayload().get("invocationCode"))
                && receipt.inputDigest().equals(step.resultPayload().get("inputDigest")))) throw stale();
    }

    private static IllegalStateException stale() {
        return new IllegalStateException("FILE_PARSE_REMOTE_DISPATCH_NOT_CURRENT");
    }
}
