package io.saasforge.fileparsing.application.operation;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.CancelInternalFileUploadCommand;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteStagePreparationService;
import io.saasforge.fileparsing.application.pipeline.FileParsePipelineJobPayload;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointState;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseCompletionPublisher;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Transactional
public class FileParseLifecycleService {

    private static final String FILE_PARSE_REQUEST = "FILE_PARSE_REQUEST";

    private final FileParseRequestRepository requestRepository;
    private final FileParseCheckpointRepository checkpointRepository;
    private final FileParseGroupRepository groupRepository;
    private final FileParseStageReceiptRepository receiptRepository;
    private final InternalArtifactApplicationService internalArtifacts;
    private final Clock clock;
    private AsyncJobRepository jobs;
    private FileParseCompletionPublisher completionPublisher = fact -> {
        throw new IllegalStateException("file parse completion publisher is unavailable");
    };

    public FileParseLifecycleService withJobRepository(AsyncJobRepository repository) {
        this.jobs = Objects.requireNonNull(repository);
        return this;
    }

    public FileParseLifecycleService withCompletionPublisher(FileParseCompletionPublisher publisher) {
        this.completionPublisher = Objects.requireNonNull(publisher);
        return this;
    }

    public FileParseLifecycleService(
            FileParseRequestRepository requestRepository,
            FileParseCheckpointRepository checkpointRepository,
            FileParseGroupRepository groupRepository,
            FileParseStageReceiptRepository receiptRepository,
            InternalArtifactApplicationService internalArtifacts,
            Clock clock
    ) {
        this.requestRepository = Objects.requireNonNull(requestRepository, "requestRepository must not be null");
        this.checkpointRepository = Objects.requireNonNull(checkpointRepository, "checkpointRepository must not be null");
        this.groupRepository = Objects.requireNonNull(groupRepository, "groupRepository must not be null");
        this.receiptRepository = Objects.requireNonNull(receiptRepository, "receiptRepository must not be null");
        this.internalArtifacts = Objects.requireNonNull(internalArtifacts, "internalArtifacts must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public boolean cancel(FileParseRequestSnapshot request, SecurityContext context) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(context, "context must not be null");
        if (!request.tenantId().equals(context.tenantId()) || !request.sourceAppId().equals(context.appId())) {
            throw new IllegalArgumentException("file parse cancellation scope does not match request");
        }
        Instant now = clock.instant();
        boolean changed = requestRepository.compareAndSetState(
                request.tenantId(),
                request.sourceAppId(),
                request.requestId(),
                request.versionNo(),
                FileParseRequestStatus.CANCELLED,
                request.currentStageCode(),
                null,
                now
        );
        if (!changed) {
            FileParseRequestSnapshot latest = requestRepository.findSnapshotByIdForUpdate(
                    request.tenantId(), request.sourceAppId(), request.requestId()
            ).orElseThrow(() -> new IllegalStateException("file parse request disappeared during cancellation"));
            if (latest.status() != FileParseRequestStatus.CANCELLED) {
                throw new IllegalStateException("file parse request changed before cancellation completion");
            }
        }

        List<FileParseStageReceiptSnapshot> receipts = receiptRepository.findByRequestId(
                request.tenantId(), request.sourceAppId(), request.requestId()
        );
        closeCheckpoint(request, context, now);
        cancelGroups(
                request,
                context.actor().actorType().name(),
                context.actor().actorId(),
                null,
                now
        );
        receiptRepository.cancelActiveByRequest(request.tenantId(), request.sourceAppId(), request.requestId(), now);
        cancelPendingUploads(request, receipts);
        return changed;
    }

    public void reconcileFailedJob(AsyncJob job, long expectedRequestVersion) {
        FileParsePipelineJobPayload.from(Objects.requireNonNull(job));
        if (expectedRequestVersion < 0) { throw new IllegalArgumentException("request version must be nonnegative"); }
        if (job.status() != AsyncJobStatus.FAILED && job.status() != AsyncJobStatus.TIMEOUT) { return; }
        terminateFromJob(job, FileParseRequestStatus.FAILED, FileParseCheckpointState.EXPIRED, false,
                expectedRequestVersion, true);
    }

    public void onJobFailed(AsyncJob job) {
        FileParsePipelineJobPayload.from(Objects.requireNonNull(job));
        if (job.status() != AsyncJobStatus.FAILED && job.status() != AsyncJobStatus.TIMEOUT) {
            return;
        }
        terminateFromJob(job, FileParseRequestStatus.FAILED, FileParseCheckpointState.EXPIRED, false);
    }

    public void onJobCancelled(AsyncJob job) {
        terminateFromJob(job, FileParseRequestStatus.CANCELLED, FileParseCheckpointState.CANCELLED, true);
    }

    private void terminateFromJob(
            AsyncJob job,
            FileParseRequestStatus requestStatus,
            FileParseCheckpointState checkpointState,
            boolean cancelGroups
    ) {
        terminateFromJob(job, requestStatus, checkpointState, cancelGroups, null, false);
    }

    private void terminateFromJob(AsyncJob job, FileParseRequestStatus requestStatus,
            FileParseCheckpointState checkpointState, boolean cancelGroups, Long expectedVersion, boolean recovery) {
        Objects.requireNonNull(job, "job must not be null");
        Long requestId = FileParsePipelineJobPayload.from(job).requestId();
        FileParseRequestSnapshot request = requestRepository.findSnapshotByIdForUpdate(
                job.tenantId(), job.sourceAppId(), requestId
        ).orElse(null);
        if (request == null || (expectedVersion != null && request.versionNo() != expectedVersion)
                || (requestStatus == FileParseRequestStatus.FAILED
                    && (request.status() == FileParseRequestStatus.CANDIDATE_READY
                        || request.status() == FileParseRequestStatus.PARTIALLY_READY))
                || (request.status().isTerminal() && request.status() != requestStatus)) {
            return;
        }
        if (!request.requestId().equals(requestId) || !request.tenantId().equals(job.tenantId())
                || !request.sourceAppId().equals(job.sourceAppId()) || !request.asyncJobId().equals(job.jobId())
                || !request.bizType().equals(job.bizType()) || !request.bizId().equals(job.bizId())) {
            throw new IllegalArgumentException("file parse lifecycle job does not match its current request generation");
        }
        if (requestStatus == FileParseRequestStatus.FAILED) {
            if (jobs == null) { throw new IllegalStateException("terminal lifecycle requires the current job repository"); }
            // Match the request-then-job lock order used by manual retry. An old callback cannot
            // terminate the new generation even though manual retry deliberately reuses the job ID.
            AsyncJob current = jobs.findByIdForUpdate(job.tenantId(), job.sourceAppId(), job.jobId()).orElse(null);
            if (current == null || current.status() != job.status() || current.versionNo() != job.versionNo()
                    || current.attempts() != job.attempts()) { return; }
        }
        Instant now = clock.instant();
        boolean stateChanged = request.status() != requestStatus;
        if (stateChanged) {
            if (!requestRepository.compareAndSetState(
                    request.tenantId(), request.sourceAppId(), request.requestId(), request.versionNo(),
                    requestStatus, request.currentStageCode(), null, now
            )) {
                throw new IllegalStateException("file parse request changed before async terminal transition");
            }
        }
        String executionRef = FileParseRemoteStagePreparationService.executionRef(
                job.jobId(), Math.max(1, job.attempts())
        );
        closeSystemCheckpoint(request, checkpointState, executionRef, now);
        if (cancelGroups) {
            cancelGroups(request, "SYSTEM", null, executionRef, now);
        }
        List<FileParseStageReceiptSnapshot> receipts = receiptRepository.findByRequestId(
                request.tenantId(), request.sourceAppId(), request.requestId()
        );
        receiptRepository.cancelActiveByRequest(request.tenantId(), request.sourceAppId(), request.requestId(), now);
        // Reconciliation is database-only. File expiration handles abandoned upload objects.
        if (!recovery) { cancelPendingUploads(request, receipts); }
        if (stateChanged && requestStatus == FileParseRequestStatus.FAILED) {
            completionPublisher.publish(new FileParseCompletionFact(
                    new FileParseExecutionScope(request.tenantId(), request.sourceAppId(), request.requestId()),
                    FileParseCompletionFact.Kind.PARSING_FAILED, null, null, null, null, requestStatus.name(),
                    now, executionRef, job.traceId()));
        }
    }

    private void closeCheckpoint(FileParseRequestSnapshot request, SecurityContext context, Instant now) {
        FileParseCheckpoint checkpoint = checkpointRepository.findOpen(
                request.tenantId(), request.sourceAppId(), request.requestId()
        ).orElse(null);
        if (checkpoint == null) {
            return;
        }
        if (!checkpointRepository.compareAndResolveCheckpoint(
                request.tenantId(),
                request.sourceAppId(),
                checkpoint.checkpointId(),
                checkpoint.versionNo(),
                FileParseCheckpointState.CANCELLED,
                context.actor().actorType().name(),
                context.actor().actorId(),
                now,
                Map.of("resolution", "REQUEST_CANCELLED")
        )) {
            throw new IllegalStateException("file parse checkpoint changed during cancellation");
        }
    }

    private void closeSystemCheckpoint(
            FileParseRequestSnapshot request,
            FileParseCheckpointState state,
            String executionRef,
            Instant now
    ) {
        FileParseCheckpoint checkpoint = checkpointRepository.findOpen(
                request.tenantId(), request.sourceAppId(), request.requestId()
        ).orElse(null);
        if (checkpoint == null) {
            return;
        }
        if (!checkpointRepository.compareAndResolveSystemCheckpoint(
                request.tenantId(), request.sourceAppId(), checkpoint.checkpointId(), checkpoint.versionNo(),
                state, executionRef, now, Map.of("resolution", "ASYNC_JOB_" + state.name())
        )) {
            throw new IllegalStateException("file parse checkpoint changed during async terminal transition");
        }
    }

    private void cancelGroups(
            FileParseRequestSnapshot request,
            String actorType,
            Long actorId,
            String actorRef,
            Instant now
    ) {
        for (FileParseGroup group : groupRepository.findByRequestId(
                request.tenantId(), request.sourceAppId(), request.requestId()
        )) {
            if (group.state() == FileParseGroupState.REJECTED || group.state() == FileParseGroupState.CANCELLED) {
                continue;
            }
            FileParseGroup cancelled = new FileParseGroup(
                    group.groupId(), group.tenantId(), group.sourceAppId(), group.requestId(), group.groupCode(),
                    group.groupType(), group.groupOrder(), FileParseGroupState.CANCELLED, group.confidence(),
                    group.safeSummary(), group.versionNo() + 1, group.createdByType(), group.createdById(),
                    group.createdByRef(), group.createdAt(), actorType, actorId, actorRef, now
            );
            if (!groupRepository.compareAndUpdate(cancelled, group.versionNo())) {
                throw new IllegalStateException("file parse group changed during cancellation");
            }
        }
    }

    private void cancelPendingUploads(
            FileParseRequestSnapshot request,
            List<FileParseStageReceiptSnapshot> receipts
    ) {
        for (FileParseStageReceiptSnapshot receipt : receipts) {
            if (receipt.status() != FileParseStageReceiptStatus.PREPARED
                    && receipt.status() != FileParseStageReceiptStatus.DISPATCH_PENDING
                    && receipt.status() != FileParseStageReceiptStatus.WAITING_CALLBACK) {
                continue;
            }
            for (Object value : receipt.outputArtifactRefs().values()) {
                if (!(value instanceof Map<?, ?> reference)) {
                    continue;
                }
                String fileCode = text(reference.get("fileCode"));
                String artifactRole = text(reference.get("artifactRole"));
                if (fileCode == null || artifactRole == null) {
                    continue;
                }
                internalArtifacts.cancelUpload(new CancelInternalFileUploadCommand(
                        request.tenantId(),
                        request.sourceAppId(),
                        fileCode,
                        FileParseRemoteStagePreparationService.executionRef(
                                receipt.asyncJobId(),
                                receipt.jobAttempt()
                        )
                ));
            }
        }
    }

    private static String text(Object value) {
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        return value.toString();
    }

}
