package io.saasforge.fileparsing.application.operation;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.fileparsing.application.scheduling.FileParseExecutionDeadline;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

/** One policy for the actions exposed by queries and accepted by operations. */
public final class FileParseRecoveryEligibility {

    private final Predicate<FileParseRequestSnapshot> readiness;

    public FileParseRecoveryEligibility(Predicate<FileParseRequestSnapshot> readiness) {
        this.readiness = Objects.requireNonNull(readiness, "readiness must not be null");
    }

    public boolean retryEligible(FileParseRequestSnapshot request, boolean resultExists, Optional<AsyncJob> job,
            Optional<FileParseStageReceiptSnapshot> latestReceipt) {
        if (isAccepted(request.status()) || request.status() == FileParseRequestStatus.REJECTED
                || request.status() == FileParseRequestStatus.CANCELLED || resultExists || !retryableJob(request, job)) {
            return false;
        }
        boolean retryableStage = request.status() == FileParseRequestStatus.FAILED
                ? latestReceipt.filter(receipt -> receipt.status() == FileParseStageReceiptStatus.FAILED)
                        .map(FileParseStageReceiptSnapshot::retryable).orElse(true)
                : latestReceipt.filter(receipt -> receipt.status() == FileParseStageReceiptStatus.FAILED)
                        .filter(FileParseStageReceiptSnapshot::retryable).isPresent();
        return retryableStage && readiness.test(request);
    }

    public boolean retryStageEligible(FileParseRequestSnapshot request, boolean resultExists, Optional<AsyncJob> job,
            Optional<FileParseStageReceiptSnapshot> latestReceipt, FileParseStageCode stageCode) {
        if ((request.status().isTerminal() && request.status() != FileParseRequestStatus.FAILED)
                || resultExists || !retryableJob(request, job)) {
            return false;
        }
        return latestReceipt.filter(receipt -> receipt.stageCode() == stageCode)
                .filter(receipt -> receipt.status() == FileParseStageReceiptStatus.FAILED)
                .filter(FileParseStageReceiptSnapshot::retryable).isPresent() && readiness.test(request);
    }

    public boolean cancelEligible(FileParseRequestSnapshot request, boolean resultExists, Optional<AsyncJob> job) {
        if (isAccepted(request.status()) || request.status() == FileParseRequestStatus.REJECTED
                || request.status() == FileParseRequestStatus.CANCELLED
                || job.filter(value -> FileParseExecutionDeadline.matches(request, value)).isEmpty()) {
            return false;
        }
        AsyncJobStatus jobStatus = job.get().status();
        if (request.status() == FileParseRequestStatus.CANDIDATE_READY || request.status() == FileParseRequestStatus.PARTIALLY_READY) {
            return resultExists && jobStatus == AsyncJobStatus.SUCCEEDED;
        }
        if (request.status() == FileParseRequestStatus.FAILED) {
            return !resultExists && isFailed(jobStatus);
        }
        return (request.status() == FileParseRequestStatus.CREATED || request.status() == FileParseRequestStatus.PROCESSING
                || request.status() == FileParseRequestStatus.WAITING_CALLBACK || request.status() == FileParseRequestStatus.WAITING_CONFIRMATION)
                && !resultExists && (isActive(jobStatus) || isFailed(jobStatus));
    }

    private static boolean retryableJob(FileParseRequestSnapshot request, Optional<AsyncJob> job) {
        return job.filter(value -> FileParseExecutionDeadline.matches(request, value) && value.timeoutAt() != null)
                .map(AsyncJob::status).filter(FileParseRecoveryEligibility::isFailed).isPresent();
    }

    public static boolean isActive(AsyncJobStatus status) {
        return status == AsyncJobStatus.PENDING || status == AsyncJobStatus.RUNNING || status == AsyncJobStatus.WAITING_RETRY
                || status == AsyncJobStatus.WAITING_INPUT || status == AsyncJobStatus.WAITING_CALLBACK;
    }

    private static boolean isFailed(AsyncJobStatus status) {
        return status == AsyncJobStatus.FAILED || status == AsyncJobStatus.TIMEOUT;
    }

    private static boolean isAccepted(FileParseRequestStatus status) {
        return status == FileParseRequestStatus.ACCEPTED || status == FileParseRequestStatus.PARTIALLY_ACCEPTED;
    }
}
