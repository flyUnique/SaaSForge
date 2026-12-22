package io.saasforge.fileparsing.application.scheduling;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.application.pipeline.FileParsePipelineJobPayload;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.stage.FileParseStorageProof;
import io.saasforge.fileparsing.core.stage.FormalFileParseAiSource;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import java.util.Objects;

/** Immutable server acceptance fact. Never backfilled while replaying an existing request. */
public final class FileParseMediaIdentityAcceptance {
    public static final String PAYLOAD_KEY = "mediaIdentityContractVersion";
    public static final int VERSION = 1;
    private final FileParseRequestRepository requests;
    private final AsyncJobRepository jobs;
    private final io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner debugOwners;
    public FileParseMediaIdentityAcceptance(FileParseRequestRepository requests, AsyncJobRepository jobs) {
        this(requests, jobs, null);
    }
    public FileParseMediaIdentityAcceptance(FileParseRequestRepository requests, AsyncJobRepository jobs,
            io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner debugOwners) {
        this.requests=Objects.requireNonNull(requests); this.jobs=Objects.requireNonNull(jobs); this.debugOwners=debugOwners;
    }
    public void requireAccepted(Long tenantId, Long appId, Long requestId) {
        var request=requests.findSnapshotById(tenantId,appId,requestId).orElseThrow(FileParseMediaIdentityAcceptance::reconciliation);
        var job=jobs.findById(tenantId,appId,request.asyncJobId()).orElseThrow(FileParseMediaIdentityAcceptance::reconciliation);
        if (!Integer.toString(VERSION).equals(String.valueOf(job.payload().get(PAYLOAD_KEY)))) throw reconciliation();
        try {
            var selection=FileParsePipelineJobPayload.from(job);
            if (!requestId.equals(selection.requestId()) || !request.profileVersionId().equals(selection.profileVersionId())
                    || !request.inputDigest().equals(selection.inputDigest())) throw reconciliation();
        } catch (IllegalArgumentException invalid) { throw reconciliation(); }
    }

    public boolean acceptsFormalAiOutput(FileParseStorageProof proof) {
        if (proof == null) return false;
        return jobs.findById(proof.tenantId(), proof.sourceAppId(), proof.jobId())
                .filter(job -> Integer.toString(FormalFileParseAiSource.VERSION).equals(
                        String.valueOf(job.payload().get(FormalFileParseAiSource.JOB_PAYLOAD_KEY))))
                .isPresent();
    }
    public void requireAcceptedDebug(io.saasforge.fileparsing.application.debug.FileParseDebugExecution execution,
            io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Selection selection,
            io.saasforge.fileparsing.port.ExecuteFileParseMultimodalAiCommand source) {
        if (debugOwners == null) throw new IllegalStateException("DEBUG_RUN owner verification is required");
        debugOwners.requireMediaSource(execution, selection, source);
    }
    private static FileParseStageExecutionException reconciliation() {
        return new FileParseStageExecutionException("MEDIA_IDENTITY_RECONCILIATION_REQUIRED",false);
    }
}
