package io.saasforge.fileparsing.application.pipeline;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPreparation;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseSummaryProjection;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.request.FileParseRequest;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseStorageProof;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPlan;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPolicyRegistry;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FixedTargetFileParseExecutionPolicy;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseOutputValidationException;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.core.workspace.FileParseIssueSeverity;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseCandidateDigest;
import io.saasforge.fileparsing.port.FileParseCandidateDigestContext;
import io.saasforge.fileparsing.port.FileParseMetrics;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseResultRepository;
import io.saasforge.fileparsing.port.FileParseCompletionPublisher;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.port.FileParseResultSnapshot;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import io.saasforge.fileparsing.port.ManagedFunctionStageExecutionContext;
import io.saasforge.fileparsing.port.ManagedFunctionStageExecutorPort;
import io.saasforge.fileparsing.port.ResolveFileParseInputArtifactCommand;
import io.saasforge.fileparsing.port.ResolvedFileParseInputArtifact;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;

public class FileParsePipelineOrchestrator {

    private static final String QUALITY_SCORE_PAYLOAD_KEY = "qualityScore";
    private static final String SCHEMA_VERSION_PAYLOAD_KEY = "schemaVersion";
    private static final Pattern SAFE_ERROR_CODE_PATTERN = Pattern.compile("[A-Z][A-Z0-9_]{2,127}");

    private final FileParseBusinessHandlerRegistry businessHandlers;
    private final FileParseProfileRepository profileRepository;
    private final FileParseRequestRepository requestRepository;
    private final FileParseStageReceiptRepository receiptRepository;
    private final FileParseResultRepository resultRepository;
    private final FileParseArtifactPort artifactPort;
    private final FileParseProcessorRegistry processorRegistry;
    private final FileParseExecutionPolicyRegistry executionPolicyRegistry;
    private final Optional<ManagedFunctionStageExecutorPort> managedFunctionExecutor;
    private final FileParseCandidateDigest candidateDigest;
    private final Supplier<Long> idSupplier;
    private Supplier<AsyncJobControlService> routeWaitControl = () -> null;
    private final Clock clock;
    private final ObjectMapper objectMapper;
    private final FileParseMetrics metrics;
    private final FileParseStageWorkspaceLoader workspaceLoader;
    private final FileParseStageWorkspaceWriter workspaceWriter;
    private final FileParseStageOutputService stageOutputs;
    private FileParseCompletionPublisher completionPublisher = fact -> {
        throw new IllegalStateException("file parse completion publisher is unavailable");
    };

    public FileParsePipelineOrchestrator withCompletionPublisher(FileParseCompletionPublisher publisher) {
        this.completionPublisher = Objects.requireNonNull(publisher);
        return this;
    }

    private FileParseStageTransactions transactions = new FileParseStageTransactions();

    public FileParsePipelineOrchestrator withTransactions(FileParseStageTransactions transactions) {
        this.transactions = Objects.requireNonNull(transactions);
        return this;
    }

    public FileParsePipelineOrchestrator(
            FileParseProfileRepository profileRepository,
            FileParseRequestRepository requestRepository,
            FileParseStageReceiptRepository receiptRepository,
            FileParseResultRepository resultRepository,
            FileParseArtifactPort artifactPort,
            FileParseProcessorRegistry processorRegistry,
            FileParsePayloadJsonCodec payloadJson,
            FileParseCandidateDigest candidateDigest,
            Supplier<Long> idSupplier,
            Clock clock,
            ObjectMapper objectMapper
    ) {
        this(
                profileRepository,
                requestRepository,
                receiptRepository,
                resultRepository,
                artifactPort,
                processorRegistry,
                defaultExecutionPolicyRegistry(),
                Optional.empty(),
                null,
                null,
                payloadJson,
                candidateDigest,
                idSupplier,
                clock,
                objectMapper,
                FileParseMetrics.noop()
        );
    }

    public FileParsePipelineOrchestrator(
            FileParseProfileRepository profileRepository,
            FileParseRequestRepository requestRepository,
            FileParseStageReceiptRepository receiptRepository,
            FileParseResultRepository resultRepository,
            FileParseArtifactPort artifactPort,
            FileParseProcessorRegistry processorRegistry,
            FileParsePayloadJsonCodec payloadJson,
            FileParseCandidateDigest candidateDigest,
            Supplier<Long> idSupplier,
            Clock clock,
            ObjectMapper objectMapper,
            FileParseMetrics metrics
    ) {
        this(
                profileRepository,
                requestRepository,
                receiptRepository,
                resultRepository,
                artifactPort,
                processorRegistry,
                defaultExecutionPolicyRegistry(),
                Optional.empty(),
                null,
                null,
                payloadJson,
                candidateDigest,
                idSupplier,
                clock,
                objectMapper,
                metrics
        );
    }

    public FileParsePipelineOrchestrator(
            FileParseProfileRepository profileRepository,
            FileParseRequestRepository requestRepository,
            FileParseStageReceiptRepository receiptRepository,
            FileParseResultRepository resultRepository,
            FileParseArtifactPort artifactPort,
            FileParseProcessorRegistry processorRegistry,
            FileParseExecutionPolicyRegistry executionPolicyRegistry,
            Optional<ManagedFunctionStageExecutorPort> managedFunctionExecutor,
            FileParseStageWorkspaceLoader workspaceLoader,
            FileParseStageWorkspaceWriter workspaceWriter,
            FileParsePayloadJsonCodec payloadJson,
            FileParseCandidateDigest candidateDigest,
            Supplier<Long> idSupplier,
            Clock clock,
            ObjectMapper objectMapper,
            FileParseMetrics metrics
    ) {
        this(
                profileRepository,
                requestRepository,
                receiptRepository,
                resultRepository,
                artifactPort,
                processorRegistry,
                executionPolicyRegistry,
                managedFunctionExecutor,
                workspaceLoader,
                workspaceWriter,
                payloadJson,
                candidateDigest,
                idSupplier,
                clock,
                objectMapper,
                metrics,
                new FileParseBusinessHandlerRegistry(List.of())
        );
    }

