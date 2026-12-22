package io.saasforge.fileparsing.application.pipeline;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResultWritebackProcessor;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobWritebackCommand;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackDecision;
import io.saasforge.file.application.VerifiedInternalArtifactUpload;
import io.saasforge.fileparsing.adapter.file.FileParseRemoteArtifactFinalizer;
import io.saasforge.fileparsing.core.request.FileParseRequest;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseRemoteStageErrorSanitizer;
import io.saasforge.fileparsing.core.stage.FileParseStageCompletionArtifacts;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.stage.StageCompletion;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

public class FileParseRemoteStageCompletionService {
    private final FileParseStageReceiptRepository receiptRepository;
    private final FileParseRemoteArtifactFinalizer artifactFinalizer;
    private final Clock clock;
    private final FileParseRequestRepository requestRepository;
    private final FileParseCheckpointRepository checkpointRepository;
    private final Supplier<Long> idSupplier;
    private final ObjectMapper objectMapper;
    private final FileParseStageOutputService stageOutputs;
    private final FileParseStageTransactions transactions;
    private FileParseStageWorkspaceWriter workspaceWriter;

    public FileParseRemoteStageCompletionService withWorkspaceWriter(FileParseStageWorkspaceWriter workspaceWriter) {
        this.workspaceWriter = Objects.requireNonNull(workspaceWriter);
        return this;
    }

    public FileParseRemoteStageCompletionService(
            FileParseStageReceiptRepository receiptRepository,
            FileParseRemoteArtifactFinalizer artifactFinalizer,
            Clock clock,
            FileParseRequestRepository requestRepository,
            FileParseCheckpointRepository checkpointRepository,
            Supplier<Long> idSupplier,
            ObjectMapper objectMapper,
            FileParsePayloadJsonCodec payloadJson,
            FileParseStageTransactions transactions
    ) {
        this.receiptRepository = Objects.requireNonNull(receiptRepository, "receiptRepository must not be null");
        this.artifactFinalizer = artifactFinalizer;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.requestRepository = requestRepository;
        this.checkpointRepository = checkpointRepository;
        this.idSupplier = idSupplier;
        this.objectMapper = objectMapper == null ? new tools.jackson.databind.json.JsonMapper() : objectMapper.rebuild().build();
        this.stageOutputs = new FileParseStageOutputService(
                receiptRepository,
                Objects.requireNonNull(payloadJson, "payloadJson must not be null"),
                this.objectMapper
        );
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
    }

    public String evidenceStepName(AsyncJobWritebackContext context) {
        FileParseStageReceiptSnapshot receipt = receiptRepository.findByInvocationCodeForUpdate(
                        Objects.requireNonNull(context, "context must not be null").tenantId(),
                        context.invocationCode()
                )
                .orElseThrow(() -> new IllegalStateException("file parse stage receipt is unavailable"));
        return "cloud-function-" + context.attempt() + "-" + lowerStage(receipt.stageCode());
    }

    public Optional<String> findVerifiedCallbackDigest(AsyncJobWritebackContext context) {
        return receiptRepository.findByInvocationCodeForUpdate(context.tenantId(), context.invocationCode())
                .filter(receipt -> receipt.sourceAppId().equals(context.sourceAppId())
                        && receipt.asyncJobId().equals(context.jobId()) && receipt.jobAttempt() == context.attempt()
                        && receipt.invocationCode().equals(context.invocationCode())
                        && receipt.executionTarget() == FileParseExecutionTarget.MANAGED_FUNCTION
                        && receipt.completedAt() != null && receipt.stageOutput() != null
                        && (receipt.status() == FileParseStageReceiptStatus.SUCCEEDED
                            || receipt.status() == FileParseStageReceiptStatus.WAITING_CONFIRMATION
                            || receipt.status() == FileParseStageReceiptStatus.CANCELLED))
                .flatMap(FileParseStageOutputService::verifiedCallbackDigest);
    }

    public AsyncJobWritebackDecision complete(
            AsyncJob job,
            AsyncJobWritebackCommand command,
            StageCompletion completion
    ) {
        Objects.requireNonNull(job, "job must not be null");
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(completion, "completion must not be null");
        return transactions.join(() -> completeInTransaction(job, command, completion, null, null));
    }

