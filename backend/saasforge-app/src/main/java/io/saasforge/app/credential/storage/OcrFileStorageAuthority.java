package io.saasforge.app.credential.storage;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.ocr.adapter.asynctask.OcrAsyncJobHandler;
import io.saasforge.ocr.application.OcrFileStorageProof;
import io.saasforge.ocr.application.OcrRecognitionJobPayload;
import io.saasforge.ocr.domain.OcrRecognition;
import io.saasforge.ocr.port.OcrRecognitionRepository;
import io.saasforge.security.ExecutionScope;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

import static io.saasforge.app.credential.storage.StorageExecutionAuthority.denied;

final class OcrFileStorageAuthority {
    private final AsyncJobRepository jobs;
    private final OcrRecognitionRepository recognitions;
    private final Clock clock;

    OcrFileStorageAuthority(AsyncJobRepository jobs, OcrRecognitionRepository recognitions, Clock clock) {
        this.jobs = jobs;
        this.recognitions = recognitions;
        this.clock = clock;
    }

    AsyncJob requireCurrentJob(OcrFileStorageProof proof, FileStorageOperation operation, boolean lock) {
        var execution = operation.execution();
        if (operation.action() != FileStorageOperation.Action.SIGN_ACCESS || operation.legacyRead() != null
                || !OcrFileStorageProof.PURPOSE.equals(operation.internalPurpose())
                || !execution.tenantId().equals(proof.tenantId()) || !execution.sourceAppId().equals(proof.sourceAppId())
                || !proof.reference().equals(execution.executionReference())) throw denied();
        var current = (lock ? jobs.findByIdForUpdate(proof.tenantId(), proof.sourceAppId(), proof.jobId())
                : jobs.findById(proof.tenantId(), proof.sourceAppId(), proof.jobId())).orElseThrow(StorageExecutionAuthority::denied);
        if (current.executionScope() != ExecutionScope.APP || current.status() != AsyncJobStatus.RUNNING
                || current.cancellationRequestedAt() != null || current.attempts() != proof.attempt()
                || proof.startedAt() == null || !proof.startedAt().equals(current.startedAt())
                || !OcrAsyncJobHandler.JOB_TYPE.equals(current.jobType()) || !"ocr_recognition".equals(current.bizType())
                || !proof.recognitionId().toString().equals(current.bizId())
                || current.timeoutAt() != null && !clock.instant().isBefore(current.timeoutAt())) throw denied();
        return current;
    }

    Instant requireCurrentSource(OcrFileStorageProof proof, FileStorageOperation operation, AsyncJob job, boolean lock) {
        var identity = operation.identity();
        var binding = operation.validatedBinding();
        OcrRecognitionJobPayload accepted;
        try {
            accepted = OcrRecognitionJobPayload.from(job.payload());
        } catch (IllegalArgumentException malformed) {
            throw denied();
        }
        if (accepted.urlSource() || !proof.recognitionId().equals(accepted.recognitionId())
                || binding == null || !proof.tenantId().equals(identity.ownerTenantId())
                || !proof.tenantId().equals(binding.tenantId()) || !proof.sourceAppId().equals(binding.sourceAppId())
                || !identity.fileId().equals(binding.fileId()) || !accepted.sourceBindingId().equals(binding.bindingId())
                || !accepted.fileCode().equals(identity.fileCode())
                || !binding.matchesRole(accepted.sourceBinding().bizType(), accepted.sourceBinding().bizId(),
                        accepted.sourceBinding().bizRole())) throw denied();

        var recognition = recognition(proof);
        if (lock) {
            recognitions.lockSubmission(proof.tenantId(), proof.sourceAppId(), recognition.idempotencyKey());
            recognition = recognition(proof);
        }
        if (recognition.completedAt() != null || recognition.urlSource() != null
                || !job.jobId().equals(recognition.asyncJobId()) || !accepted.fileCode().equals(recognition.fileCode())
                || accepted.recognitionType() != recognition.recognitionType()
                || accepted.providerCode() != null && !Objects.equals(accepted.providerCode(), recognition.providerCode())) throw denied();
        return job.timeoutAt() == null ? Instant.MAX : job.timeoutAt();
    }

    private OcrRecognition recognition(OcrFileStorageProof proof) {
        return recognitions.findById(proof.tenantId(), proof.sourceAppId(), proof.recognitionId())
                .orElseThrow(StorageExecutionAuthority::denied);
    }
}