    public FileParsePipelineOrchestrator(
            FileParseProfileRepository profileRepository,
            FileParseRequestRepository requestRepository,
            FileParseStageReceiptRepository receiptRepository,
            FileParseResultRepository resultRepository,
            FileParseArtifactPort artifactPort,
            FileParseProcessorRegistry processorRegistry,
            FileParseExecutionPolicyRegistry executionPolicyRegistry,
            Optional<ManagedFunctionStageExecutorPort> managedFunctionExecutor,
            FileParseStageWorkspaceLoader workspaceLoader,
            FileParseStageWorkspaceWriter workspaceWriter,
            FileParsePayloadJsonCodec payloadJson,
            FileParseCandidateDigest candidateDigest,
            Supplier<Long> idSupplier,
            Clock clock,
            ObjectMapper objectMapper,
            FileParseMetrics metrics,
            FileParseBusinessHandlerRegistry businessHandlers
    ) {
        this.businessHandlers = Objects.requireNonNull(businessHandlers, "businessHandlers must not be null");
        this.profileRepository = Objects.requireNonNull(profileRepository, "profileRepository must not be null");
        this.requestRepository = Objects.requireNonNull(requestRepository, "requestRepository must not be null");
        this.receiptRepository = Objects.requireNonNull(receiptRepository, "receiptRepository must not be null");
        this.resultRepository = Objects.requireNonNull(resultRepository, "resultRepository must not be null");
        this.artifactPort = Objects.requireNonNull(artifactPort, "artifactPort must not be null");
        this.processorRegistry = Objects.requireNonNull(processorRegistry, "processorRegistry must not be null");
        this.executionPolicyRegistry = Objects.requireNonNull(
                executionPolicyRegistry,
                "executionPolicyRegistry must not be null"
        );
        this.managedFunctionExecutor = managedFunctionExecutor == null ? Optional.empty() : managedFunctionExecutor;
        this.workspaceLoader = workspaceLoader;
        this.workspaceWriter = workspaceWriter;
        this.candidateDigest = Objects.requireNonNull(candidateDigest, "candidateDigest must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
        this.stageOutputs = new FileParseStageOutputService(receiptRepository, payloadJson, objectMapper);
    }

    public FileParsePipelineOrchestrator(
            FileParseProfileRepository profileRepository,
            FileParseRequestRepository requestRepository,
            FileParseStageReceiptRepository receiptRepository,
            FileParseResultRepository resultRepository,
            FileParseArtifactPort artifactPort,
            FileParseProcessorRegistry processorRegistry,
            FileParseExecutionPolicyRegistry executionPolicyRegistry,
            Optional<ManagedFunctionStageExecutorPort> managedFunctionExecutor,
            FileParsePayloadJsonCodec payloadJson,
            FileParseCandidateDigest candidateDigest,
            Supplier<Long> idSupplier,
            Clock clock,
            ObjectMapper objectMapper,
            FileParseMetrics metrics
    ) {
        this(
                profileRepository,
                requestRepository,
                receiptRepository,
                resultRepository,
                artifactPort,
                processorRegistry,
                executionPolicyRegistry,
                managedFunctionExecutor,
                null,
                null,
                payloadJson,
                candidateDigest,
                idSupplier,
                clock,
                objectMapper,
                metrics
        );
    }

    public FileParsePipelineOrchestrator withRouteWaitControl(Supplier<AsyncJobControlService> control) {
        routeWaitControl = Objects.requireNonNull(control);
        return this;
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public FileParsePipelineResult run(AsyncJob job) {
        Objects.requireNonNull(job, "job must not be null");
        FileParsePipelineJobPayload payload = FileParsePipelineJobPayload.from(job);
        FileParseProfileVersion profileVersion = profileRepository.findVersion(
                        job.sourceAppId(),
                        payload.profileCode(),
                        payload.profileVersionNo()
                )
                .orElseThrow(() -> new IllegalStateException("file parse profile version is unavailable"));
        requireSameProfileVersion(payload, profileVersion);
        FileParseRequest request = requestRepository.findById(
                        job.tenantId(),
                        job.sourceAppId(),
                        payload.requestId()
                )
                .orElseThrow(() -> new IllegalStateException("file parse request is unavailable"));
        if (request.status() == FileParseRequestStatus.CANDIDATE_READY
                || request.status() == FileParseRequestStatus.PARTIALLY_READY) {
            return existingResult(job, payload, request.status());
        }
        if (request.status() == FileParseRequestStatus.WAITING_CONFIRMATION) {
            throw new IllegalStateException("file parse request cannot run while WAITING_CONFIRMATION checkpoint is active");
        }
        if (!isRunnableEntryStatus(request)) {
            throw new IllegalStateException("file parse request cannot run in status: " + request.status());
        }

        ResolvedFileParseInputArtifact inputArtifact = resolveInputArtifact(job, payload, profileVersion.inputPolicy(), request);
        Map<String, Object> accumulatedPayload = initialPayload(job, payload, profileVersion, inputArtifact);
        Map<String, Object> inputArtifactRefs = safeInputArtifactRefs(inputArtifact);
        int issueCount = 0;
        String currentInputDigest = payload.inputDigest();
        int stageOrder = 0;
        int completedStageCount = 0;
        ContinuationState continuation = continuationState(job, payload, request, profileVersion);
        for (FileParseStageReceiptSnapshot receipt : continuation.receipts()) {
            accumulatedPayload = stageOutputs.restore(receipt, accumulatedPayload, artifactPort);
        }
        int resumeAfterStageOrder = continuation.completedStageOrder();
        currentInputDigest = continuation.nextInputDigest();
        for (FileParseProfileDefinition.StageDefinition stage : profileVersion.stageConfig()) {
            stageOrder++;
            if (stage.skipped() || stageOrder <= resumeAfterStageOrder) {
                continue;
            }
            ExecutedStage executedStage = executeStage(
                    job,
                    payload,
                    stage,
                    stageOrder,
                    currentInputDigest,
                    accumulatedPayload,
                    request,
                    inputArtifactRefs
            );
            request = executedStage.request();
            try {
                FileParseProcessorResult stageResult = executedStage.result();
                String stageErrorCode = stageFailureCode(stageResult);
                boolean stageRetryable = stageFailureRetryable(stageResult);
                Map<String, Object> remoteRefs = outputArtifactRefs(stageResult.safePayload());
                Map<String, Object> mergedOutput = stageOutputs.hydrate(
                        stage.stageCode(), job.tenantId(), job.sourceAppId(), payload.requestId(),
                        stageOutputs.merge(accumulatedPayload, stageResult.safePayload()), remoteRefs, artifactPort);
                String outputDigest = outputDigest(stage.stageCode(), stageResult.safePayload());
                FileParseRequest claimedRequest = request;
                int completedOrder = stageOrder;
                int previousCompletedStages = completedStageCount;
                String inputDigest = currentInputDigest;
                var stageOutput = stageOutputs.snapshot(
                        job.tenantId(),
                        job.sourceAppId(),
                        payload.requestId(),
                        executedStage.receiptId(),
                        payload.profileVersionId(),
                        stage.stageCode(),
                        claimedRequest.versionNo(),
                        executedStage.stageAttempt(),
                        mergedOutput
                );
                transactions.execute(() -> {
                    requireCurrentGeneration(job, payload, claimedRequest);
                    if (workspaceWriter != null) {
                        stageOutputs.registerArtifacts(job.tenantId(), job.sourceAppId(), payload.requestId(),
                                executedStage.receiptId(), stage.stageCode(), remoteRefs, workspaceWriter);
                    }
                    if(executedStage.flowOpen()) {
                        var current=receiptRepository.findById(job.tenantId(),job.sourceAppId(),executedStage.receiptId()).orElseThrow();
                        if(current.versionNo()!=executedStage.receiptVersion())throw new IllegalStateException("FLOW_RECEIPT_STALE");
                        receiptRepository.saveFlowStageOutput(new io.saasforge.fileparsing.port.FileParseFlowReceiptFence(current,Math.max(1,job.attempts())),stageOutput,clock.instant());
                    } else stageOutputs.save(job.tenantId(), job.sourceAppId(), executedStage.receiptId(), executedStage.receiptVersion(), stageOutput);
                    saveStageReceipt(
                            executedStage.receiptId(),
                            job,
                            payload,
                            stage,
                            completedOrder,
                            inputDigest,
                            outputDigest,
                            inputArtifactRefs,
                            safeReceiptMetrics(stageResult.safePayload(), stageResult.outcome()),
                            safeReceiptArtifacts(stage.stageCode(), outputDigest, stageResult),
                            receiptStatus(stageResult.outcome()),
                            executedStage.target(),
                            stageErrorCode,
                            stageRetryable,
                            executedStage.receiptVersion(),
                            executedStage.flowOpen()
                    );
                    if (stageResult.outcome() == FileParseStageOutcome.WAITING_CONFIRMATION) {
                        Long checkpointId = stageResult.checkpointId().orElseThrow();
                        markWaitingConfirmation(job, payload, claimedRequest, checkpointId);
                        if (stage.stageCode() == FileParseStageCode.ROUTE && "document.route".equals(stage.processorCode())
                                && stage.safeParameters().containsKey("providerCode")) {
                            var control = routeWaitControl.get();
                            if (control == null) {
                                throw new IllegalStateException("document routing requires transactional input wait control");
                            }
                            control.awaitRunningInput(job, job.attempts(), AsyncJobResult.waitingForInput(
                                    "waiting for file parse confirmation",
                                    waitingSummary(payload.requestId(), checkpointId, previousCompletedStages)));
                        }
                    }
                    return null;
                });
                issueCount += stageResult.issues().size();
                if (stageResult.outcome() == FileParseStageOutcome.WAITING_CONFIRMATION) {
                    Long checkpointId = stageResult.checkpointId().orElseThrow(() ->
                            new IllegalStateException("waiting confirmation stage must create a checkpoint"));
                    return FileParsePipelineResult.waitingForConfirmation(
                            payload.requestId(),
                            checkpointId,
                            completedStageCount,
                            waitingSummary(payload.requestId(), checkpointId, completedStageCount)
                    );
                }
                if (stageResult.outcome() != FileParseStageOutcome.SUCCEEDED
                        && stageResult.outcome() != FileParseStageOutcome.PARTIALLY_SUCCEEDED
                        && stageResult.outcome() != FileParseStageOutcome.SKIPPED) {
                    throw new FileParseStageFailedException(
                            "file parse stage failed: " + stage.stageCode() + ": " + stageErrorCode,
                            stageRetryable
                    );
                }
                accumulatedPayload = new LinkedHashMap<>(mergedOutput);
                currentInputDigest = outputDigest;
                completedStageCount++;
            } catch (RuntimeException exception) {
                persistStageFailure(job, executedStage.receiptId(),executedStage.receiptVersion(),executedStage.flowOpen(),safeStageErrorCode(exception), exception);
                throw exception;
            }
        }

        FileParseRequest finalRequest = request;
        Map<String, Object> finalPayload = accumulatedPayload;
        int finalIssueCount = issueCount;
        int finalCompletedStageCount = completedStageCount;
        return transactions.execute(() -> {
            requireCurrentGeneration(job, payload, finalRequest);
            FileParsePipelineResult result = saveCandidate(
                    job,
                    payload,
                    profileVersion,
                    finalRequest,
                    finalPayload,
                    finalIssueCount
            );
            FileParseRequestStatus requestStatus = markCandidateReady(job, payload, finalRequest);
            FileParseStageWorkspace finalWorkspace = loadWorkspace(job, payload);
            for (FileParseCandidateItem item : finalWorkspace.candidateItems()) {
                if (item.state() != FileParseCandidateItemState.READY) {
                    continue;
                }
                completionPublisher.publish(new FileParseCompletionFact(
                        new FileParseExecutionScope(job.tenantId(), job.sourceAppId(), payload.requestId()),
                        FileParseCompletionFact.Kind.CANDIDATE_READY, result.resultId(), item.candidateItemId(), null,
                        item.candidateDigest(), requestStatus.name(), clock.instant(),
                        FileParseRemoteStagePreparationService.executionRef(job.jobId(), Math.max(1, job.attempts())),
                        job.traceId()));
            }
            return new FileParsePipelineResult(
                    result.requestId(),
                    result.resultId(),
                    result.candidateDigest(),
                    result.qualityScore(),
                    result.issueCount(),
                    result.safeSummary(),
                    requestStatus,
                    finalCompletedStageCount,
                    null
            );
        });
    }

    private void requireCurrentGeneration(AsyncJob job, FileParsePipelineJobPayload payload, FileParseRequest claimed) {
        FileParseRequest current = requestRepository.findByIdForUpdate(job.tenantId(), job.sourceAppId(), payload.requestId())
                .orElseThrow(() -> new IllegalStateException("file parse request is unavailable"));
        if (current.versionNo() != claimed.versionNo() || !isRunnableEntryStatus(current)) {
            throw new IllegalStateException("file parse execution generation is stale");
        }
    }

    private ExecutedStage executeStage(
            AsyncJob job,
            FileParsePipelineJobPayload payload,
            FileParseProfileDefinition.StageDefinition stage,
            int stageOrder,
            String currentInputDigest,
            Map<String, Object> accumulatedPayload,
            FileParseRequest request,
            Map<String, Object> inputArtifactRefs
    ) {
        FileParseExecutionPlan plan = resolveExecutionPlan(job, payload, stage, accumulatedPayload);
        FileParseExecutionTarget target = plan.target();
        Map<String, Object> safeParameters = executionSafeParameters(stage, plan);
        FileParseStageProcessor remoteProcessor = null;
        if (target == FileParseExecutionTarget.MANAGED_FUNCTION && asyncInvocationRequested(safeParameters)) {
            remoteProcessor = requireStageProcessor(stage, target);
            throw remoteStageAwaitingCallback(
                    job,
                    payload,
                    stage,
                    stageOrder,
                    currentInputDigest,
                    accumulatedPayload,
                    safeParameters,
                    remoteProcessor.descriptor(),
                    request.versionNo()
            );
        }
        var open=request.status()==FileParseRequestStatus.PROCESSING && request.currentStageCode()==stage.stageCode()
                ?receiptRepository.findOpenFlow(job.tenantId(),job.sourceAppId(),payload.requestId(),job.jobId(),stage.stageCode()):Optional.<io.saasforge.fileparsing.port.FileParseFlowOpenReceipt>empty();
        if(open.isPresent()) {
            var original=open.orElseThrow().receipt();
            if(target!=FileParseExecutionTarget.IN_PROCESS || original.stageOrder()!=stageOrder || !original.processorCode().equals(stage.processorCode())
                    || !original.processorVersion().equals(stage.processorVersion()) || !original.inputDigest().equals(currentInputDigest) || original.requestGeneration()!=request.versionNo())
                throw new IllegalStateException("FLOW_OPEN_RECEIPT_DRIFT");
        }
        Long receiptId=open.map(value -> value.receipt().receiptId()).orElseGet(() -> requireGeneratedId("receiptId"));
        long receiptVersion=open.map(value -> value.receipt().versionNo()).orElse(0L);
        int logicalStageAttempt=open.map(value -> value.receipt().stageAttempt()).orElse(Math.max(1,job.attempts()));
        FileParseRequest claimed=transactions.execute(() -> {
            requireCurrentGeneration(job,payload,request);
            if(open.isPresent()) {
                var current=receiptRepository.findById(job.tenantId(),job.sourceAppId(),receiptId).orElseThrow();
                if(current.versionNo()!=receiptVersion || current.status()!=FileParseStageReceiptStatus.WAITING_NODES && current.status()!=FileParseStageReceiptStatus.PREPARED)
                    throw new IllegalStateException("FLOW_OPEN_RECEIPT_STALE");
                return request;
            }
            FileParseRequest processing=markProcessing(job,payload,request,stage.stageCode());
            prepareStageReceipt(receiptId,job,payload,stage,stageOrder,currentInputDigest,inputArtifactRefs,target,processing.versionNo());return processing;
        });
        Instant startedAt = clock.instant();
        Map<String, Object> stageInputs = stageSafeInputs(
                job,
                stageOrder,
                accumulatedPayload,
                startedAt
        );
        try {
            FileParseStageProcessor processor = remoteProcessor == null ? requireStageProcessor(stage, target) : remoteProcessor;
            FileParseStageWorkspace workspace = loadWorkspace(job, payload);
            FileParseProcessorContext context = new FileParseProcessorContext(
                    job.tenantId(),
                    job.sourceAppId(),
                    payload.requestId(),
                    stage.stageCode(),
                    stageInputs,
                    safeParameters,
                    workspace,
                    workspaceWriter == null ? null : new FencedFileParseWorkspaceWriter(workspaceWriter, transactions,
                            job.tenantId(), job.sourceAppId(), payload.requestId(),
                            () -> requireCurrentGeneration(job, payload, claimed)),
                    receiptId,
                    open.isPresent() ? null : FileParseStorageProof.capture(job, claimed,
                            new FileParseStorageProof.PreparedStage(receiptId, receiptVersion))
            );
            FileParseProcessorResult result = executeStageWithTarget(
                    target,
                    processor,
                    context,
                    job,
                    stage,
                    stageOrder,
                    currentInputDigest,
                    safeParameters
            );
            recordStageMetric(payload.profileCode(), stage, target, result.outcome(), "none", startedAt);
            return new ExecutedStage(result,target,receiptId,claimed,receiptVersion,logicalStageAttempt,open.isPresent());
        } catch (io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowPending pending) {
            Instant now=clock.instant();Instant next=pending.nextRunAt().isAfter(now)?pending.nextRunAt():now.plusSeconds(1);
            if(job.timeoutAt()==null || !next.isBefore(job.timeoutAt())) {
                var expired=new FileParseStageExecutionException("FLOW_DEADLINE_EXCEEDED",false);
                persistStageFailure(job,receiptId,receiptVersion,true,"FLOW_DEADLINE_EXCEEDED",expired);throw new FileParseStageFailedException("FLOW_DEADLINE_EXCEEDED",false);
            }
            transactions.execute(() -> {
                requireCurrentGeneration(job,payload,claimed);var current=receiptRepository.findById(job.tenantId(),job.sourceAppId(),receiptId).orElseThrow();
                if(current.versionNo()!=receiptVersion || !receiptRepository.deferFlowNodes(new io.saasforge.fileparsing.port.FileParseFlowReceiptFence(current,Math.max(1,job.attempts())),pending.flows(),next,pending.reason(),now))
                    throw new IllegalStateException("FLOW_WAIT_NOT_RECORDED");return null;
            });
            var saved=transactions.readSnapshot(() -> receiptRepository.findById(job.tenantId(),job.sourceAppId(),receiptId).orElseThrow());
            if(saved.status()!=FileParseStageReceiptStatus.WAITING_NODES || !next.toString().equals(saved.safeMetrics().get("nextRunAt")))throw new IllegalStateException("FLOW_WAIT_NOT_RECORDED");
            throw new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowPending(next,pending.reason(),pending.flows()).withReceipt(receiptId);
        } catch (io.saasforge.fileparsing.application.scheduling.FileParseResourceWait wait) {
            var normalized = wait.withFutureRetry(clock.instant());
            Instant deadline = Objects.requireNonNull(job.timeoutAt(), "file parse async job deadline is unavailable");
            if (!normalized.nextRunAt().isBefore(deadline)) {
                var expired = new FileParseStageExecutionException("FILE_PARSE_RESOURCE_WAIT_EXPIRED", false);
                persistStageFailure(job, receiptId,receiptVersion,open.isPresent(),"FILE_PARSE_RESOURCE_WAIT_EXPIRED", expired);
                throw new FileParseStageFailedException("FILE_PARSE_RESOURCE_WAIT_EXPIRED", false);
            }
            if (open.isPresent()) {
                var waiting = open.orElseThrow();
                transactions.execute(() -> {
                    requireCurrentGeneration(job, payload, claimed);
                    var current = receiptRepository.findById(job.tenantId(), job.sourceAppId(), receiptId).orElseThrow();
                    if (current.versionNo() != receiptVersion || !receiptRepository.deferFlowNodes(
                            new io.saasforge.fileparsing.port.FileParseFlowReceiptFence(current, Math.max(1, job.attempts())),
                            waiting.flows(), normalized.nextRunAt(), "FLOW_RESOURCE_WAIT", clock.instant()))
                        throw new IllegalStateException("FLOW_WAIT_NOT_RECORDED");
                    return null;
                });
                throw new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowPending(
                        normalized.nextRunAt(), "FLOW_RESOURCE_WAIT", waiting.flows()).withReceipt(receiptId);
            }
            transactions.execute(() -> {
                requireCurrentGeneration(job, payload, claimed);
                if (!receiptRepository.completePrepared(job.tenantId(), job.sourceAppId(), receiptId, 0,
                        FileParseStageReceiptStatus.DEFERRED, null, Map.of(),
                        Map.of("reason", "RESOURCE_WAIT", "nextRunAt", normalized.nextRunAt().toString()),
                        "FILE_PARSE_RESOURCE_WAIT", false, clock.instant())) {
                    throw new IllegalStateException("FILE_PARSE_RESOURCE_WAIT_NOT_RECORDED");
                }
                return null;
            });
            var saved = transactions.readSnapshot(() -> receiptRepository.findById(job.tenantId(), job.sourceAppId(), receiptId).orElseThrow());
            if (saved.status() != FileParseStageReceiptStatus.DEFERRED
                    || !normalized.nextRunAt().toString().equals(saved.safeMetrics().get("nextRunAt"))) {
                throw new IllegalStateException("FILE_PARSE_RESOURCE_WAIT_NOT_RECORDED");
            }
            throw new FileParsePipelineDeferred(receiptId, normalized.nextRunAt());
        } catch (RuntimeException exception) {
            String errorCode = safeStageErrorCode(exception);
            persistStageFailure(job, receiptId,receiptVersion,open.isPresent(),errorCode, exception);
            recordStageMetric(
                    payload.profileCode(),
                    stage,
                    target,
                    FileParseStageOutcome.FAILED,
                    exception.getClass().getSimpleName(),
                    startedAt
            );
            FileParseStageExecutionException stageFailure = exception instanceof FileParseStageExecutionException failure
                    ? failure
                    : null;
            throw new FileParseStageFailedException(
                    "file parse stage failed: " + stage.stageCode() + ": " + errorCode,
                    stageFailure != null && stageFailure.retryable(),
                    stageFailure == null ? null : stageFailure.retryAt(),
                    exception
            );
        }
    }

    private void persistStageFailure(AsyncJob job,Long receiptId,long version,boolean flowOpen,String errorCode,RuntimeException exception) {
        if(!flowOpen) { persistStageFailure(job,receiptId,errorCode,exception);return; }
        transactions.execute(() -> {
            var current=receiptRepository.findById(job.tenantId(),job.sourceAppId(),receiptId).orElseThrow();
            if(current.versionNo()==version)receiptRepository.completeFlowNodes(new io.saasforge.fileparsing.port.FileParseFlowReceiptFence(current,Math.max(1,job.attempts())),FileParseStageReceiptStatus.FAILED,null,Map.of(),failedReceiptMetrics(errorCode,exception),errorCode,
                    exception instanceof FileParseStageExecutionException failure && failure.retryable(),clock.instant());return null;
        });
    }

    private void persistStageFailure(AsyncJob job, Long receiptId, String errorCode, RuntimeException exception) {
        transactions.execute(() -> {
            receiptRepository.completePrepared(job.tenantId(), job.sourceAppId(), receiptId, 0,
                    FileParseStageReceiptStatus.FAILED, null, Map.of(),
                    failedReceiptMetrics(errorCode, exception), errorCode,
                    exception instanceof FileParseStageExecutionException failure && failure.retryable(),
                    clock.instant());
            return null;
        });
    }

    private static Map<String, Object> stageSafeInputs(
            AsyncJob job,
            int stageOrder,
            Map<String, Object> accumulatedPayload,
            Instant stageStartedAt
    ) {
        Map<String, Object> inputs = new LinkedHashMap<>(accumulatedPayload);
        inputs.put("asyncJobId", job.jobId().toString());
        inputs.put("stageOrder", stageOrder);
        inputs.put("stageAttempt", Math.max(1, job.attempts()));
        inputs.put("stageStartedAt", stageStartedAt.toString());
        return Map.copyOf(inputs);
    }

    private FileParseProcessorResult executeStageWithTarget(
            FileParseExecutionTarget target,
            FileParseStageProcessor processor,
            FileParseProcessorContext context,
            AsyncJob job,
            FileParseProfileDefinition.StageDefinition stage,
            int stageOrder,
            String currentInputDigest,
            Map<String, Object> safeParameters
    ) {
        return switch (target) {
            case IN_PROCESS -> processor.execute(context);
            case SANDBOX -> processorRegistry.sandboxExecutor()
                    .orElseThrow(() -> new IllegalStateException("file parse sandbox stage executor is unavailable"))
                    .execute(context);
            case MANAGED_FUNCTION -> managedFunctionExecutor
                    .orElseThrow(() -> new IllegalStateException("file parse managed-function stage executor is unavailable"))
                    .execute(new ManagedFunctionStageExecutionContext(
                            context,
                            job.jobId(),
                            Math.max(1, job.attempts()),
                            stageOrder,
                            1,
                            stage.processorCode(),
                            stage.processorVersion(),
                            currentInputDigest,
                            safeParameters,
                            processor.descriptor().outputArtifactRoles()
                    ));
        };
    }

    private FileParseStageProcessor requireStageProcessor(
            FileParseProfileDefinition.StageDefinition stage,
            FileParseExecutionTarget target
    ) {
        FileParseStageProcessor processor = processorRegistry.require(
                stage.processorCode(),
                stage.processorVersion(),
                target
        );
        if (processor.stageCode() != stage.stageCode()) {
            throw new IllegalStateException("file parse stage processor does not match stage: " + stage.stageCode());
        }
        return processor;
    }

    private FileParseExecutionPlan resolveExecutionPlan(
            AsyncJob job,
            FileParsePipelineJobPayload payload,
            FileParseProfileDefinition.StageDefinition stage,
            Map<String, Object> accumulatedPayload
    ) {
        FileParseExecutionPlan plan = executionPolicyRegistry.require(stage.routePolicyCode())
                .resolve(new FileParseProcessorContext(
                        job.tenantId(),
                        job.sourceAppId(),
                        payload.requestId(),
                        stage.stageCode(),
                        executionPolicyInputs(stage, accumulatedPayload),
                        stage.safeParameters()
                ));
        if (plan == null || plan.target() == null) {
            throw new IllegalStateException("file parse route policy did not resolve execution target: "
                    + stage.routePolicyCode());
        }
        return plan;
    }

    private static Map<String, Object> executionPolicyInputs(
            FileParseProfileDefinition.StageDefinition stage,
            Map<String, Object> accumulatedPayload
    ) {
        Map<String, Object> values = new LinkedHashMap<>(accumulatedPayload);
        values.put("stageProcessorCode", stage.processorCode());
        values.put("stageProcessorVersion", stage.processorVersion());
        values.put("stageRoutePolicyCode", stage.routePolicyCode());
        values.put("stageParameters", stage.safeParameters());
        return Map.copyOf(values);
    }

    private static Map<String, Object> executionSafeParameters(
            FileParseProfileDefinition.StageDefinition stage,
            FileParseExecutionPlan plan
    ) {
        Map<String, Object> values = new LinkedHashMap<>(stage.safeParameters());
        values.putAll(plan.safeParameters());
        return Map.copyOf(values);
    }

    private FileParseRemoteStageAwaitingCallback remoteStageAwaitingCallback(
            AsyncJob job,
            FileParsePipelineJobPayload payload,
            FileParseProfileDefinition.StageDefinition stage,
            int stageOrder,
            String currentInputDigest,
            Map<String, Object> accumulatedPayload,
            Map<String, Object> safeParameters,
            FileParseProcessorDescriptor descriptor,
            long requestVersion
    ) {
        Instant deadlineAt = clock.instant().plusSeconds(timeoutSeconds(safeParameters));
        List<Map<String, Object>> inputFiles = remoteInputFiles(job, payload, descriptor, accumulatedPayload);
        String stageInputDigest = inputArtifactsDigest(inputFiles);
        Map<String, Object> file = inputFiles.getFirst();

        Map<String, Object> preparationPayload = new LinkedHashMap<>();
        preparationPayload.put("requestId", payload.requestId().toString());
        preparationPayload.put("requestVersion", requestVersion);
        preparationPayload.put("profileVersionId", payload.profileVersionId().toString());
        preparationPayload.put("stageCode", stage.stageCode().name());
        preparationPayload.put("stageOrder", stageOrder);
        preparationPayload.put("stageAttempt", Math.max(1, job.attempts()));
        preparationPayload.put("inputDigest", stageInputDigest);
        preparationPayload.put("upstreamInputDigest", currentInputDigest);
        preparationPayload.put("deadlineAt", deadlineAt.toString());
        preparationPayload.put("processorCode", stage.processorCode());
        preparationPayload.put("processorVersion", stage.processorVersion());
        preparationPayload.put("file", Map.copyOf(file));
        preparationPayload.put("files", inputFiles);
        List<String> outputRoleNames = remoteOutputArtifactRoleNames(descriptor.outputArtifactRoles(), safeParameters);
        if (!outputRoleNames.isEmpty()) {
            preparationPayload.put("outputArtifactRoles", outputRoleNames);
        }
        if (!safeParameters.isEmpty()) {
            preparationPayload.put("safeParameters", safeParameters);
        }

        Map<String, Object> resultPayload = new LinkedHashMap<>();
        resultPayload.put("requestId", payload.requestId().toString());
        resultPayload.put("stageCode", stage.stageCode().name());
        resultPayload.put("stageAttempt", Math.max(1, job.attempts()));
        resultPayload.put("inputDigest", stageInputDigest);
        resultPayload.put("deadlineAt", deadlineAt.toString());
        return new FileParseRemoteStageAwaitingCallback(
                "waiting for file parse " + stage.stageCode().name() + " callback",
                Map.copyOf(resultPayload),
                new AsyncJobWaitingCallbackPreparation("file_parse_stage", Map.copyOf(preparationPayload))
        );
    }

    private List<Map<String, Object>> remoteInputFiles(
            AsyncJob job,
            FileParsePipelineJobPayload payload,
            FileParseProcessorDescriptor descriptor,
            Map<String, Object> accumulatedPayload
    ) {
        FileParseStageWorkspace workspace = loadWorkspace(job, payload);
        if (workspace != null && !descriptor.inputArtifactRoles().isEmpty()) {
            List<Map<String, Object>> files = workspace.artifacts().stream()
                    .filter(artifact -> descriptor.inputArtifactRoles().contains(artifact.artifactRole()))
                    .sorted(java.util.Comparator
                            .comparing((FileParseArtifact artifact) -> artifact.artifactRole().name())
                            .thenComparing(artifact -> artifact.pageIndex() == null
                                    ? Integer.MAX_VALUE
                                    : artifact.pageIndex())
                            .thenComparing(FileParseArtifact::artifactId))
                    .map(FileParsePipelineOrchestrator::remoteInputFile)
                    .toList();
            if (!files.isEmpty()) {
                return files;
            }
        }
        return List.of(remoteInputFile(accumulatedPayload));
    }

    private static Map<String, Object> remoteInputFile(FileParseArtifact artifact) {
        return Map.of(
                "fileCode", artifact.fileCode(),
                "artifactRole", artifact.artifactRole().name(),
                "safeFilename", safeFilename(artifact),
                "contentType", artifact.contentType().toLowerCase(java.util.Locale.ROOT),
                "sizeBytes", artifact.sizeBytes(),
                "checksumSha256", artifact.checksumSha256().toLowerCase(java.util.Locale.ROOT)
        );
    }

    private static Map<String, Object> remoteInputFile(Map<String, Object> accumulatedPayload) {
        Map<String, Object> file = new LinkedHashMap<>();
        file.put("fileCode", requiredText(accumulatedPayload, "inputFileCode"));
        file.put("artifactRole", requiredText(accumulatedPayload, "inputArtifactRole"));
        file.put("safeFilename", requiredText(accumulatedPayload, "inputFilename"));
        file.put("contentType", requiredText(accumulatedPayload, "inputContentType").toLowerCase(java.util.Locale.ROOT));
        file.put("sizeBytes", requiredLong(accumulatedPayload, "inputSizeBytes"));
        file.put("checksumSha256", requiredText(accumulatedPayload, "inputChecksumSha256")
                .toLowerCase(java.util.Locale.ROOT));
        return Map.copyOf(file);
    }

    private static String safeFilename(FileParseArtifact artifact) {
        Object safeFilename = artifact.safeSummary().get("safeFilename");
        if (safeFilename != null && !safeFilename.toString().isBlank()) {
            return safeFilename.toString();
        }
        if (artifact.pageLabel() != null && !artifact.pageLabel().isBlank()) {
            return artifact.pageLabel() + extensionFor(artifact.contentType());
        }
        return artifact.fileCode();
    }

    private static String extensionFor(String contentType) {
        return switch (contentType.toLowerCase(java.util.Locale.ROOT)) {
            case "image/png" -> ".png";
            case "image/jpeg" -> ".jpg";
            case "application/pdf" -> ".pdf";
            case "application/json" -> ".json";
            case "text/plain" -> ".txt";
            default -> "";
        };
    }

    private String inputArtifactsDigest(List<Map<String, Object>> inputFiles) {
        return CanonicalJson.sha256Hex(objectMapper.valueToTree(inputFiles));
    }

    private static boolean asyncInvocationRequested(Map<String, Object> safeParameters) {
        Object value = safeParameters.get("invocationMode");
        return value != null && "ASYNC".equalsIgnoreCase(value.toString());
    }

    private static List<String> remoteOutputArtifactRoleNames(
            Set<FileParseArtifactRole> outputArtifactRoles,
            Map<String, Object> safeParameters
    ) {
        Object declared = safeParameters.get("remoteOutputArtifactRoles");
        if (declared instanceof Iterable<?> iterable) {
            List<String> values = new ArrayList<>();
            for (Object value : iterable) {
                values.add(FileParseArtifactRole.valueOf(requiredText(value, "remoteOutputArtifactRoles")).name());
            }
            return values.stream().sorted().toList();
        }
        return outputArtifactRoles == null ? List.of() : outputArtifactRoles.stream()
                .map(Enum::name)
                .sorted()
                .toList();
    }

    private static long timeoutSeconds(Map<String, Object> safeParameters) {
        Object value = safeParameters.get("timeoutSeconds");
        if (value instanceof Number number) {
            return Math.min(300L, Math.max(1L, number.longValue()));
        }
        if (value instanceof String text && !text.isBlank()) {
            return Math.min(300L, Math.max(1L, Long.parseLong(text)));
        }
        return 300L;
    }

    private static long requiredLong(Map<String, Object> payload, String fieldName) {
        Object value = payload.get(fieldName);
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            return Long.parseLong(text);
        }
        throw new IllegalArgumentException("file parse accumulated payload " + fieldName + " must be a Long");
    }

    private static String requiredText(Map<String, Object> payload, String fieldName) {
        return requiredText(payload.get(fieldName), fieldName);
    }

    private static String requiredText(Object value, String fieldName) {
        if (value == null || value.toString().isBlank()) {
            throw new IllegalArgumentException("file parse accumulated payload " + fieldName + " must not be blank");
        }
        return value.toString();
    }

    private void recordStageMetric(
            String profileCode,
            FileParseProfileDefinition.StageDefinition stage,
            FileParseExecutionTarget target,
            FileParseStageOutcome outcome,
            String errorClass,
            Instant startedAt
    ) {
        metrics.recordStage(
                profileCode,
                stage.stageCode(),
                stage.processorCode(),
                target,
                outcome,
                errorClass,
                Duration.between(startedAt, clock.instant())
        );
    }

    private void saveStageReceipt(
            Long receiptId,
            AsyncJob job,
            FileParsePipelineJobPayload payload,
            FileParseProfileDefinition.StageDefinition stage,
            int stageOrder,
            String inputDigest,
            String outputDigest,
            Map<String, Object> inputArtifactRefs,
            Map<String, Object> safeMetrics,
            Map<String, Object> outputArtifactRefs,
            FileParseStageReceiptStatus status,
            FileParseExecutionTarget target,
            String errorCode,
            boolean retryable,
            long receiptVersion,
            boolean flowOpen
    ) {
        if(flowOpen) {
            var current=receiptRepository.findById(job.tenantId(),job.sourceAppId(),receiptId).orElseThrow();
            if(current.versionNo()!=receiptVersion || !receiptRepository.completeFlowNodes(new io.saasforge.fileparsing.port.FileParseFlowReceiptFence(current,Math.max(1,job.attempts())),status,outputDigest,outputArtifactRefs,safeMetrics,errorCode,retryable,clock.instant()))
                throw new IllegalStateException("FLOW_COMPLETION_NOT_ACCEPTED");return;
        }
        if (!receiptRepository.completePrepared(
                job.tenantId(),
                job.sourceAppId(),
                receiptId,
                receiptVersion,
                status,
                outputDigest,
                outputArtifactRefs,
                safeMetrics,
                errorCode,
                retryable,
                clock.instant()
        )) {
            throw new IllegalStateException("file parse prepared receipt was modified before completion");
        }
    }

    private void prepareStageReceipt(
            Long receiptId,
            AsyncJob job,
            FileParsePipelineJobPayload payload,
            FileParseProfileDefinition.StageDefinition stage,
            int stageOrder,
            String inputDigest,
            Map<String, Object> inputArtifactRefs,
            FileParseExecutionTarget target,
            long requestGeneration
    ) {
        Instant now = clock.instant();
        receiptRepository.save(new FileParseStageReceiptSnapshot(
                receiptId,
                job.tenantId(),
                job.sourceAppId(),
                payload.requestId(),
                job.jobId(),
                stage.stageCode(),
                stageOrder,
                stage.processorCode(),
                stage.processorVersion(),
                Math.max(1, job.attempts()),
                Math.max(1, job.attempts()),
                stageIdempotencyKey(job, payload, stage),
                target,
                stageIdempotencyKey(job, payload, stage),
                FileParseStageReceiptStatus.PREPARED,
                inputDigest,
                null,
                inputArtifactRefs,
                Map.of(),
                Map.of("outcome", FileParseStageReceiptStatus.PREPARED.name()),
                null,
                false,
                null,
                now,
                null,
                null,
                0,
                requestGeneration,
                null,
                null,
                null,
                Map.of(),
                null
        ));
    }

    private FileParsePipelineResult saveCandidate(
            AsyncJob job,
            FileParsePipelineJobPayload payload,
            FileParseProfileVersion profileVersion,
            FileParseRequest request,
            Map<String, Object> accumulatedPayload,
            int issueCount
    ) {
        FileParseStageWorkspace workspace = loadWorkspace(job, payload);
        List<FileParseCandidateItem> candidateItems = workspace == null
                ? List.of()
                : workspace.candidateItems();
        if (candidateItems.isEmpty()) {
            throw new IllegalStateException("file parse build-candidate stage did not persist candidate items");
        }
        JsonNode candidateSet = objectMapper.valueToTree(candidateItems.stream()
                .map(item -> Map.of(
                        "candidateItemId", item.candidateItemId().toString(),
                        "candidateDigest", item.candidateDigest(),
                        "itemCode", item.itemCode()
                ))
                .toList());
        String schemaVersion = candidateItems.stream()
                .map(FileParseCandidateItem::schemaVersion)
                .distinct()
                .reduce((left, right) -> "mixed")
                .orElseGet(() -> schemaVersion(accumulatedPayload));
        int qualityScore = candidateItems.stream()
                .map(FileParseCandidateItem::qualityScore)
                .filter(Objects::nonNull)
                .min(Integer::compareTo)
                .orElseGet(() -> qualityScore(accumulatedPayload));
        String digest = candidateDigest.digest(new FileParseCandidateDigestContext(
                job.tenantId(),
                job.sourceAppId(),
                payload.requestId(),
                profileVersion.profileVersionId(),
                schemaVersion
        ), candidateSet);
        Long resultId = requireGeneratedId("resultId");
        Map<String, Object> safeSummary = safeResultSummary(
                payload.requestId(),
                resultId,
                digest,
                qualityScore,
                issueCount,
                candidateItems.size()
        );
        resultRepository.save(new FileParseResultSnapshot(
                resultId,
                job.tenantId(),
                job.sourceAppId(),
                payload.requestId(),
                profileVersion.profileVersionId(),
                schemaVersion,
                digest,
                qualityScore,
                candidateItems.size(),
                issueCount,
                blockingIssueCount(job, payload),
                safeSummary,
                clock.instant()
        ));
        return new FileParsePipelineResult(
                request.requestId(),
                resultId,
                digest,
                qualityScore,
                issueCount,
                safeSummary
        );
    }

    private FileParseRequestStatus markCandidateReady(AsyncJob job, FileParsePipelineJobPayload payload, FileParseRequest request) {
        FileParseStageWorkspace workspace = loadWorkspace(job, payload);
        if (workspace != null) {
            long readyCount = workspace.candidateItems().stream()
                    .filter(item -> item.state() == FileParseCandidateItemState.READY)
                    .count();
            long failedCount = workspace.candidateItems().stream()
                    .filter(item -> item.state() == FileParseCandidateItemState.FAILED)
                    .count();
            int blockingIssueCount = countBlockingIssues(workspace);
            int warningIssueCount = countWarningIssues(workspace);
            FileParseRequestStatus status = failedCount > 0 || blockingIssueCount > 0
                    ? FileParseRequestStatus.PARTIALLY_READY
                    : FileParseRequestStatus.CANDIDATE_READY;
            if (readyCount < 1) {
                markRequestFailedWithoutReadyCandidate(
                        job,
                        payload,
                        request,
                        workspace,
                        blockingIssueCount,
                        warningIssueCount
                );
                throw new FileParseStageFailedException("file parse stage failed: BUILD_CANDIDATE: NO_READY_CANDIDATE_ITEM");
            }
            if (!requestRepository.compareAndSetState(
                    job.tenantId(),
                    job.sourceAppId(),
                    payload.requestId(),
                    request.versionNo(),
                    status,
                    FileParseStageCode.BUILD_CANDIDATE,
                    null,
                    workspace.artifacts().size(),
                    workspace.groups().size(),
                    workspace.candidateItems().size(),
                    blockingIssueCount,
                    warningIssueCount,
                    clock.instant()
            )) {
                throw new IllegalStateException("file parse request status changed before candidate ready");
            }
            return status;
        }
        boolean updated = requestRepository.compareAndSetState(
                job.tenantId(),
                job.sourceAppId(),
                payload.requestId(),
                request.versionNo(),
                FileParseRequestStatus.CANDIDATE_READY,
                FileParseStageCode.BUILD_CANDIDATE,
                null,
                clock.instant()
        );
        if (!updated) {
            throw new IllegalStateException("file parse request status changed before candidate ready");
        }
        return FileParseRequestStatus.CANDIDATE_READY;
    }

    private void markRequestFailedWithoutReadyCandidate(
            AsyncJob job,
            FileParsePipelineJobPayload payload,
            FileParseRequest request,
            FileParseStageWorkspace workspace,
            int blockingIssueCount,
            int warningIssueCount
    ) {
        if (!requestRepository.compareAndSetState(
                job.tenantId(),
                job.sourceAppId(),
                payload.requestId(),
                request.versionNo(),
                FileParseRequestStatus.FAILED,
                FileParseStageCode.BUILD_CANDIDATE,
                null,
                workspace.artifacts().size(),
                workspace.groups().size(),
                workspace.candidateItems().size(),
                blockingIssueCount,
                warningIssueCount,
                clock.instant()
        )) {
            throw new IllegalStateException("file parse request status changed before candidate failure");
        }
    }

    private FileParsePipelineResult existingResult(
            AsyncJob job,
            FileParsePipelineJobPayload payload,
            FileParseRequestStatus requestStatus
    ) {
        FileParseResultSnapshot result = resultRepository.findByRequestId(
                        job.tenantId(),
                        job.sourceAppId(),
                        payload.requestId()
                )
                .orElseThrow(() -> new IllegalStateException("file parse candidate result is unavailable"));
        return new FileParsePipelineResult(
                result.requestId(),
                result.resultId(),
                result.candidateDigest(),
                result.qualityScore() == null ? 100 : result.qualityScore(),
                result.issueCount(),
                result.safeSummary(),
                requestStatus,
                0,
                null
        );
    }

    private Map<String, Object> initialPayload(
            AsyncJob job,
            FileParsePipelineJobPayload payload,
            FileParseProfileVersion profileVersion,
            ResolvedFileParseInputArtifact inputArtifact
    ) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("tenantId", job.tenantId().toString());
        values.put("sourceAppId", job.sourceAppId().toString());
        values.put("requestId", payload.requestId().toString());
        values.put("profileCode", payload.profileCode());
        values.put("profileVersionId", profileVersion.profileVersionId().toString());
        values.put("businessHandlerCode", profileVersion.businessHandlerCode());
        values.put("inputFileCode", payload.inputFileCode());
        values.put("inputDigest", payload.inputDigest());
        values.put("inputFilename", inputArtifact.filename());
        values.put("inputContentType", inputArtifact.contentType());
        values.put("inputSizeBytes", inputArtifact.sizeBytes());
        values.put("inputChecksumSha256", inputArtifact.checksumSha256());
        values.put("inputFileUrl", inputArtifact.processingUrl().toString());
        values.put("inputUrlExpiresAt", inputArtifact.processingUrlExpiresAt().toString());
        values.put("inputArtifactRole", inputArtifact.artifactRole());
        values.put("allowedContentTypes", profileVersion.inputPolicy().allowedContentTypes());
        values.put("maxBytes", profileVersion.inputPolicy().maxBytes());
        values.put("maxPages", profileVersion.inputPolicy().maxPages());
        values.put("maxPixelsPerPage", profileVersion.inputPolicy().maxPixelsPerPage());
        values.put("bizType", payload.bizType());
        values.put("bizId", payload.bizId());
        return values;
    }