    /** The AsyncJob writeback owns the parent and receipt locks until preflight returns. */
    public ArtifactPreparation prepareArtifacts(AsyncJob job, AsyncJobWritebackCommand command, StageCompletion completion,
            AsyncJobResultWritebackProcessor.Preflight authority) {
        Objects.requireNonNull(authority, "Authenticated FileParse writeback preflight required").requirePreparing(job, command);
        var receipt = lockReceipt(command);
        requireReceiptMatches(job, command, completion, receipt);
        var callback = FileParseRemoteCallbackOwner.capture(command.context(), receipt);
        requireCurrentCallback(callback, job, receipt);
        validateCompletionArtifacts(receipt, completion);
        if (artifactFinalizer == null || completion.completedArtifacts().isEmpty())
            throw new IllegalStateException("file parse remote artifact verification is unavailable");
        var proofs = completion.completedArtifacts().stream().map(artifact ->
                new FileParseRemoteCallbackStorageProof(authority, callback, artifact, FileParseRemoteCallbackOwner.requireSlot(receipt, artifact)))
                .toList();
        return new ArtifactPreparation(authority, callback, proofs);
    }

    public VerifiedArtifacts verifyArtifacts(ArtifactPreparation preparation) {
        return new VerifiedArtifacts(preparation, preparation.proofs.stream().map(artifactFinalizer::verifyArtifact).toList());
    }

    public AsyncJobWritebackDecision completeVerified(AsyncJob job, AsyncJobWritebackCommand command,
            StageCompletion completion, VerifiedArtifacts verified, AsyncJobResultWritebackProcessor.Commit authority) {
        Objects.requireNonNull(verified, "Verified FileParse artifacts required");
        Objects.requireNonNull(authority, "Authenticated FileParse writeback commit required")
                .requirePublishing(verified.preparation.authority, job, command);
        // Writeback already holds the receipt lock while naming its evidence step.
        return transactions.join(() -> completeInTransaction(job, command, completion, verified, authority));
    }

    private AsyncJobWritebackDecision completeInTransaction(
            AsyncJob job,
            AsyncJobWritebackCommand command,
            StageCompletion completion,
            VerifiedArtifacts verified,
            AsyncJobResultWritebackProcessor.Commit authority
    ) {
        var receipt = lockReceipt(command);
        requireReceiptMatches(job, command, completion, receipt);
        if (verified == null) {
            requireCurrentGeneration(receipt);
        } else {
            var callback = verified.preparation.callback;
            if (!command.context().equals(callback.context())) throw new IllegalStateException("FileParse verification owner changed");
            requireCurrentCallback(callback, job, receipt);
        }
        StageCompletion safeCompletion = FileParseRemoteStageErrorSanitizer.sanitizeFailedCompletion(completion);
        if (isNonFailureOutcome(safeCompletion.status())) {
            return markCompleted(receipt, safeCompletion, command, verified, authority);
        }
        markFailed(receipt, safeCompletion, command.receivedAt());
        return new AsyncJobWritebackDecision(
                safeCompletion.safeError().retryable()
                        ? AsyncJobResult.failure(safeCompletion.safeError().message())
                        : AsyncJobResult.permanentFailure(
                        safeCompletion.safeError().message(),
                        Map.of("errorCode", safeCompletion.safeError().code())
                ),
                failureEvidence(receipt, safeCompletion)
        );
    }

    private FileParseStageReceiptSnapshot lockReceipt(AsyncJobWritebackCommand command) {
        return receiptRepository.findByInvocationCodeForUpdate(command.context().tenantId(), command.context().invocationCode())
                .orElseThrow(() -> new IllegalStateException("file parse stage receipt is unavailable"));
    }

    private void requireCurrentCallback(FileParseRemoteCallbackStorageProof.Callback callback, AsyncJob job,
            FileParseStageReceiptSnapshot receipt) {
        var context = callback.context();
        var request = requestRepository.tryFindSnapshotByIdForUpdate(context.tenantId(), context.sourceAppId(), callback.requestId())
                .orElseThrow(() -> new IllegalStateException("file parse callback request is unavailable"));
        FileParseRemoteCallbackOwner.requireCurrent(callback, job, receipt, request, clock.instant());
    }

    private static FileParseCheckpointType validateCompletionArtifacts(FileParseStageReceiptSnapshot receipt, StageCompletion completion) {
        var requestedType = completion.status() == FileParseStageOutcome.WAITING_CONFIRMATION
                ? checkpointType(receipt, completion) : null;
        FileParseStageCompletionArtifacts.requirePreparedOutputUploadsMatch(receipt.outputArtifactRefs(),
                completion.completedArtifacts(), completion.status() == FileParseStageOutcome.SUCCEEDED);
        if (!completion.completedArtifacts().isEmpty()
                && !FileParseStageCompletionArtifacts.aggregateOutputDigest(completion.completedArtifacts()).equals(completion.outputDigest()))
            throw new IllegalStateException("file parse stage output digest does not match completed artifacts");
        return requestedType;
    }

    private List<FileParseRemoteArtifactFinalizer.FinalizedRemoteArtifact> adoptArtifacts(
            FileParseStageReceiptSnapshot receipt, StageCompletion completion, VerifiedArtifacts verified,
            AsyncJobResultWritebackProcessor.Commit authority) {
        if (completion.completedArtifacts().isEmpty()) return List.of();
        if (verified == null || !verified.preparation.proofs.stream().map(FileParseRemoteCallbackStorageProof::artifact)
                .toList().equals(completion.completedArtifacts())) {
            throw new IllegalStateException("file parse remote artifacts require current versioned verification");
        }
        for (var proof : verified.preparation.proofs) {
            if (!proof.slot().equals(FileParseRemoteCallbackOwner.requireSlot(receipt, proof.artifact())))
                throw new IllegalStateException("file parse callback output slot changed after verification");
        }
        var artifacts = new ArrayList<FileParseRemoteArtifactFinalizer.FinalizedRemoteArtifact>();
        for (int index = 0; index < verified.observations.size(); index++) {
            var proof = verified.preparation.proofs.get(index);
            artifacts.add(artifactFinalizer.finalizeVerifiedArtifact(proof.artifact(), verified.observations.get(index),
                    new FileParseRemoteCallbackOwner.Publication(proof, authority)));
        }
        return List.copyOf(artifacts);
    }

    public static final class ArtifactPreparation {
        private final AsyncJobResultWritebackProcessor.Preflight authority;
        private final FileParseRemoteCallbackStorageProof.Callback callback;
        private final List<FileParseRemoteCallbackStorageProof> proofs;

        private ArtifactPreparation(AsyncJobResultWritebackProcessor.Preflight authority,
                FileParseRemoteCallbackStorageProof.Callback callback, List<FileParseRemoteCallbackStorageProof> proofs) {
            this.authority = authority;
            this.callback = callback;
            this.proofs = List.copyOf(proofs);
        }
    }

    public static final class VerifiedArtifacts {
        private final ArtifactPreparation preparation;
        private final List<VerifiedInternalArtifactUpload> observations;

        private VerifiedArtifacts(ArtifactPreparation preparation, List<VerifiedInternalArtifactUpload> observations) {
            this.preparation = preparation;
            this.observations = observations;
        }
    }