    private ResolvedFileParseInputArtifact resolveInputArtifact(
            AsyncJob job,
            FileParsePipelineJobPayload payload,
            FileParseProfileDefinition.InputPolicy inputPolicy,
            FileParseRequest request
    ) {
        return artifactPort.resolveInput(new ResolveFileParseInputArtifactCommand(
                job.tenantId(),
                job.sourceAppId(),
                payload.requestId(),
                payload.inputFileCode(),
                payload.inputDigest(),
                inputPolicy.allowedContentTypes(),
                FileParseArtifactRole.INPUT,
                null,
                FileParseStorageProof.capture(job, request, null)
        ));
    }

    private static String schemaVersion(Map<String, Object> accumulatedPayload) {
        Object value = accumulatedPayload.get(SCHEMA_VERSION_PAYLOAD_KEY);
        if (value == null || value.toString().isBlank()) {
            return "v1";
        }
        return value.toString();
    }

    private static int qualityScore(Map<String, Object> accumulatedPayload) {
        Object value = accumulatedPayload.get(QUALITY_SCORE_PAYLOAD_KEY);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            return Integer.parseInt(text);
        }
        return 100;
    }

    private String outputDigest(FileParseStageCode stageCode, Map<String, Object> accumulatedPayload) {
        Map<String, Object> digestPayload = new LinkedHashMap<>(accumulatedPayload);
        removeTransientArtifactAccess(digestPayload);
        digestPayload.put("stageCode", stageCode.name());
        return CanonicalJson.sha256Hex(objectMapper.valueToTree(digestPayload));
    }

    private static void removeTransientArtifactAccess(Map<String, Object> digestPayload) {
        digestPayload.remove("inputFileUrl");
        digestPayload.remove("inputUrlExpiresAt");
        digestPayload.remove("preprocessedFileUrl");
        digestPayload.remove("preprocessedUrlExpiresAt");
    }

    private static Map<String, Object> safeReceiptMetrics(
            Map<String, Object> accumulatedPayload,
            FileParseStageOutcome outcome
    ) {
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("payloadFieldCount", accumulatedPayload.size());
        if (accumulatedPayload.containsKey(QUALITY_SCORE_PAYLOAD_KEY)) {
            metrics.put(QUALITY_SCORE_PAYLOAD_KEY, accumulatedPayload.get(QUALITY_SCORE_PAYLOAD_KEY));
        }
        metrics.put("outcome", outcome.name());
        return Map.copyOf(metrics);
    }

    private static Map<String, Object> failedReceiptMetrics(String errorCode, RuntimeException exception) {
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("outcome", FileParseStageOutcome.FAILED.name());
        metrics.put("errorCode", errorCode);
        metrics.put("exceptionType", exception.getClass().getName());
        if (exception instanceof FileParseOutputValidationException failure) {
            metrics.put("validationIssues", failure.validationIssues());
        }
        String message = exception.getMessage();
        if (message != null && !message.isBlank()) {
            metrics.put("errorMessage", message);
        }
        return Map.copyOf(metrics);
    }

    private static String safeStageErrorCode(RuntimeException exception) {
        String message = exception.getMessage();
        if (message != null) {
            String normalized = message.trim();
            if (SAFE_ERROR_CODE_PATTERN.matcher(normalized).matches()) {
                return normalized;
            }
        }
        return "FILE_PARSE_STAGE_EXCEPTION";
    }

    private static Map<String, Object> safeInputArtifactRefs(ResolvedFileParseInputArtifact inputArtifact) {
        return Map.of(
                inputArtifact.artifactRole(),
                Map.of(
                        "fileCode", inputArtifact.fileCode(),
                        "artifactRole", inputArtifact.artifactRole(),
                        "contentType", inputArtifact.contentType(),
                        "sizeBytes", inputArtifact.sizeBytes(),
                        "checksumSha256", inputArtifact.checksumSha256()
                )
        );
    }

    private static Map<String, Object> safeReceiptArtifacts(
            FileParseStageCode stageCode,
            String outputDigest,
            FileParseProcessorResult result
    ) {
        Map<String, Object> refs = new LinkedHashMap<>(outputArtifactRefs(result.safePayload()));
        refs.put("stageCode", stageCode.name());
        refs.put("outputDigest", outputDigest);
        refs.put("createdArtifactIds", safeIdRefs(result.createdArtifactIds()));
        refs.put("createdGroupIds", safeIdRefs(result.createdGroupIds()));
        refs.put("createdCandidateItemIds", safeIdRefs(result.createdCandidateItemIds()));
        result.checkpointId().ifPresent(id -> refs.put("checkpointId", id.toString()));
        return Map.copyOf(refs);
    }

    private static Map<String, Object> outputArtifactRefs(Map<String, Object> payload) {
        Object value = payload.get("stageOutputArtifacts");
        if (!(value instanceof Map<?, ?> map)) {
            return Map.of();
        }
        Map<String, Object> refs = new LinkedHashMap<>();
        map.forEach((key, ref) -> refs.put(key.toString(), ref));
        return Map.copyOf(refs);
    }

    private static List<String> safeIdRefs(List<Long> ids) {
        return ids.stream().map(String::valueOf).toList();
    }

    private static FileParseStageReceiptStatus receiptStatus(FileParseStageOutcome outcome) {
        return switch (outcome) {
            case WAITING_CONFIRMATION -> FileParseStageReceiptStatus.WAITING_CONFIRMATION;
            case FAILED, CANCELLED -> FileParseStageReceiptStatus.FAILED;
            default -> FileParseStageReceiptStatus.SUCCEEDED;
        };
    }

    private static String stageFailureCode(FileParseProcessorResult result) {
        if (result.outcome() != FileParseStageOutcome.FAILED
                && result.outcome() != FileParseStageOutcome.CANCELLED) {
            return null;
        }
        Object value = result.safePayload().get("errorCode");
        return value == null || value.toString().isBlank() ? "STAGE_FAILED" : value.toString();
    }

    private static boolean stageFailureRetryable(FileParseProcessorResult result) {
        return result.outcome() == FileParseStageOutcome.FAILED
                && Boolean.TRUE.equals(result.safePayload().get("retryable"));
    }

    private static FileParseExecutionPolicyRegistry defaultExecutionPolicyRegistry() {
        return new FileParseExecutionPolicyRegistry(List.of(
                new FixedTargetFileParseExecutionPolicy("local-only-v1", FileParseExecutionTarget.IN_PROCESS),
                new FixedTargetFileParseExecutionPolicy("sandbox-only-v1", FileParseExecutionTarget.SANDBOX),
                new FixedTargetFileParseExecutionPolicy(
                        "managed-function-only-v1",
                        FileParseExecutionTarget.MANAGED_FUNCTION
                )
        ));
    }

    private static Map<String, Object> safeResultSummary(
            Long requestId,
            Long resultId,
            String candidateDigest,
            int qualityScore,
            int issueCount,
            int candidateCount
    ) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("requestId", requestId.toString());
        summary.put("resultId", resultId.toString());
        summary.put("candidateDigest", candidateDigest);
        summary.put("qualityScore", qualityScore);
        summary.put("issueCount", issueCount);
        summary.put("candidateCount", candidateCount);
        return Map.copyOf(summary);
    }

    private Long requireGeneratedId(String fieldName) {
        Long value = idSupplier.get();
        if (value == null) {
            throw new IllegalStateException(fieldName + " supplier returned null");
        }
        return value;
    }

    private static void requireSameProfileVersion(FileParsePipelineJobPayload payload, FileParseProfileVersion version) {
        if (!Objects.equals(payload.profileVersionId(), version.profileVersionId())) {
            throw new IllegalStateException("file parse job profile version does not match published profile");
        }
        if (version.status() != FileParseProfileVersion.Status.PUBLISHED) {
            throw new IllegalStateException("file parse profile version must be published");
        }
        if (!Objects.equals(payload.businessHandlerCode(), version.businessHandlerCode())) {
            throw new IllegalStateException("file parse job business handler does not match published profile");
        }
    }

    private static String stageIdempotencyKey(
            AsyncJob job,
            FileParsePipelineJobPayload payload,
            FileParseProfileDefinition.StageDefinition stage
    ) {
        return "file-parse:"
                + job.tenantId()
                + ":"
                + job.sourceAppId()
                + ":"
                + payload.requestId()
                + ":"
                + stage.stageCode().name().toLowerCase()
                + ":" + Math.max(1, job.attempts());
    }

    private int blockingIssueCount(AsyncJob job, FileParsePipelineJobPayload payload) {
        FileParseStageWorkspace workspace = loadWorkspace(job, payload);
        return workspace == null ? 0 : countBlockingIssues(workspace);
    }

    private static int countBlockingIssues(FileParseStageWorkspace workspace) {
        return Math.toIntExact(workspace.issues().stream().filter(issue -> issue.blocking()).count());
    }

    private static int countWarningIssues(FileParseStageWorkspace workspace) {
        return Math.toIntExact(workspace.issues().stream()
                .filter(issue -> issue.severity() == FileParseIssueSeverity.WARNING)
                .count());
    }

    private FileParseRequest markProcessing(
            AsyncJob job,
            FileParsePipelineJobPayload payload,
            FileParseRequest request,
            FileParseStageCode stageCode
    ) {
        if (!requestRepository.compareAndSetState(
                job.tenantId(),
                job.sourceAppId(),
                payload.requestId(),
                request.versionNo(),
                FileParseRequestStatus.PROCESSING,
                stageCode,
                null,
                clock.instant()
        )) {
            throw new IllegalStateException("file parse request status changed before processing");
        }
        return requestRepository.findByIdForUpdate(job.tenantId(), job.sourceAppId(), payload.requestId())
                .orElseThrow(() -> new IllegalStateException("file parse request is unavailable after processing transition"));
    }

    private void markWaitingConfirmation(
            AsyncJob job,
            FileParsePipelineJobPayload payload,
            FileParseRequest request,
            Long checkpointId
    ) {
        Instant now = clock.instant();
        FileParseStageWorkspace workspace = loadWorkspace(job, payload);
        WorkspaceCounts counts = workspace == null ? null : workspaceCounts(workspace);
        boolean updated = counts == null
                ? requestRepository.compareAndSetState(
                        job.tenantId(),
                        job.sourceAppId(),
                        payload.requestId(),
                        request.versionNo(),
                        FileParseRequestStatus.WAITING_CONFIRMATION,
                        request.currentStageCode(),
                        checkpointId,
                        now
                )
                : requestRepository.compareAndSetState(
                        job.tenantId(),
                        job.sourceAppId(),
                        payload.requestId(),
                        request.versionNo(),
                        FileParseRequestStatus.WAITING_CONFIRMATION,
                        request.currentStageCode(),
                        checkpointId,
                        counts.artifactCount(),
                        counts.groupCount(),
                        counts.candidateItemCount(),
                        counts.blockingIssueCount(),
                        counts.warningIssueCount(),
                        now
                );
        if (!updated) {
            throw new IllegalStateException("file parse request status changed before waiting confirmation");
        }
    }

    private static WorkspaceCounts workspaceCounts(FileParseStageWorkspace workspace) {
        return new WorkspaceCounts(
                workspace.artifacts().size(),
                workspace.groups().size(),
                workspace.candidateItems().size(),
                countBlockingIssues(workspace),
                countWarningIssues(workspace)
        );
    }

    private FileParseStageWorkspace loadWorkspace(AsyncJob job, FileParsePipelineJobPayload payload) {
        if (workspaceLoader == null || workspaceWriter == null) {
            return null;
        }
        // Start a short metadata read when run has no actual transaction, avoiding its session cache.
        // Join an existing stage transaction so its own pending workspace writes remain visible.
        return transactions.readSnapshot(() -> workspaceLoader.load(new FileParseStageWorkspaceLoader.RequestScope(
                job.tenantId(),
                job.sourceAppId(),
                payload.requestId()
        )));
    }

    private ContinuationState continuationState(
            AsyncJob job,
            FileParsePipelineJobPayload payload,
            FileParseRequest request,
            FileParseProfileVersion profileVersion
    ) {
        List<FileParseStageReceiptSnapshot> receipts = receiptRepository.findByRequestId(
                job.tenantId(), job.sourceAppId(), payload.requestId());
        if (receipts.stream().anyMatch(receipt -> receipt.status() == FileParseStageReceiptStatus.WAITING_CALLBACK
                || receipt.status() == FileParseStageReceiptStatus.DISPATCH_PENDING)) {
            throw new IllegalStateException("file parse callback is not complete for request: " + payload.requestId());
        }
        Optional<FileParseStageReceiptSnapshot> latestCompleted = receipts.stream()
                .filter(receipt -> isContinuationBoundary(request.status(), receipt.status()))
                .max(java.util.Comparator.comparingInt(FileParseStageReceiptSnapshot::stageOrder));
        int completedOrder = latestCompleted.map(FileParseStageReceiptSnapshot::stageOrder).orElse(0);
        if (completedOrder == 0 && (request.status() == FileParseRequestStatus.CREATED
                || request.status() == FileParseRequestStatus.PROCESSING)) {
            return new ContinuationState(0, payload.inputDigest(), List.of());
        }
        if (completedOrder == 0) {
            throw new IllegalStateException("file parse callback continuation has no completed stage receipt");
        }
        String nextInputDigest = latestCompleted.map(FileParseStageReceiptSnapshot::outputDigest)
                .filter(value -> value != null && !value.isBlank())
                .orElseThrow(() -> new IllegalStateException("file parse callback continuation receipt has no output digest"));
        Map<Integer, FileParseStageReceiptSnapshot> latestByOrder = new java.util.TreeMap<>();
        receipts.stream().filter(receipt -> isContinuationBoundary(request.status(), receipt.status()))
                .sorted(java.util.Comparator.comparingInt(FileParseStageReceiptSnapshot::jobAttempt)
                        .thenComparingInt(FileParseStageReceiptSnapshot::stageAttempt)
                        .thenComparingLong(FileParseStageReceiptSnapshot::receiptId))
                .forEach(receipt -> latestByOrder.put(receipt.stageOrder(), receipt));
        return new ContinuationState(completedOrder, nextInputDigest, List.copyOf(latestByOrder.values()));
    }

    private static boolean isRunnableEntryStatus(FileParseRequest request) {
        return request.status() == FileParseRequestStatus.CREATED
                || request.status() == FileParseRequestStatus.WAITING_CALLBACK
                || (request.status() == FileParseRequestStatus.PROCESSING && request.activeCheckpointId() == null);
    }

    private static boolean isContinuationBoundary(
            FileParseRequestStatus requestStatus,
            FileParseStageReceiptStatus receiptStatus
    ) {
        if (receiptStatus == FileParseStageReceiptStatus.SUCCEEDED) {
            return true;
        }
        return requestStatus == FileParseRequestStatus.PROCESSING
                && receiptStatus == FileParseStageReceiptStatus.WAITING_CONFIRMATION;
    }

    private static Map<String, Object> waitingSummary(Long requestId, Long checkpointId, int completedStageCount) {
        return Map.of(
                "requestId", requestId.toString(),
                "checkpointId", checkpointId.toString(),
                "completedStageCount", completedStageCount
        );
    }

    private record ExecutedStage(
            FileParseProcessorResult result,
            FileParseExecutionTarget target,
            Long receiptId,
            FileParseRequest request,
            long receiptVersion,
            int stageAttempt,
            boolean flowOpen
    ) {
    }

    private record ContinuationState(int completedStageOrder, String nextInputDigest,
                                     List<FileParseStageReceiptSnapshot> receipts) {
    }

    private record WorkspaceCounts(
            int artifactCount,
            int groupCount,
            int candidateItemCount,
            int blockingIssueCount,
            int warningIssueCount
    ) {
    }
}