    private AsyncJobWritebackDecision markCompleted(
            FileParseStageReceiptSnapshot receipt,
            StageCompletion completion,
            AsyncJobWritebackCommand command,
            VerifiedArtifacts verified,
            AsyncJobResultWritebackProcessor.Commit authority
    ) {
        String receiptDigest = receiptOutputDigest(completion);
        if (receipt.status() == FileParseStageReceiptStatus.SUCCEEDED
                || receipt.status() == FileParseStageReceiptStatus.WAITING_CONFIRMATION) {
            if (!Objects.equals(receipt.outputDigest(), receiptDigest)) {
                throw new IllegalStateException("file parse stage duplicate success callback conflicts");
            }
            return successDecision(receipt, completion, existingCheckpoint(receipt));
        }
        if (receipt.status() != FileParseStageReceiptStatus.WAITING_CALLBACK) {
            throw new IllegalStateException("file parse stage receipt does not accept callback: "
                    + receipt.status());
        }
        FileParseCheckpointType requestedCheckpointType = validateCompletionArtifacts(receipt, completion);
        var finalizedArtifacts = adoptArtifacts(receipt, completion, verified, authority);
        Map<String, Object> outputArtifactRefs = FileParseStageOutputService.finalizedArtifactRefs(finalizedArtifacts);
        Long profileVersionId = requiredProfileVersionId(receipt);
        var stageOutput = stageOutputs.snapshotRemoteCallback(receipt, profileVersionId, completion.safePayload(),
                verified == null ? null : command.writebackDigest());
        stageOutputs.save(
                receipt.tenantId(),
                receipt.sourceAppId(),
                receipt.receiptId(),
                receipt.versionNo(),
                stageOutput
        );
        if (workspaceWriter != null) {
            stageOutputs.registerArtifacts(receipt, outputArtifactRefs, workspaceWriter);
        }
        var safeMetrics = successMetrics(completion);
        Instant completedAt = command.receivedAt();
        FileParseStageReceiptStatus nextStatus = completion.status() == FileParseStageOutcome.WAITING_CONFIRMATION
                ? FileParseStageReceiptStatus.WAITING_CONFIRMATION
                : FileParseStageReceiptStatus.SUCCEEDED;
        Optional<FileParseCheckpoint> checkpoint = Optional.empty();
        if (completion.status() == FileParseStageOutcome.WAITING_CONFIRMATION) {
            checkpoint = Optional.of(openCheckpointAndMarkRequestWaiting(
                    receipt,
                    completion,
                    requestedCheckpointType,
                    outputArtifactRefs,
                    completedAt
            ));
            outputArtifactRefs = withCheckpointRef(outputArtifactRefs, checkpoint.get());
        }
        boolean updated = receiptRepository.transitionWaitingCallback(
                receipt.tenantId(),
                receipt.receiptId(),
                receipt.versionNo(),
                nextStatus,
                receiptDigest,
                outputArtifactRefs,
                safeMetrics,
                null,
                false,
                completedAt
        );
        if (!updated) {
            throw new IllegalStateException("file parse stage receipt completion state changed");
        }
        return successDecision(receipt, completion, checkpoint);
    }

    private void requireCurrentGeneration(FileParseStageReceiptSnapshot receipt) {
        if (requestRepository == null) {
            return;
        }
        FileParseRequest request = requestRepository.findByIdForUpdate(
                        receipt.tenantId(),
                        receipt.sourceAppId(),
                        receipt.requestId()
                )
                .orElseThrow(() -> new IllegalStateException("file parse request is unavailable"));
        if (request.versionNo() != receipt.requestGeneration()
                || request.status() != FileParseRequestStatus.WAITING_CALLBACK) {
            throw new IllegalStateException("file parse callback generation is stale");
        }
    }

    private static Long requiredProfileVersionId(FileParseStageReceiptSnapshot receipt) {
        Object value = receipt.outputSafeContext().get("profileVersionId");
        if (value == null || value.toString().isBlank()) {
            throw new IllegalStateException("file parse stage receipt has no profile version context");
        }
        return Long.parseLong(value.toString());
    }

    private void markFailed(
            FileParseStageReceiptSnapshot receipt,
            StageCompletion completion,
            Instant receivedAt
    ) {
        if (receipt.status() == FileParseStageReceiptStatus.FAILED
                && Objects.equals(receipt.errorCode(), completion.safeError().code())) {
            return;
        }
        Instant completedAt = receivedAt == null ? clock.instant() : receivedAt;
        var safeMetrics = callbackMetrics(completion);
        boolean updated;
        if (receipt.status() == FileParseStageReceiptStatus.DISPATCH_PENDING) {
            updated = receiptRepository.transitionDispatchPending(
                    receipt.tenantId(),
                    receipt.receiptId(),
                    receipt.versionNo(),
                    FileParseStageReceiptStatus.FAILED,
                    completedAt,
                    completion.safeError().code(),
                    completion.safeError().retryable(),
                    safeMetrics
            );
        } else if (receipt.status() == FileParseStageReceiptStatus.WAITING_CALLBACK) {
            updated = receiptRepository.transitionWaitingCallback(
                    receipt.tenantId(),
                    receipt.receiptId(),
                    receipt.versionNo(),
                    FileParseStageReceiptStatus.FAILED,
                    receiptOutputDigest(completion),
                    receipt.outputArtifactRefs(),
                    safeMetrics,
                    completion.safeError().code(),
                    completion.safeError().retryable(),
                    completedAt
            );
        } else {
            throw new IllegalStateException("file parse stage receipt does not accept failure callback: "
                    + receipt.status());
        }
        if (!updated) {
            throw new IllegalStateException("file parse stage receipt completion state changed");
        }
    }

    private static String receiptOutputDigest(StageCompletion completion) {
        String digest = completion.outputDigest();
        // The completion envelope validates the algorithm prefix. Receipt columns store the hex digest.
        return digest == null ? null : digest.substring("sha256:".length());
    }

    private static Map<String, Object> callbackMetrics(StageCompletion completion) {
        var metrics = new LinkedHashMap<>(completion.safeMetrics());
        metrics.remove(FileParseStageOutputService.VERIFIED_CALLBACK_DIGEST);
        return metrics;
    }

    private static Map<String, Object> successMetrics(StageCompletion completion) {
        var safeMetrics = callbackMetrics(completion);
        safeMetrics.put("artifactCount", completion.completedArtifacts().size());
        if (completion.status() != FileParseStageOutcome.SUCCEEDED) {
            safeMetrics.put("stageOutcome", completion.status().name());
        }
        return Map.copyOf(safeMetrics);
    }

    private FileParseCheckpoint openCheckpointAndMarkRequestWaiting(
            FileParseStageReceiptSnapshot receipt,
            StageCompletion completion,
            FileParseCheckpointType checkpointType,
            Map<String, Object> outputArtifactRefs,
            Instant now
    ) {
        requireCheckpointDependencies();
        FileParseRequest request = requestRepository.findByIdForUpdate(
                        receipt.tenantId(),
                        receipt.sourceAppId(),
                        receipt.requestId()
                )
                .orElseThrow(() -> new IllegalStateException("file parse request is unavailable"));
        if (request.status() != FileParseRequestStatus.WAITING_CALLBACK) {
            throw new IllegalStateException("file parse request cannot wait confirmation from status: "
                    + request.status());
        }
        Long checkpointId = requireGeneratedId();
        FileParseCheckpoint checkpoint = new FileParseCheckpoint(
                checkpointId,
                receipt.tenantId(),
                receipt.sourceAppId(),
                receipt.requestId(),
                receipt.asyncJobId(),
                receipt.stageCode(),
                receipt.stageOrder(),
                receipt.stageAttempt(),
                checkpointType,
                FileParseCheckpointState.OPEN,
                checkpointPayload(completion, outputArtifactRefs),
                checkpointSummary(receipt, completion, checkpointType),
                0L,
                receipt.callbackDeadline(),
                "SYSTEM",
                null,
                "managed-function:" + receipt.invocationCode(),
                now,
                null,
                null,
                null,
                null
        );
        checkpointRepository.save(checkpoint);
        if (!requestRepository.compareAndSetState(
                receipt.tenantId(),
                receipt.sourceAppId(),
                receipt.requestId(),
                request.versionNo(),
                FileParseRequestStatus.WAITING_CONFIRMATION,
                receipt.stageCode(),
                checkpoint.checkpointId(),
                now
        )) {
            throw new IllegalStateException("file parse request status changed before waiting confirmation");
        }
        return checkpoint;
    }

    private void requireCheckpointDependencies() {
        if (requestRepository == null || checkpointRepository == null || idSupplier == null) {
            throw new IllegalStateException("file parse checkpoint dependencies are unavailable");
        }
    }

    private Optional<FileParseCheckpoint> existingCheckpoint(FileParseStageReceiptSnapshot receipt) {
        if (checkpointRepository == null) {
            return Optional.empty();
        }
        return checkpointRepository.findOpen(receipt.tenantId(), receipt.sourceAppId(), receipt.requestId());
    }

    private Long requireGeneratedId() {
        Long value = idSupplier.get();
        if (value == null || value < 1) {
            throw new IllegalStateException("checkpointId supplier returned invalid value");
        }
        return value;
    }

    private JsonNode checkpointPayload(
            StageCompletion completion,
            Map<String, Object> outputArtifactRefs
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", completion.status().name());
        payload.put("safePayload", completion.safePayload());
        payload.put("safeMetrics", completion.safeMetrics());
        payload.put("completedArtifacts", completedArtifactRefs(completion));
        payload.put("outputArtifactRefs", outputArtifactRefs);
        payload.put("outputDigest", completion.outputDigest());
        return objectMapper.valueToTree(payload);
    }

    private static List<Map<String, Object>> completedArtifactRefs(StageCompletion completion) {
        List<Map<String, Object>> refs = new ArrayList<>();
        completion.completedArtifacts().forEach(artifact -> refs.add(Map.of(
                "fileCode", artifact.fileCode(),
                "artifactRole", artifact.artifactRole(),
                "contentType", artifact.contentType(),
                "sizeBytes", artifact.sizeBytes(),
                "checksumSha256", artifact.checksumSha256()
        )));
        return List.copyOf(refs);
    }

    private static Map<String, Object> checkpointSummary(
            FileParseStageReceiptSnapshot receipt,
            StageCompletion completion,
            FileParseCheckpointType checkpointType
    ) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("requestId", receipt.requestId().toString());
        summary.put("asyncJobId", receipt.asyncJobId().toString());
        summary.put("stageCode", receipt.stageCode().name());
        summary.put("stageAttempt", receipt.stageAttempt());
        summary.put("invocationCode", receipt.invocationCode());
        summary.put("checkpointType", checkpointType.name());
        summary.put("artifactCount", completion.completedArtifacts().size());
        checkpointRejectionStatus(receipt).ifPresent(status ->
                summary.put("checkpointRejectionStatus", status.name()));
        return Map.copyOf(summary);
    }

    private static FileParseCheckpointType checkpointType(
            FileParseStageReceiptSnapshot receipt,
            StageCompletion completion
    ) {
        Set<FileParseCheckpointType> allowedTypes = allowedCheckpointTypes(receipt);
        if (allowedTypes.isEmpty()) {
            throw new IllegalStateException("file parse checkpoint type is not allowed without receipt policy");
        }
        Object value = completion.safePayload().get("checkpointType");
        FileParseCheckpointType requestedType;
        if (value == null || value.toString().isBlank()) {
            requestedType = FileParseCheckpointType.MANUAL_CONTINUE;
        } else {
            requestedType = FileParseCheckpointType.valueOf(value.toString());
        }
        if (!allowedTypes.contains(requestedType)) {
            throw new IllegalStateException("checkpoint type " + requestedType + " is not allowed");
        }
        return requestedType;
    }

    private static Set<FileParseCheckpointType> allowedCheckpointTypes(FileParseStageReceiptSnapshot receipt) {
        Map<String, Object> safeParameters = optionalObject(receipt.safeMetrics().get("safeParameters"));
        Object value = safeParameters.get("checkpointTypes");
        if (value == null) {
            return Set.of();
        }
        if (!(value instanceof Iterable<?> iterable)) {
            throw new IllegalStateException("checkpointTypes must be a collection");
        }
        java.util.LinkedHashSet<FileParseCheckpointType> types = new java.util.LinkedHashSet<>();
        for (Object item : iterable) {
            if (item == null || item.toString().isBlank()) {
                throw new IllegalStateException("checkpointTypes contains blank item");
            }
            types.add(FileParseCheckpointType.valueOf(item.toString()));
        }
        return Set.copyOf(types);
    }

    private static Optional<FileParseRequestStatus> checkpointRejectionStatus(FileParseStageReceiptSnapshot receipt) {
        Map<String, Object> safeParameters = optionalObject(receipt.safeMetrics().get("safeParameters"));
        Object value = safeParameters.get("checkpointRejectionStatus");
        if (value == null) {
            return Optional.empty();
        }
        String text = value.toString();
        if (FileParseRequestStatus.CANCELLED.name().equals(text)) {
            return Optional.of(FileParseRequestStatus.CANCELLED);
        }
        if (FileParseRequestStatus.FAILED.name().equals(text)) {
            return Optional.of(FileParseRequestStatus.FAILED);
        }
        throw new IllegalStateException("checkpointRejectionStatus must be CANCELLED or FAILED");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> optionalObject(Object value) {
        if (value == null) {
            return Map.of();
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalStateException("safeParameters must be an object");
        }
        return Map.copyOf((Map<String, Object>) map);
    }

    private static Map<String, Object> withCheckpointRef(
            Map<String, Object> outputArtifactRefs,
            FileParseCheckpoint checkpoint
    ) {
        Map<String, Object> refs = new LinkedHashMap<>(outputArtifactRefs);
        refs.put("checkpointId", checkpoint.checkpointId().toString());
        refs.put("checkpointType", checkpoint.checkpointType().name());
        return Map.copyOf(refs);
    }

    private static AsyncJobWritebackDecision successDecision(
            FileParseStageReceiptSnapshot receipt,
            StageCompletion completion,
            Optional<FileParseCheckpoint> checkpoint
    ) {
        Map<String, Object> resultPayload = new LinkedHashMap<>();
        resultPayload.put("requestId", completion.requestId().toString());
        resultPayload.put("stageCode", completion.stageCode().name());
        resultPayload.put("stageAttempt", completion.stageAttempt());
        resultPayload.put("status", completion.status().name());
        resultPayload.put("outputDigest", completion.outputDigest());
        resultPayload.put("artifactCount", completion.completedArtifacts().size());
        checkpoint.ifPresent(value -> {
            resultPayload.put("checkpointId", value.checkpointId().toString());
            resultPayload.put("checkpointType", value.checkpointType().name());
        });
        AsyncJobResult jobResult = completion.status() == FileParseStageOutcome.WAITING_CONFIRMATION
                ? AsyncJobResult.waitingForInput("waiting for file parse confirmation", Map.copyOf(resultPayload))
                : AsyncJobResult.continueExecution(Map.copyOf(resultPayload));
        return new AsyncJobWritebackDecision(
                jobResult,
                successEvidence(receipt, completion, checkpoint)
        );
    }

    private static Map<String, Object> successEvidence(
            FileParseStageReceiptSnapshot receipt,
            StageCompletion completion,
            Optional<FileParseCheckpoint> checkpoint
    ) {
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("receiptId", receipt.receiptId().toString());
        evidence.put("invocationCode", receipt.invocationCode());
        evidence.put("stageCode", receipt.stageCode().name());
        evidence.put("stageAttempt", receipt.stageAttempt());
        evidence.put("status", completion.status().name());
        evidence.put("outputDigest", completion.outputDigest());
        evidence.put("artifactCount", completion.completedArtifacts().size());
        checkpoint.ifPresent(value -> {
            evidence.put("checkpointId", value.checkpointId().toString());
            evidence.put("checkpointType", value.checkpointType().name());
        });
        return Map.copyOf(evidence);
    }

    private static void requireReceiptMatches(
            AsyncJob job,
            AsyncJobWritebackCommand command,
            StageCompletion completion,
            FileParseStageReceiptSnapshot receipt
    ) {
        if (!receipt.tenantId().equals(job.tenantId())
                || !receipt.sourceAppId().equals(job.sourceAppId())
                || !receipt.asyncJobId().equals(job.jobId())
                || receipt.jobAttempt() != job.attempts()
                || !receipt.requestId().equals(completion.requestId())
                || receipt.stageCode() != completion.stageCode()
                || receipt.stageAttempt() != completion.stageAttempt()
                || !receipt.invocationCode().equals(completion.invocationCode())
                || !receipt.invocationCode().equals(command.context().invocationCode())
                || !receipt.tenantId().equals(command.context().tenantId())
                || !receipt.sourceAppId().equals(command.context().sourceAppId())
                || !receipt.asyncJobId().equals(command.context().jobId())
                || receipt.jobAttempt() != command.context().attempt()) {
            throw new IllegalStateException("file parse stage callback does not match receipt");
        }
    }

    private static Map<String, Object> failureEvidence(
            FileParseStageReceiptSnapshot receipt,
            StageCompletion completion
    ) {
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("receiptId", receipt.receiptId().toString());
        evidence.put("invocationCode", receipt.invocationCode());
        evidence.put("stageCode", receipt.stageCode().name());
        evidence.put("stageAttempt", receipt.stageAttempt());
        evidence.put("status", completion.status().name());
        evidence.put("errorCode", completion.safeError().code());
        evidence.put("retryable", completion.safeError().retryable());
        return Map.copyOf(evidence);
    }

    private static String lowerStage(FileParseStageCode stageCode) {
        return stageCode.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    private static boolean isNonFailureOutcome(FileParseStageOutcome outcome) {
        return outcome == FileParseStageOutcome.SUCCEEDED
                || outcome == FileParseStageOutcome.PARTIALLY_SUCCEEDED
                || outcome == FileParseStageOutcome.WAITING_CONFIRMATION
                || outcome == FileParseStageOutcome.SKIPPED;
    }
}
