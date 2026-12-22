package io.saasforge.fileparsing.application.pipeline;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.fileparsing.AsyncJobSnapshots;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.fileparsing.adapter.managedfunction.ManagedFunctionFileParseExecutionPolicy;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.adapter.crypto.Sha256FileParseCandidateDigest;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseCandidateContext;
import io.saasforge.fileparsing.core.business.FileParseCandidateDraft;
import io.saasforge.fileparsing.core.business.FileParseSummaryProjection;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.request.FileParseRequest;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPolicyRegistry;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FixedTargetFileParseExecutionPolicy;
import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseCandidateItemWrite;
import io.saasforge.fileparsing.core.stage.FileParseCheckpointWrite;
import io.saasforge.fileparsing.core.stage.FileParseGroupWrite;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParseIssueRepository;
import io.saasforge.fileparsing.port.FileParseMetrics;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseResultRepository;
import io.saasforge.fileparsing.port.FileParseResultSnapshot;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import io.saasforge.fileparsing.port.ManagedFunctionStageExecutorPort;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import io.saasforge.fileparsing.port.ResolveFileParseInputArtifactCommand;
import io.saasforge.fileparsing.port.ResolvedFileParseInputArtifact;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import io.saasforge.fileparsing.port.StoredFileParseArtifact;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParsePipelineOrchestratorTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-08-23T16:00:00Z"), ZoneOffset.UTC);
    private static final String INPUT_DIGEST = "a".repeat(64);
    private static final String OUTPUT_CHECKSUM = "3".repeat(64);
    private static final String SAVED_CANDIDATE_DIGEST =
            "11c89a78f17d69d0f634723ab50be2bcba2eeb94d58e9af508f8282e065cd316";

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void openFlowReceiptSurvivesThreeParentTicksWithoutChangingTheRequestGeneration(boolean resourceWaitOnResume) {
        var requests=new InMemoryFileParseRequestRepository(request());var receipts=new InMemoryFileParseStageReceiptRepository();
        var stages=new ArrayList<>(processors(new ArrayList<>()));var original=stages.getFirst();
        var invocations = new java.util.concurrent.atomic.AtomicInteger();
        stages.set(0,new FileParseStageProcessor() {
            public FileParseProcessorDescriptor descriptor() { return original.descriptor(); }
            public long maximumInputBytes() { return original.maximumInputBytes(); }
            public long maximumOutputBytes() { return original.maximumOutputBytes(); }
            public FileParseProcessorResult execute(FileParseProcessorContext context) {
                if (invocations.incrementAndGet() > 1 && resourceWaitOnResume)
                    throw new io.saasforge.fileparsing.application.scheduling.FileParseResourceWait(CLOCK.instant().plusSeconds(2));
                throw new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowPending(CLOCK.instant().plusSeconds(2),"NODES",
                        List.of(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(7L,1L),555L)));
            }
        });
        var orchestrator=standardOrchestrator(new InMemoryFileParseProfileRepository(profileVersion()),requests,receipts,new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001",CLOCK.instant().plusSeconds(900)),new FileParseProcessorRegistry(stages,Optional.empty()),idSupplier(9001L,9002L,9003L));
        var handler=new io.saasforge.fileparsing.adapter.asynctask.FileParseAsyncJobHandler(orchestrator);
        long generation=-1;
        for(int tick=1;tick<=3;tick++) {
            var created=job();var actual=AsyncJob.rehydrate(created.tenantId(),created.sourceAppId(),created.jobId(),created.requestedBy(),created.jobType(),created.bizType(),created.bizId(),created.payload(),
                    created.maxAttempts(),created.idempotencyKey(),created.triggerMode(),created.priority(),created.timeoutAt(),created.traceId(),created.createdAt(),created.steps(),
                    io.saasforge.asynctask.core.AsyncJobStatus.RUNNING,tick,0,"",Map.of(),null,CLOCK.instant(),CLOCK.instant(),null,CLOCK.instant(),tick,null,false,tick-1,0,created.executionScope());
            var result=handler.handle(actual);assertThat(result.outcome()).isEqualTo(io.saasforge.asynctask.core.AsyncJobResultOutcome.RESCHEDULE);
            assertThat(result.preserveRetryBudget()).isTrue();
            assertThat(receipts.receipts).singleElement().satisfies(receipt -> assertThat(receipt.status()).isEqualTo(FileParseStageReceiptStatus.WAITING_NODES));
            var current=requests.findById(7L,1L,301L).orElseThrow();
            if(tick==1)generation=current.versionNo();else assertThat(current.versionNo()).isEqualTo(generation);
        }
        assertThat(receipts.receipts.getFirst().receiptId()).isEqualTo(9001L);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "5,0,false,false", "-2,0,false,false", "-2,899,true,false",
            "5,3600,false,true", "900,3600,true,true"
    })
    void resourceWaitPersistsDeferredReceiptBeforeReturningNonFailureReschedule(
            int waitSeconds, int jobAge, boolean expired, boolean manuallyRetried) {
        var requests = new InMemoryFileParseRequestRepository(request());
        var receipts = new InMemoryFileParseStageReceiptRepository();
        var stages = new ArrayList<>(processors(new ArrayList<>()));
        var original = stages.getFirst();
        stages.set(0, new FileParseStageProcessor() {
            public FileParseProcessorDescriptor descriptor() { return original.descriptor(); }
            public long maximumInputBytes() { return original.maximumInputBytes(); }
            public long maximumOutputBytes() { return original.maximumOutputBytes(); }
            public FileParseProcessorResult execute(FileParseProcessorContext context) {
                throw new io.saasforge.fileparsing.application.scheduling.FileParseResourceWait(CLOCK.instant().plusSeconds(waitSeconds));
            }
        });
        var orchestrator = standardOrchestrator(new InMemoryFileParseProfileRepository(profileVersion()), requests,
                receipts, new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", CLOCK.instant().plusSeconds(900)),
                new FileParseProcessorRegistry(stages, Optional.empty()), idSupplier(9001L,9002L));
        Instant createdAt = CLOCK.instant().minusSeconds(jobAge);
        AsyncJob execution = manuallyRetried ? manuallyRetriedJob(createdAt) : job(createdAt);
        int attemptsBeforeWait = execution.attempts();
        int retryBaselineBeforeWait = execution.retryBaselineAttempt();
        int queuedTimeoutsBeforeWait = execution.queuedTimeoutCount();
        var result = new io.saasforge.fileparsing.adapter.asynctask.FileParseAsyncJobHandler(orchestrator)
                .handle(execution);
        assertThat(execution.attempts()).isEqualTo(attemptsBeforeWait);
        assertThat(execution.retryBaselineAttempt()).isEqualTo(retryBaselineBeforeWait);
        assertThat(execution.queuedTimeoutCount()).isEqualTo(queuedTimeoutsBeforeWait);
        if (expired) {
            assertThat(result.outcome()).isEqualTo(io.saasforge.asynctask.core.AsyncJobResultOutcome.FAILED);
            assertThat(result.retryable()).isFalse();
            assertThat(receipts.receipts).singleElement().satisfies(receipt -> {
                assertThat(receipt.status()).isEqualTo(FileParseStageReceiptStatus.FAILED);
                assertThat(receipt.errorCode()).isEqualTo("FILE_PARSE_RESOURCE_WAIT_EXPIRED");
            });
            return;
        }
        assertThat(result.outcome()).isEqualTo(io.saasforge.asynctask.core.AsyncJobResultOutcome.RESCHEDULE);
        assertThat(result.preserveRetryBudget()).isTrue();
        assertThat(result.retryable()).isFalse();
        assertThat(result.nextRunAt()).isEqualTo(CLOCK.instant().plusSeconds(Math.max(1, waitSeconds)));
        assertThat(result.nextRunAt()).isBefore(execution.timeoutAt());
        assertThat(receipts.receipts).singleElement().satisfies(receipt -> {
            assertThat(receipt.status().name()).isEqualTo("DEFERRED");
            assertThat(receipt.safeMetrics()).containsEntry("nextRunAt", CLOCK.instant().plusSeconds(Math.max(1, waitSeconds)).toString());
            assertThat(receipt.retryable()).isFalse();
        });
        assertThat(requests.status).isEqualTo(FileParseRequestStatus.PROCESSING);
    }

    @Test
    void publishesReadyCandidateInFinalTransactionOnceAndNeverOnAcceptedReplay() throws Exception {
        var requests = new InMemoryFileParseRequestRepository(request());
        var events = new ArrayList<io.saasforge.fileparsing.core.delivery.FileParseCompletionFact>();
        var orchestrator = standardOrchestrator(new InMemoryFileParseProfileRepository(profileVersion()), requests,
                new InMemoryFileParseStageReceiptRepository(), new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", CLOCK.instant().plusSeconds(900)),
                new FileParseProcessorRegistry(processors(new ArrayList<>()), Optional.empty()),
                idSupplier(9001L, 9002L, 9003L, 9004L, 9005L, 9006L, 9007L, 9100L));
        var transactionFactory = new org.springframework.aop.framework.ProxyFactory(new FileParseStageTransactions());
        transactionFactory.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(new TestTransactionManager(),
                new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));
        orchestrator.withTransactions((FileParseStageTransactions) transactionFactory.getProxy());
        var method = FileParsePipelineOrchestrator.class.getMethod("withCompletionPublisher",
                io.saasforge.fileparsing.port.FileParseCompletionPublisher.class);
        method.invoke(orchestrator, (io.saasforge.fileparsing.port.FileParseCompletionPublisher) fact -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            assertThat(requests.status).isEqualTo(FileParseRequestStatus.CANDIDATE_READY);
            events.add(fact);
        });
        var result = orchestrator.run(job());
        requests.status = FileParseRequestStatus.ACCEPTED;
        assertThatThrownBy(() -> orchestrator.run(job())).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ACCEPTED");
        assertThat(events).hasSize(1);
        assertThat(events.getFirst().kind()).isEqualTo(io.saasforge.fileparsing.core.delivery.FileParseCompletionFact.Kind.CANDIDATE_READY);
        assertThat(events.getFirst().resultId()).isEqualTo(result.resultId());
        assertThat(events.getFirst().candidateItemId()).isPositive();
        assertThat(events.getFirst().scope()).isEqualTo(new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(7L, 1L, 301L));
        assertThat(events.getFirst().executionReference()).contains("async-job:");
    }

    @Test
    void projectsUsingTheLockedProfilesHandlerAndReusesPersistedSummaryOnRetry() {
        var handler = mock(FileParseBusinessHandler.class);
        when(handler.handlerCode()).thenReturn("fake-invoice");
        when(handler.summaryProjection()).thenReturn(new FileParseSummaryProjection(
                List.of("companyName"), List.of(""), List.of()));
        var results = new InMemoryFileParseResultRepository();
        var orchestrator = standardOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion()),
                new InMemoryFileParseRequestRepository(request()),
                new InMemoryFileParseStageReceiptRepository(), results,
                artifactPort("https://files.example.test/internal/file-001", Instant.parse("2026-08-23T16:15:00Z")),
                new FileParseProcessorRegistry(processors(new ArrayList<>()), Optional.empty()),
                basicExecutionPolicyRegistry(), Optional.empty(),
                idSupplier(9001L, 9002L, 9003L, 9004L, 9005L, 9006L, 9007L, 9100L),
                FileParseMetrics.noop(), new FileParseBusinessHandlerRegistry(List.of(handler)));
        var first = orchestrator.run(job());
        assertThat(first.safeSummary()).containsEntry("candidateCount", 1)
                .doesNotContainKeys("companyName", "invoiceNo", "customerName", "amount");
        when(handler.summaryProjection()).thenReturn(FileParseSummaryProjection.empty());
        assertThat(orchestrator.run(job()).safeSummary()).isEqualTo(first.safeSummary());
        assertThat(results.savedResult.safeSummary()).isEqualTo(first.safeSummary());
    }

    @Test
    void cancelledGenerationCannotCommitStageOutput() {
        var requests = new InMemoryFileParseRequestRepository(request());
        var receipts = new InMemoryFileParseStageReceiptRepository();
        var results = new InMemoryFileParseResultRepository();
        var stageProcessors = new ArrayList<>(processors(new ArrayList<>()));
        var delegate = stageProcessors.removeFirst();
        stageProcessors.add(new FileParseStageProcessor() {
            @Override public FileParseProcessorDescriptor descriptor() { return delegate.descriptor(); }
            @Override public long maximumInputBytes() { return delegate.maximumInputBytes(); }
            @Override public long maximumOutputBytes() { return delegate.maximumOutputBytes(); }
            @Override public FileParseProcessorResult execute(FileParseProcessorContext context) {
                requests.status = FileParseRequestStatus.CANCELLED;
                requests.versionNo++;
                return FileParseProcessorResult.success(Map.of("extractedCandidate", Map.of("name", "stale")));
            }
        });
        var orchestrator = new FileParsePipelineOrchestrator(new InMemoryFileParseProfileRepository(profileVersion()),
                requests, receipts, results,
                artifactPort("https://files.example.test/internal/file-001", CLOCK.instant().plusSeconds(300)),
                new FileParseProcessorRegistry(stageProcessors, Optional.empty()), payloadJson(), candidateDigest(),
                idSupplier(9001L), CLOCK, OBJECT_MAPPER).withCompletionPublisher(fact -> { });
        assertThatThrownBy(() -> orchestrator.run(job())).hasMessageContaining("generation is stale");
        assertThat(receipts.findStageOutput(7L, 1L, 9001L)).isEmpty();
        assertThat(results.savedResult).isNull();
        assertThat(requests.status).isEqualTo(FileParseRequestStatus.CANCELLED);
    }

    @Test
    void processorFailurePersistsFailedReceiptAndRetryResetResumesEarlierSuccess() {
        var requests = new InMemoryFileParseRequestRepository(request());
        var receipts = new InMemoryFileParseStageReceiptRepository();
        var stageProcessors = new ArrayList<>(processors(new ArrayList<>()));
        var delegate = stageProcessors.remove(1);
        stageProcessors.add(new FileParseStageProcessor() {
            @Override public FileParseProcessorDescriptor descriptor() { return delegate.descriptor(); }
            @Override public long maximumInputBytes() { return delegate.maximumInputBytes(); }
            @Override public long maximumOutputBytes() { return delegate.maximumOutputBytes(); }
            @Override public FileParseProcessorResult execute(FileParseProcessorContext context) {
                throw new IllegalStateException("provider unavailable");
            }
        });
        var orchestrator = standardOrchestrator(new InMemoryFileParseProfileRepository(profileVersion()),
                requests, receipts, new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", CLOCK.instant().plusSeconds(300)),
                new FileParseProcessorRegistry(stageProcessors, Optional.empty()), idSupplier(9001L, 9002L));
        assertThatThrownBy(() -> orchestrator.run(job()))
                .isInstanceOf(FileParseStageFailedException.class)
                .hasMessageContaining("file parse stage failed: PREPROCESS: FILE_PARSE_STAGE_EXCEPTION")
                .hasRootCauseMessage("provider unavailable");
        assertThat(receipts.receipts).extracting(FileParseStageReceiptSnapshot::status)
                .containsExactly(FileParseStageReceiptStatus.SUCCEEDED, FileParseStageReceiptStatus.FAILED);
        requests.status = FileParseRequestStatus.CREATED;
        requests.currentStageCode = null;
        List<FileParseStageCode> resumed = new ArrayList<>();
        var continuation = standardOrchestrator(new InMemoryFileParseProfileRepository(profileVersion()),
                requests, receipts, new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", CLOCK.instant().plusSeconds(300)),
                new FileParseProcessorRegistry(processors(resumed), Optional.empty()),
                idSupplier(9011L, 9012L, 9013L, 9014L, 9015L, 9016L, 9100L));
        assertThat(continuation.run(job()).requestStatus()).isEqualTo(FileParseRequestStatus.CANDIDATE_READY);
        assertThat(resumed).doesNotContain(FileParseStageCode.INPUT_VALIDATE).hasSize(6);
    }

    @Test
    void externalProcessorsRunWithoutTransaction() {
        FileParsePipelineOrchestrator orchestrator = standardOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion()),
                new InMemoryFileParseRequestRepository(request()), new InMemoryFileParseStageReceiptRepository(),
                new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", CLOCK.instant().plusSeconds(300)),
                new FileParseProcessorRegistry(processors(new ArrayList<>()), Optional.empty()),
                idSupplier(9001L, 9002L, 9003L, 9004L, 9005L, 9006L, 9007L, 9100L));
        var manager = new TestTransactionManager();
        var transactionFactory = new org.springframework.aop.framework.ProxyFactory(new FileParseStageTransactions());
        transactionFactory.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(manager,
                new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));
        orchestrator.withTransactions((FileParseStageTransactions) transactionFactory.getProxy());
        var factory = new org.springframework.aop.framework.ProxyFactory(orchestrator);
        factory.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(manager,
                new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));
        assertThat(((FileParsePipelineOrchestrator) factory.getProxy()).run(job()).requestStatus())
                .isEqualTo(FileParseRequestStatus.CANDIDATE_READY);
        assertThat(manager.commits).isGreaterThanOrEqualTo(15);
    }

    @Test
    void resumesCompletedLastStageWithoutExecutingAgain() {
        InMemoryFileParseRequestRepository requests = new InMemoryFileParseRequestRepository(request());
        requests.status = FileParseRequestStatus.WAITING_CALLBACK;
        InMemoryFileParseStageReceiptRepository receipts = new InMemoryFileParseStageReceiptRepository();
        receipts.save(succeededReceipt(FileParseStageCode.BUILD_CANDIDATE, 7, "final-output"));
        List<FileParseStageCode> executed = new ArrayList<>();
        var items = new InMemoryFileParseCandidateItemRepository();
        items.save(new FileParseCandidateItem(
                8101L, 7L, 1L, 301L, 201L, null, null, "candidate-1", "v1",
                OBJECT_MAPPER.createObjectNode().put("documentType", "generic"), SAVED_CANDIDATE_DIGEST,
                96, 0, 0, FileParseCandidateItemState.READY, Map.of("documentType", "generic"), 0,
                "SYSTEM", null, "async-job:4001", CLOCK.instant(),
                "SYSTEM", null, "async-job:4001", CLOCK.instant(), null
        ));
        FileParsePipelineOrchestrator orchestrator = new FileParsePipelineOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion()), requests, receipts,
                new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/input", CLOCK.instant().plusSeconds(300)),
                new FileParseProcessorRegistry(processors(executed), Optional.empty()), basicExecutionPolicyRegistry(),
                Optional.empty(), workspaceLoader(requests, items), workspaceWriter(items, idSupplier(8101L)), payloadJson(),
                candidateDigest(), idSupplier(9100L), CLOCK, OBJECT_MAPPER, FileParseMetrics.noop()).withCompletionPublisher(fact -> { });
        assertThat(orchestrator.run(job()).requestStatus()).isEqualTo(FileParseRequestStatus.CANDIDATE_READY);
        assertThat(executed).isEmpty();
        assertThat(items.findByRequestId(7L, 1L, 301L)).singleElement()
                .satisfies(item -> assertThat(item.candidatePayload().path("documentType").asText()).isEqualTo("generic"));
        assertThat(orchestrator.run(job()).requestStatus()).isEqualTo(FileParseRequestStatus.CANDIDATE_READY);
        assertThat(items.findByRequestId(7L, 1L, 301L)).hasSize(1);
    }

    @Test
    void pipelinePersistsCandidateItemsAndMarksPartiallyReadyWhenSomeItemsFail() {
        InMemoryFileParseRequestRepository requestRepository = new InMemoryFileParseRequestRepository(request());
        InMemoryFileParseCandidateItemRepository candidateItems = new InMemoryFileParseCandidateItemRepository();
        FileParseStageWorkspaceLoader workspaceLoader = workspaceLoader(requestRepository, candidateItems);
        FileParseStageWorkspaceWriter workspaceWriter = workspaceWriter(candidateItems, idSupplier(8101L, 8102L));
        List<FileParseStageProcessor> stageProcessors = new ArrayList<>(processors(new ArrayList<>()));
        stageProcessors.removeIf(processor -> processor.stageCode() == FileParseStageCode.EXTRACT);
        stageProcessors.add(candidateProducingExtractProcessor());
        FileParsePipelineOrchestrator orchestrator = new FileParsePipelineOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion()),
                requestRepository,
                new InMemoryFileParseStageReceiptRepository(),
                new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", Instant.parse("2026-08-23T16:15:00Z")),
                new FileParseProcessorRegistry(stageProcessors, Optional.empty()),
                basicExecutionPolicyRegistry(),
                Optional.empty(),
                workspaceLoader,
                workspaceWriter,
                payloadJson(),
                candidateDigest(),
                idSupplier(9001L, 9002L, 9003L, 9004L, 9005L, 9006L, 9007L, 9100L),
                CLOCK,
                OBJECT_MAPPER,
                FileParseMetrics.noop()
        ).withCompletionPublisher(fact -> { });

        FileParsePipelineResult result = orchestrator.run(job());

        assertThat(result.requestStatus()).isEqualTo(FileParseRequestStatus.PARTIALLY_READY);
        assertThat(candidateItems.findByRequestId(7L, 1L, 301L))
                .extracting(FileParseCandidateItem::state)
                .containsExactlyInAnyOrder(FileParseCandidateItemState.READY, FileParseCandidateItemState.FAILED);
        assertThat(requestRepository.candidateItemCount).isEqualTo(2);
    }

    @Test
    void realCandidateBuilderPreservesValidItemAndPipelineFinishesPartiallyReady() {
        var requests = new InMemoryFileParseRequestRepository(request());
        var items = new InMemoryFileParseCandidateItemRepository();
        var issues = mock(FileParseIssueRepository.class);
        when(issues.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(
                new io.saasforge.fileparsing.core.workspace.FileParseIssue(8001L, 7L, 1L, 301L, null, null, null, null,
                        "INVALID_DIRECTION", io.saasforge.fileparsing.core.workspace.FileParseIssueSeverity.BLOCKING,
                        true, false, "invalid direction", "/documents/0/direction", "SYSTEM", null,
                        "file-parse-stage:business_validate", CLOCK.instant())));
        var loader = new FileParseStageWorkspaceLoader(requests, mock(FileParseInputItemRepository.class),
                mock(FileParseArtifactRepository.class), mock(FileParseGroupRepository.class), items, issues, mock(FileParseCheckpointRepository.class));
        var handler = mock(FileParseBusinessHandler.class);
        when(handler.handlerCode()).thenReturn("fake-invoice");
        when(handler.summaryProjection()).thenReturn(FileParseSummaryProjection.empty());
        when(handler.buildCandidates(org.mockito.ArgumentMatchers.any(FileParseCandidateContext.class)))
                .thenAnswer(invocation -> {
                    FileParseCandidateContext candidateContext = invocation.getArgument(0);
                    List<FileParseCandidateDraft> drafts = new ArrayList<>();
                    JsonNode documents = candidateContext.sourceCandidate().path("documents");
                    for (int index = 0; index < documents.size(); index++) {
                        drafts.add(new FileParseCandidateDraft(
                                "document",
                                candidateContext.identity().groupId(),
                                OBJECT_MAPPER.valueToTree(Map.of(
                                        "documents", List.of(documents.get(index).deepCopy()))),
                                "/documents/" + index,
                                candidateContext.identity().availableSourceReferences()
                        ));
                    }
                    return List.copyOf(drafts);
                });
        var build = new io.saasforge.fileparsing.adapter.capability.BuiltinBuildCandidateProcessor(
                OBJECT_MAPPER,
                new FileParseBusinessHandlerRegistry(List.of(handler))
        );
        var source = profileVersion();
        var stages = source.stageConfig().stream().map(stage -> stage.stageCode() == FileParseStageCode.BUILD_CANDIDATE
                ? new FileParseProfileDefinition.StageDefinition(stage.stageCode(), build.processorCode(), build.processorVersion(),
                    stage.routePolicyCode(), stage.weight(), false, Map.of()) : stage).toList();
        var version = new FileParseProfileVersion(source.profileVersionId(), source.profileId(), source.appId(), source.profileCode(),
                source.versionNo(), source.businessHandlerCode(), source.status(), source.inputPolicy(), stages, source.outputSchema(),
                source.qualityPolicy(), source.reviewPolicy(), source.retentionPolicy(), source.contentHash());
        var stagesToRun = new ArrayList<>(processors(new ArrayList<>()));
        stagesToRun.removeIf(stage -> stage.stageCode() == FileParseStageCode.BUILD_CANDIDATE || stage.stageCode() == FileParseStageCode.EXTRACT);
        var extract = org.mockito.Mockito.spy(processor(FileParseStageCode.EXTRACT, new ArrayList<>()));
        org.mockito.Mockito.doAnswer(invocation -> {
            FileParseProcessorContext context = invocation.getArgument(0);
            var payload = new LinkedHashMap<>(context.safeInputs());
            payload.put("normalizedCandidate", Map.of("documents", List.of(Map.of("direction", "invalid"), Map.of("direction", "valid"))));
            return FileParseProcessorResult.success(payload);
        }).when(extract).execute(org.mockito.ArgumentMatchers.any());
        stagesToRun.add(extract);
        stagesToRun.add(build);
        var orchestrator = new FileParsePipelineOrchestrator(new InMemoryFileParseProfileRepository(version), requests,
                new InMemoryFileParseStageReceiptRepository(), new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", Instant.parse("2026-08-23T16:15:00Z")),
                new FileParseProcessorRegistry(stagesToRun, Optional.empty()), basicExecutionPolicyRegistry(), Optional.empty(),
                loader, workspaceWriter(items, idSupplier(8101L, 8102L)), payloadJson(), candidateDigest(),
                idSupplier(9001L, 9002L, 9003L, 9004L, 9005L, 9006L, 9007L, 9100L), CLOCK, OBJECT_MAPPER, FileParseMetrics.noop()).withCompletionPublisher(fact -> { });
        assertThat(orchestrator.run(job()).requestStatus()).isEqualTo(FileParseRequestStatus.PARTIALLY_READY);
        assertThat(items.findByRequestId(7L, 1L, 301L)).extracting(FileParseCandidateItem::state)
                .containsExactly(FileParseCandidateItemState.FAILED, FileParseCandidateItemState.READY);
        assertThat(requests.candidateItemCount).isEqualTo(2);
        assertThat(orchestrator.run(job()).requestStatus()).isEqualTo(FileParseRequestStatus.PARTIALLY_READY);
        assertThat(items.findByRequestId(7L, 1L, 301L)).hasSize(2);
    }

    @Test
    void pipelineMarksRequestFailedWithoutRollingBackReceiptsWhenNoCandidateIsReady() {
        InMemoryFileParseRequestRepository requestRepository = new InMemoryFileParseRequestRepository(request());
        InMemoryFileParseCandidateItemRepository candidateItems = new InMemoryFileParseCandidateItemRepository();
        InMemoryFileParseStageReceiptRepository receiptRepository = new InMemoryFileParseStageReceiptRepository();
        InMemoryFileParseResultRepository resultRepository = new InMemoryFileParseResultRepository();
        FileParseStageWorkspaceLoader workspaceLoader = workspaceLoader(requestRepository, candidateItems);
        FileParseStageWorkspaceWriter workspaceWriter = workspaceWriter(candidateItems, idSupplier(8101L));
        List<FileParseStageProcessor> stageProcessors = new ArrayList<>(processors(new ArrayList<>()));
        stageProcessors.removeIf(processor -> processor.stageCode() == FileParseStageCode.EXTRACT);
        stageProcessors.add(failedCandidateProducingExtractProcessor());
        FileParsePipelineOrchestrator orchestrator = new FileParsePipelineOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion()),
                requestRepository,
                receiptRepository,
                resultRepository,
                artifactPort("https://files.example.test/internal/file-001", Instant.parse("2026-08-23T16:15:00Z")),
                new FileParseProcessorRegistry(stageProcessors, Optional.empty()),
                basicExecutionPolicyRegistry(),
                Optional.empty(),
                workspaceLoader,
                workspaceWriter,
                payloadJson(),
                candidateDigest(),
                idSupplier(9001L, 9002L, 9003L, 9004L, 9005L, 9006L, 9007L, 9100L),
                CLOCK,
                OBJECT_MAPPER,
                FileParseMetrics.noop()
        ).withCompletionPublisher(fact -> { });

        assertThatThrownBy(() -> orchestrator.run(job()))
                .isInstanceOf(FileParseStageFailedException.class)
                .hasMessageContaining("NO_READY_CANDIDATE_ITEM");

        assertThat(requestRepository.status).isEqualTo(FileParseRequestStatus.FAILED);
        assertThat(requestRepository.currentStageCode).isEqualTo(FileParseStageCode.BUILD_CANDIDATE);
        assertThat(requestRepository.candidateItemCount).isEqualTo(1);
        assertThat(candidateItems.findByRequestId(7L, 1L, 301L))
                .extracting(FileParseCandidateItem::state)
                .containsExactly(FileParseCandidateItemState.FAILED);
        assertThat(receiptRepository.receipts)
                .filteredOn(receipt -> receipt.stageCode() == FileParseStageCode.BUILD_CANDIDATE)
                .singleElement()
                .extracting(FileParseStageReceiptSnapshot::status)
                .isEqualTo(FileParseStageReceiptStatus.SUCCEEDED);
        assertThat(resultRepository.savedResult).isNotNull();
    }

    @Test
    void rejectsTerminalRequestStatusBeforeExecutingAnyStage() {
        InMemoryFileParseRequestRepository requestRepository = new InMemoryFileParseRequestRepository(request());
        requestRepository.status = FileParseRequestStatus.ACCEPTED;
        FileParsePipelineOrchestrator orchestrator = new FileParsePipelineOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion()),
                requestRepository,
                new InMemoryFileParseStageReceiptRepository(),
                new InMemoryFileParseResultRepository(),
                failingArtifactPort(),
                new FileParseProcessorRegistry(processors(new ArrayList<>()), Optional.empty()),
                payloadJson(),
                candidateDigest(),
                idSupplier(),
                CLOCK,
                OBJECT_MAPPER
        ).withCompletionPublisher(fact -> { });

        assertThatThrownBy(() -> orchestrator.run(job()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot run in status: ACCEPTED");
    }

    @Test
    void resumesPipelineAfterCallbackContinuation() {
        InMemoryFileParseRequestRepository requestRepository = new InMemoryFileParseRequestRepository(request());
        requestRepository.status = FileParseRequestStatus.WAITING_CALLBACK;
        InMemoryFileParseStageReceiptRepository receiptRepository = new InMemoryFileParseStageReceiptRepository();
        receiptRepository.save(succeededReceipt(FileParseStageCode.INPUT_VALIDATE, 1, "prior-output-digest"));
        FileParsePipelineOrchestrator orchestrator = standardOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion()),
                requestRepository,
                receiptRepository,
                new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", Instant.parse("2026-08-23T16:15:00Z")),
                new FileParseProcessorRegistry(processors(new ArrayList<>()), Optional.empty()),
                idSupplier(9001L, 9002L, 9003L, 9004L, 9005L, 9006L, 9007L, 9100L)
        );

        FileParsePipelineResult result = orchestrator.run(job());

        assertThat(result.completedStageCount()).isGreaterThan(0);
        assertThat(requestRepository.status).isEqualTo(FileParseRequestStatus.CANDIDATE_READY);
        assertThat(requestRepository.currentStageCode).isEqualTo(FileParseStageCode.BUILD_CANDIDATE);
        assertThat(receiptRepository.receipts.stream()
                .filter(receipt -> receipt.stageCode() == FileParseStageCode.PREPROCESS)
                .findFirst()
                .orElseThrow()
                .inputDigest()).isEqualTo("prior-output-digest");
    }

    @Test
    void recreatedOrchestratorRestoresLatestNormalizedOutputBeforeBusinessMatch() {
        InMemoryFileParseRequestRepository requests = new InMemoryFileParseRequestRepository(request());
        requests.status = FileParseRequestStatus.WAITING_CALLBACK;
        InMemoryFileParseStageReceiptRepository receipts = new InMemoryFileParseStageReceiptRepository();
        receipts.save(succeededReceipt(FileParseStageCode.INPUT_VALIDATE, 1, "validated"));
        receipts.save(succeededReceipt(FileParseStageCode.PREPROCESS, 2, "preprocessed"));
        receipts.save(succeededReceipt(FileParseStageCode.EXTRACT, 3, "extracted"));
        receipts.save(succeededReceipt(FileParseStageCode.NORMALIZE, 4, "normalized"));
        List<FileParseStageCode> executed = new ArrayList<>();
        List<FileParseStageProcessor> stageProcessors = new ArrayList<>(processors(executed));
        FileParseStageProcessor delegate = stageProcessors.stream()
                .filter(processor -> processor.stageCode() == FileParseStageCode.BUSINESS_MATCH)
                .findFirst()
                .orElseThrow();
        stageProcessors.remove(delegate);
        stageProcessors.add(new FileParseStageProcessor() {
            @Override
            public FileParseProcessorDescriptor descriptor() {
                return delegate.descriptor();
            }

            @Override
            public long maximumInputBytes() {
                return delegate.maximumInputBytes();
            }

            @Override
            public long maximumOutputBytes() {
                return delegate.maximumOutputBytes();
            }

            @Override
            public FileParseProcessorResult execute(FileParseProcessorContext context) {
                assertThat(context.safeInputs()).containsEntry(
                        "normalizedCandidate", Map.of("phase", "normalize"));
                assertThat(context.safeInputs()).doesNotContainKey("extractedCandidate");
                return delegate.execute(context);
            }
        });
        FileParsePipelineOrchestrator recreated = standardOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion()),
                requests,
                receipts,
                new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", CLOCK.instant().plusSeconds(300)),
                new FileParseProcessorRegistry(stageProcessors, Optional.empty()),
                idSupplier(9001L, 9002L, 9003L, 9100L)
        );

        assertThat(recreated.run(job()).requestStatus()).isEqualTo(FileParseRequestStatus.CANDIDATE_READY);
        assertThat(executed).containsExactly(
                FileParseStageCode.BUSINESS_MATCH,
                FileParseStageCode.BUSINESS_VALIDATE,
                FileParseStageCode.BUILD_CANDIDATE
        );
    }

    @Test
    void rejectsOrdinaryRunWhileConfirmationCheckpointIsStillActive() {
        InMemoryFileParseRequestRepository requestRepository = new InMemoryFileParseRequestRepository(request());
        requestRepository.status = FileParseRequestStatus.WAITING_CONFIRMATION;
        requestRepository.activeCheckpointId = 8201L;
        FileParsePipelineOrchestrator orchestrator = new FileParsePipelineOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion()),
                requestRepository,
                new InMemoryFileParseStageReceiptRepository(),
                new InMemoryFileParseResultRepository(),
                failingArtifactPort(),
                new FileParseProcessorRegistry(processors(new ArrayList<>()), Optional.empty()),
                payloadJson(),
                candidateDigest(),
                idSupplier(),
                CLOCK,
                OBJECT_MAPPER
        ).withCompletionPublisher(fact -> { });

        assertThatThrownBy(() -> orchestrator.run(job()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("WAITING_CONFIRMATION");
    }

    @Test
    void returnsExistingResultForPartiallyReadyRequest() {
        InMemoryFileParseRequestRepository requestRepository = new InMemoryFileParseRequestRepository(request());
        requestRepository.status = FileParseRequestStatus.PARTIALLY_READY;
        InMemoryFileParseResultRepository resultRepository = new InMemoryFileParseResultRepository();
        resultRepository.savedResult = existingResultSnapshot();
        FileParsePipelineOrchestrator orchestrator = new FileParsePipelineOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion()),
                requestRepository,
                new InMemoryFileParseStageReceiptRepository(),
                resultRepository,
                failingArtifactPort(),
                new FileParseProcessorRegistry(processors(new ArrayList<>()), Optional.empty()),
                payloadJson(),
                candidateDigest(),
                idSupplier(),
                CLOCK,
                OBJECT_MAPPER
        ).withCompletionPublisher(fact -> { });

        FileParsePipelineResult result = orchestrator.run(job());

        assertThat(result.requestStatus()).isEqualTo(FileParseRequestStatus.PARTIALLY_READY);
        assertThat(result.resultId()).isEqualTo(9100L);
    }

    @Test
    void waitingConfirmationOutcomeStopsPipelineAndMarksRequestWaitingConfirmation() {
        InMemoryFileParseRequestRepository requestRepository = new InMemoryFileParseRequestRepository(request());
        InMemoryFileParseCandidateItemRepository candidateItems = new InMemoryFileParseCandidateItemRepository();
        InMemoryFileParseArtifactRepository artifactRepository = new InMemoryFileParseArtifactRepository();
        InMemoryFileParseGroupRepository groupRepository = new InMemoryFileParseGroupRepository();
        InMemoryFileParseStageReceiptRepository receiptRepository = new InMemoryFileParseStageReceiptRepository();
        List<FileParseStageProcessor> stageProcessors = new ArrayList<>(processors(new ArrayList<>()));
        stageProcessors.removeIf(processor -> processor.stageCode() == FileParseStageCode.PREPROCESS);
        stageProcessors.add(waitingConfirmationPreprocessProcessor());
        FileParsePipelineOrchestrator orchestrator = new FileParsePipelineOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion()),
                requestRepository,
                receiptRepository,
                new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", Instant.parse("2026-08-23T16:15:00Z")),
                new FileParseProcessorRegistry(stageProcessors, Optional.empty()),
                basicExecutionPolicyRegistry(),
                Optional.empty(),
                workspaceLoader(requestRepository, artifactRepository, groupRepository, candidateItems),
                workspaceWriter(artifactRepository, groupRepository, candidateItems, idSupplier(8201L, 8202L, 8203L)),
                payloadJson(),
                candidateDigest(),
                idSupplier(9001L, 9002L, 9003L),
                CLOCK,
                OBJECT_MAPPER,
                FileParseMetrics.noop()
        ).withCompletionPublisher(fact -> { });

        FileParsePipelineResult result = orchestrator.run(job());

        assertThat(requestRepository.status).isEqualTo(FileParseRequestStatus.WAITING_CONFIRMATION);
        assertThat(result.requestStatus()).isEqualTo(FileParseRequestStatus.WAITING_CONFIRMATION);
        assertThat(requestRepository.currentStageCode).isEqualTo(FileParseStageCode.PREPROCESS);
        assertThat(requestRepository.activeCheckpointId).isEqualTo(8203L);
        assertThat(requestRepository.artifactCount).isEqualTo(1);
        assertThat(requestRepository.groupCount).isEqualTo(1);
        assertThat(requestRepository.candidateItemCount).isZero();
        assertThat(result.checkpointId()).isEqualTo(8203L);
        assertThat(result.completedStageCount()).isEqualTo(1);
        assertThat(receiptRepository.receipts)
                .extracting(FileParseStageReceiptSnapshot::stageCode)
                .containsExactly(FileParseStageCode.INPUT_VALIDATE, FileParseStageCode.PREPROCESS);
        assertThat(receiptRepository.receipts.getLast().outputArtifactRefs())
                .containsEntry("checkpointId", "8203");
        assertThat(receiptRepository.receipts.getLast().status())
                .isEqualTo(FileParseStageReceiptStatus.WAITING_CONFIRMATION);
    }

    @Test
    void failedStageOutcomeSavesFailedReceiptBeforeFailingPipeline() {
        InMemoryFileParseStageReceiptRepository receiptRepository = new InMemoryFileParseStageReceiptRepository();
        List<FileParseStageProcessor> stageProcessors = new ArrayList<>(processors(new ArrayList<>()));
        stageProcessors.removeIf(processor -> processor.stageCode() == FileParseStageCode.PREPROCESS);
        stageProcessors.add(failedOutcomeProcessor(FileParseStageCode.PREPROCESS));
        FileParsePipelineOrchestrator orchestrator = new FileParsePipelineOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion()),
                new InMemoryFileParseRequestRepository(request()),
                receiptRepository,
                new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", Instant.parse("2026-08-23T16:15:00Z")),
                new FileParseProcessorRegistry(stageProcessors, Optional.empty()),
                payloadJson(),
                candidateDigest(),
                idSupplier(9001L, 9002L, 9003L, 9004L, 9005L, 9006L, 9007L, 9100L),
                CLOCK,
                OBJECT_MAPPER
        ).withCompletionPublisher(fact -> { });

        assertThatThrownBy(() -> orchestrator.run(job()))
                .isInstanceOfSatisfying(FileParseStageFailedException.class, failure -> {
                    assertThat(failure).hasMessageContaining("file parse stage failed: PREPROCESS: PROVIDER_UNAVAILABLE");
                    assertThat(failure.retryable()).isTrue();
                });

        assertThat(receiptRepository.receipts)
                .extracting(FileParseStageReceiptSnapshot::stageCode)
                .containsExactly(FileParseStageCode.INPUT_VALIDATE, FileParseStageCode.PREPROCESS);
        assertThat(receiptRepository.receipts.getLast().status())
                .isEqualTo(FileParseStageReceiptStatus.FAILED);
        assertThat(receiptRepository.receipts.getLast().errorCode()).isEqualTo("PROVIDER_UNAVAILABLE");
        assertThat(receiptRepository.receipts.getLast().retryable()).isTrue();
        assertThat(receiptRepository.receipts.getLast().safeMetrics())
                .containsEntry("outcome", "FAILED");
    }

    @Test
    void processorExceptionSavesFailedReceiptWithSafeErrorCodeBeforeFailingPipeline() {
        InMemoryFileParseStageReceiptRepository receiptRepository = new InMemoryFileParseStageReceiptRepository();
        FileParsePipelineOrchestrator orchestrator = new FileParsePipelineOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion()),
                new InMemoryFileParseRequestRepository(request()),
                receiptRepository,
                new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", Instant.parse("2026-08-23T16:15:00Z")),
                new FileParseProcessorRegistry(
                        List.of(throwingProcessor(FileParseStageCode.INPUT_VALIDATE, "AI_PROVIDER_HTTP_400")),
                        Optional.empty()
                ),
                payloadJson(),
                candidateDigest(),
                idSupplier(9001L),
                CLOCK,
                OBJECT_MAPPER
        ).withCompletionPublisher(fact -> { });

        assertThatThrownBy(() -> orchestrator.run(job()))
                .isInstanceOf(FileParseStageFailedException.class)
                .hasMessageContaining("file parse stage failed: INPUT_VALIDATE: AI_PROVIDER_HTTP_400");

        assertThat(receiptRepository.receipts)
                .extracting(FileParseStageReceiptSnapshot::stageCode)
                .containsExactly(FileParseStageCode.INPUT_VALIDATE);
        FileParseStageReceiptSnapshot failedReceipt = receiptRepository.receipts.getLast();
        assertThat(failedReceipt.status()).isEqualTo(FileParseStageReceiptStatus.FAILED);
        assertThat(failedReceipt.retryable()).isFalse();
        assertThat(failedReceipt.safeMetrics())
                .containsEntry("outcome", "FAILED")
                .containsEntry("errorCode", "AI_PROVIDER_HTTP_400")
                .containsEntry("errorMessage", "AI_PROVIDER_HTTP_400");
    }

    @Test
    void retryableProcessorExceptionPreservesRetryabilityInReceiptAndPipelineFailure() {
        InMemoryFileParseStageReceiptRepository receiptRepository = new InMemoryFileParseStageReceiptRepository();
        Instant retryAt = CLOCK.instant().plusSeconds(30);
        FileParsePipelineOrchestrator orchestrator = new FileParsePipelineOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion()),
                new InMemoryFileParseRequestRepository(request()),
                receiptRepository,
                new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", Instant.parse("2026-08-23T16:15:00Z")),
                new FileParseProcessorRegistry(
                        List.of(throwingProcessor(FileParseStageCode.INPUT_VALIDATE,
                                new FileParseStageExecutionException("AI_PROVIDER_TIMEOUT", true, retryAt))),
                        Optional.empty()
                ),
                payloadJson(),
                candidateDigest(),
                idSupplier(9001L),
                CLOCK,
                OBJECT_MAPPER
        ).withCompletionPublisher(fact -> { });

        assertThatThrownBy(() -> orchestrator.run(job()))
                .isInstanceOfSatisfying(FileParseStageFailedException.class, failure -> {
                    assertThat(failure).hasMessageContaining("AI_PROVIDER_TIMEOUT");
                    assertThat(failure.retryable()).isTrue();
                    assertThat(failure.retryAt()).isEqualTo(retryAt);
                });

        FileParseStageReceiptSnapshot failedReceipt = receiptRepository.receipts.getLast();
        assertThat(failedReceipt.errorCode()).isEqualTo("AI_PROVIDER_TIMEOUT");
        assertThat(failedReceipt.retryable()).isTrue();
    }

    @Test
    void schemaFailureDetailsSurviveInFailedReceipt() {
        InMemoryFileParseStageReceiptRepository receiptRepository = new InMemoryFileParseStageReceiptRepository();
        FileParsePipelineOrchestrator orchestrator = new FileParsePipelineOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion()),
                new InMemoryFileParseRequestRepository(request()),
                receiptRepository,
                new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", Instant.parse("2026-08-23T16:15:00Z")),
                new FileParseProcessorRegistry(
                        List.of(throwingProcessor(FileParseStageCode.INPUT_VALIDATE, new io.saasforge.fileparsing.core.stage.FileParseOutputValidationException(
                                "AI_FINAL_OUTPUT_SCHEMA_INVALID", List.of(Map.of("schemaPath", "/properties/direction/enum", "keyword", "enum"))))),
                        Optional.empty()
                ),
                payloadJson(),
                candidateDigest(),
                idSupplier(9001L),
                CLOCK,
                OBJECT_MAPPER
        ).withCompletionPublisher(fact -> { });

        assertThatThrownBy(() -> orchestrator.run(job()))
                .isInstanceOf(FileParseStageFailedException.class)
                .hasMessageContaining("file parse stage failed: INPUT_VALIDATE: AI_FINAL_OUTPUT_SCHEMA_INVALID");

        assertThat(receiptRepository.receipts)
                .extracting(FileParseStageReceiptSnapshot::stageCode)
                .containsExactly(FileParseStageCode.INPUT_VALIDATE);
        FileParseStageReceiptSnapshot failedReceipt = receiptRepository.receipts.getLast();
        assertThat(failedReceipt.safeMetrics().get("validationIssues"))
                .isEqualTo(List.of(Map.of("schemaPath", "/properties/direction/enum", "keyword", "enum")));
        assertThat(failedReceipt.status()).isEqualTo(FileParseStageReceiptStatus.FAILED);
        assertThat(failedReceipt.retryable()).isFalse();
        assertThat(failedReceipt.safeMetrics())
                .containsEntry("outcome", "FAILED")
                .containsEntry("errorCode", "AI_FINAL_OUTPUT_SCHEMA_INVALID")
                .containsEntry("errorMessage", "AI_FINAL_OUTPUT_SCHEMA_INVALID");
    }

    @Test
    void pipelineExecutionDoesNotHoldOneTransactionAcrossExternalStages() throws Exception {
        Transactional transactional = FileParsePipelineOrchestrator.class
                .getMethod("run", AsyncJob.class)
                .getAnnotation(Transactional.class);

        assertThat(transactional.propagation()).isEqualTo(org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED);
    }

    @Test
    void resumesPipelineAfterConfirmedCheckpointContinuation() {
        InMemoryFileParseRequestRepository requestRepository = new InMemoryFileParseRequestRepository(request());
        requestRepository.status = FileParseRequestStatus.PROCESSING;
        requestRepository.currentStageCode = FileParseStageCode.PREPROCESS;
        requestRepository.activeCheckpointId = null;
        InMemoryFileParseStageReceiptRepository receiptRepository = new InMemoryFileParseStageReceiptRepository();
        receiptRepository.save(succeededReceipt(FileParseStageCode.INPUT_VALIDATE, 1, "input-validated-digest"));
        receiptRepository.save(waitingConfirmationReceipt(FileParseStageCode.PREPROCESS, 2, "preprocess-confirmed-digest"));
        List<FileParseStageCode> executed = new ArrayList<>();
        FileParsePipelineOrchestrator orchestrator = standardOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion()),
                requestRepository,
                receiptRepository,
                new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", Instant.parse("2026-08-23T16:15:00Z")),
                new FileParseProcessorRegistry(processors(executed), Optional.empty()),
                idSupplier(9001L, 9002L, 9003L, 9004L, 9005L, 9100L)
        );

        FileParsePipelineResult result = orchestrator.run(job());

        assertThat(result.requestStatus()).isEqualTo(FileParseRequestStatus.CANDIDATE_READY);
        assertThat(requestRepository.status).isEqualTo(FileParseRequestStatus.CANDIDATE_READY);
        assertThat(executed).containsExactly(
                FileParseStageCode.EXTRACT,
                FileParseStageCode.NORMALIZE,
                FileParseStageCode.BUSINESS_MATCH,
                FileParseStageCode.BUSINESS_VALIDATE,
                FileParseStageCode.BUILD_CANDIDATE
        );
        assertThat(receiptRepository.receipts.stream()
                .filter(receipt -> receipt.stageCode() == FileParseStageCode.EXTRACT)
                .findFirst()
                .orElseThrow()
                .inputDigest()).isEqualTo("preprocess-confirmed-digest");
    }

    @Test
    void executesSevenStagesPersistsPlaintextCandidateAndMarksRequestReady() {
        InMemoryFileParseProfileRepository profileRepository = new InMemoryFileParseProfileRepository(profileVersion());
        InMemoryFileParseRequestRepository requestRepository = new InMemoryFileParseRequestRepository(request());
        InMemoryFileParseStageReceiptRepository receiptRepository = new InMemoryFileParseStageReceiptRepository();
        InMemoryFileParseResultRepository resultRepository = new InMemoryFileParseResultRepository();
        List<FileParseStageCode> executed = new ArrayList<>();
        FileParsePipelineOrchestrator orchestrator = standardOrchestrator(
                profileRepository,
                requestRepository,
                receiptRepository,
                resultRepository,
                artifactPort("https://files.example.test/internal/file-001", Instant.parse("2026-08-23T16:15:00Z")),
                new FileParseProcessorRegistry(processors(executed), Optional.empty()),
                idSupplier(9001L, 9002L, 9003L, 9004L, 9005L, 9006L, 9007L, 9100L)
        );

        FileParsePipelineResult result = orchestrator.run(job());

        assertThat(executed).containsExactlyElementsOf(pipelineStages());
        assertThat(receiptRepository.receipts)
                .extracting(FileParseStageReceiptSnapshot::stageCode)
                .containsExactlyElementsOf(pipelineStages());
        assertThat(receiptRepository.receipts)
                .allSatisfy(receipt -> {
                    assertThat(receipt.status()).isEqualTo(FileParseStageReceiptStatus.SUCCEEDED);
                    assertThat(receipt.outputArtifactRefs()).doesNotContainKey("candidate");
                    assertThat(receipt.safeMetrics()).doesNotContainKey("candidate");
                });
        assertThat(receiptRepository.receipts.getFirst().inputArtifactRefs())
                .containsKey("INPUT");
        @SuppressWarnings("unchecked")
        Map<String, Object> inputArtifact = (Map<String, Object>) receiptRepository.receipts.getFirst()
                .inputArtifactRefs()
                .get("INPUT");
        assertThat(inputArtifact)
                .containsEntry("fileCode", "file-001")
                .containsEntry("artifactRole", "INPUT")
                .containsEntry("contentType", "image/png")
                .containsEntry("sizeBytes", 512L)
                .containsEntry("checksumSha256", INPUT_DIGEST)
                .doesNotContainKeys("filename", "processingUrl");
        assertThat(result.requestId()).isEqualTo(301L);
        assertThat(result.resultId()).isEqualTo(9100L);
        assertThat(result.qualityScore()).isEqualTo(96);
        assertThat(result.issueCount()).isZero();
        assertThat(result.safeSummary())
                .containsEntry("requestId", "301")
                .containsEntry("resultId", "9100")
                .containsEntry("qualityScore", 96)
                .containsEntry("issueCount", 0)
                .doesNotContainKeys("companyName", "invoiceNo");
        assertThat(requestRepository.status).isEqualTo(FileParseRequestStatus.CANDIDATE_READY);

        FileParseResultSnapshot saved = resultRepository.savedResult;
        assertThat(saved).isNotNull();
        assertThat(saved.candidateDigest()).isEqualTo(result.candidateDigest());
        assertThat(saved.qualityScore()).isEqualTo(96);
        assertThat(saved.candidateCount()).isOne();
        assertThat(saved.safeSummary())
                .containsEntry("candidateDigest", result.candidateDigest())
                .doesNotContainKeys("candidate", "candidateItems", "invoiceNo", "companyName");
    }

    @Test
    void returnsExistingCandidateReadyResultWithoutRepeatingStages() {
        InMemoryFileParseProfileRepository profileRepository = new InMemoryFileParseProfileRepository(profileVersion());
        InMemoryFileParseRequestRepository requestRepository = new InMemoryFileParseRequestRepository(request());
        requestRepository.status = FileParseRequestStatus.CANDIDATE_READY;
        InMemoryFileParseStageReceiptRepository receiptRepository = new InMemoryFileParseStageReceiptRepository();
        InMemoryFileParseResultRepository resultRepository = new InMemoryFileParseResultRepository();
        resultRepository.savedResult = existingResultSnapshot();
        List<FileParseStageCode> executed = new ArrayList<>();
        FileParsePipelineOrchestrator orchestrator = new FileParsePipelineOrchestrator(
                profileRepository,
                requestRepository,
                receiptRepository,
                resultRepository,
                failingArtifactPort(),
                new FileParseProcessorRegistry(processors(executed), Optional.empty()),
                payloadJson(),
                candidateDigest(),
                idSupplier(),
                CLOCK,
                OBJECT_MAPPER
        ).withCompletionPublisher(fact -> { });

        FileParsePipelineResult result = orchestrator.run(job());

        assertThat(result.resultId()).isEqualTo(9100L);
        assertThat(result.candidateDigest()).isEqualTo(resultRepository.savedResult.candidateDigest());
        assertThat(executed).isEmpty();
        assertThat(receiptRepository.receipts).isEmpty();
    }

    @Test
    void recordsOneLowCardinalityMetricForEachSuccessfulStage() {
        RecordingFileParseMetrics metrics = new RecordingFileParseMetrics();
        FileParsePipelineOrchestrator orchestrator = standardOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion()),
                new InMemoryFileParseRequestRepository(request()),
                new InMemoryFileParseStageReceiptRepository(),
                new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", Instant.parse("2026-08-23T16:15:00Z")),
                new FileParseProcessorRegistry(processors(new ArrayList<>()), Optional.empty()),
                basicExecutionPolicyRegistry(), Optional.empty(),
                idSupplier(9001L, 9002L, 9003L, 9004L, 9005L, 9006L, 9007L, 9100L),
                metrics,
                new FileParseBusinessHandlerRegistry(List.of())
        );

        orchestrator.run(job());

        assertThat(metrics.records)
                .extracting(StageMetric::profileCode)
                .containsOnly("fake-invoice-v1");
        assertThat(metrics.records)
                .extracting(StageMetric::stageCode)
                .containsExactlyElementsOf(pipelineStages());
        assertThat(metrics.records)
                .allSatisfy(record -> {
                    assertThat(record.target()).isEqualTo(FileParseExecutionTarget.IN_PROCESS);
                    assertThat(record.outcome()).isEqualTo(FileParseStageOutcome.SUCCEEDED);
                    assertThat(record.errorClass()).isEqualTo("none");
                    assertThat(record.duration().isNegative()).isFalse();
                });
    }

    @Test
    void executesStageThroughSandboxWhenRoutePolicySelectsSandboxTarget() {
        InMemoryFileParseStageReceiptRepository receiptRepository = new InMemoryFileParseStageReceiptRepository();
        List<FileParseStageCode> inProcessStages = new ArrayList<>();
        List<FileParseProcessorContext> sandboxContexts = new ArrayList<>();
        FileParsePipelineOrchestrator orchestrator = standardOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion(Map.of(
                        FileParseStageCode.INPUT_VALIDATE, "sandbox-only-v1"
                ))),
                new InMemoryFileParseRequestRepository(request()),
                receiptRepository,
                new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", Instant.parse("2026-08-23T16:15:00Z")),
                new FileParseProcessorRegistry(
                        processors(inProcessStages, Map.of(
                                FileParseStageCode.INPUT_VALIDATE, Set.of(FileParseExecutionTarget.SANDBOX)
                        )),
                        Optional.of(context -> {
                            sandboxContexts.add(context);
                            assertThat(context.stageCode()).isEqualTo(FileParseStageCode.INPUT_VALIDATE);
                            Map<String, Object> next = new LinkedHashMap<>(context.safeInputs());
                            next.put("input_validate", true);
                            next.put("sandboxValidated", true);
                            return FileParseProcessorResult.success(next);
                        })
                ),
                idSupplier(9001L, 9002L, 9003L, 9004L, 9005L, 9006L, 9007L, 9100L)
        );

        orchestrator.run(job());

        assertThat(sandboxContexts).hasSize(1);
        assertThat(inProcessStages)
                .doesNotContain(FileParseStageCode.INPUT_VALIDATE)
                .containsExactlyElementsOf(pipelineStages().stream()
                        .filter(stage -> stage != FileParseStageCode.INPUT_VALIDATE)
                        .toList());
        assertThat(receiptRepository.receipts)
                .extracting(FileParseStageReceiptSnapshot::executionTarget)
                .startsWith(FileParseExecutionTarget.SANDBOX)
                .contains(FileParseExecutionTarget.IN_PROCESS);
    }

    @Test
    void recordsManagedFunctionTargetFailureWhenExecutorIsUnavailable() {
        RecordingFileParseMetrics metrics = new RecordingFileParseMetrics();
        FileParsePipelineOrchestrator orchestrator = new FileParsePipelineOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion(Map.of(
                        FileParseStageCode.PREPROCESS, "managed-function-only-v1"
                ))),
                new InMemoryFileParseRequestRepository(request()),
                new InMemoryFileParseStageReceiptRepository(),
                new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", Instant.parse("2026-08-23T16:15:00Z")),
                new FileParseProcessorRegistry(
                        processors(new ArrayList<>(), Map.of(
                                FileParseStageCode.PREPROCESS, Set.of(FileParseExecutionTarget.MANAGED_FUNCTION)
                        )),
                        Optional.empty()
                ),
                payloadJson(),
                candidateDigest(),
                idSupplier(9001L, 9002L),
                CLOCK,
                OBJECT_MAPPER,
                metrics
        ).withCompletionPublisher(fact -> { });

        assertThatThrownBy(() -> orchestrator.run(job()))
                .isInstanceOf(FileParseStageFailedException.class)
                .hasMessageContaining("file parse stage failed: PREPROCESS: FILE_PARSE_STAGE_EXCEPTION")
                .hasRootCauseMessage("file parse managed-function stage executor is unavailable");

        assertThat(metrics.records).hasSize(2);
        StageMetric failed = metrics.records.getLast();
        assertThat(failed.stageCode()).isEqualTo(FileParseStageCode.PREPROCESS);
        assertThat(failed.target()).isEqualTo(FileParseExecutionTarget.MANAGED_FUNCTION);
        assertThat(failed.outcome()).isEqualTo(FileParseStageOutcome.FAILED);
    }

    @Test
    void executesStageThroughManagedFunctionWhenRoutePolicySelectsManagedFunctionTarget() {
        InMemoryFileParseStageReceiptRepository receiptRepository = new InMemoryFileParseStageReceiptRepository();
        List<FileParseStageCode> inProcessStages = new ArrayList<>();
        List<FileParseProcessorContext> managedFunctionContexts = new ArrayList<>();
        ManagedFunctionStageExecutorPort managedFunctionExecutor = context -> {
            managedFunctionContexts.add(context);
            assertThat(context.stageCode()).isEqualTo(FileParseStageCode.PREPROCESS);
            Map<String, Object> next = new LinkedHashMap<>(context.safeInputs());
            next.put("preprocess", true);
            next.put("managedFunctionPreprocessed", true);
            return FileParseProcessorResult.success(next);
        };
        FileParsePipelineOrchestrator orchestrator = standardOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion(Map.of(
                        FileParseStageCode.PREPROCESS, "managed-function-only-v1"
                ))),
                new InMemoryFileParseRequestRepository(request()),
                receiptRepository,
                new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", Instant.parse("2026-08-23T16:15:00Z")),
                new FileParseProcessorRegistry(
                        processors(inProcessStages, Map.of(
                                FileParseStageCode.PREPROCESS, Set.of(FileParseExecutionTarget.MANAGED_FUNCTION)
                        )),
                        Optional.empty()
                ),
                basicExecutionPolicyRegistry(),
                Optional.of(managedFunctionExecutor),
                idSupplier(9001L, 9002L, 9003L, 9004L, 9005L, 9006L, 9007L, 9100L),
                FileParseMetrics.noop(),
                new FileParseBusinessHandlerRegistry(List.of())
        );

        orchestrator.run(job());

        assertThat(managedFunctionContexts).hasSize(1);
        assertThat(inProcessStages)
                .doesNotContain(FileParseStageCode.PREPROCESS)
                .containsExactlyElementsOf(pipelineStages().stream()
                        .filter(stage -> stage != FileParseStageCode.PREPROCESS)
                        .toList());
        assertThat(receiptRepository.receipts)
                .extracting(FileParseStageReceiptSnapshot::executionTarget)
                .contains(FileParseExecutionTarget.MANAGED_FUNCTION);
    }

    @Test
    void passesProfileStageParametersToInProcessProcessorContext() {
        List<FileParseStageCode> inProcessStages = new ArrayList<>();
        List<Map<String, Object>> observedParameters = new ArrayList<>();
        List<FileParseStageProcessor> stageProcessors = new ArrayList<>(processors(inProcessStages));
        stageProcessors.removeIf(processor -> processor.stageCode() == FileParseStageCode.PREPROCESS);
        stageProcessors.add(observingProcessor(FileParseStageCode.PREPROCESS, observedParameters));
        FileParsePipelineOrchestrator orchestrator = standardOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion(
                        Map.of(),
                        Map.of(FileParseStageCode.PREPROCESS, Map.of(
                                "localPdfRenderingEnabled", false,
                                "maxImageWidth", 640
                        ))
                )),
                new InMemoryFileParseRequestRepository(request()),
                new InMemoryFileParseStageReceiptRepository(),
                new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", Instant.parse("2026-08-23T16:15:00Z")),
                new FileParseProcessorRegistry(stageProcessors, Optional.empty()),
                basicExecutionPolicyRegistry(),
                Optional.empty(),
                idSupplier(9001L, 9002L, 9003L, 9004L, 9005L, 9006L, 9007L, 9100L),
                FileParseMetrics.noop(),
                new FileParseBusinessHandlerRegistry(List.of())
        );

        orchestrator.run(job());

        assertThat(observedParameters).singleElement().satisfies(parameters ->
                assertThat(parameters)
                        .containsEntry("localPdfRenderingEnabled", false)
                        .containsEntry("maxImageWidth", 640));
    }

    @Test
    void configuredAsyncManagedFunctionStageReturnsPreparationWithoutReceiptUploadOrNetworkWork() {
        InMemoryFileParseStageReceiptRepository receiptRepository = new InMemoryFileParseStageReceiptRepository();
        List<FileParseStageCode> inProcessStages = new ArrayList<>();
        InMemoryFileParseRequestRepository requestRepository = new InMemoryFileParseRequestRepository(request());
        FileParsePipelineOrchestrator orchestrator = new FileParsePipelineOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion(
                        Map.of(FileParseStageCode.PREPROCESS, "managed-function-auto-v1"),
                        Map.of(FileParseStageCode.PREPROCESS, Map.of(
                                "invocationMode", "ASYNC",
                                "localPdfRenderingEnabled", false,
                                "maxImageWidth", 640
                        ))
                )),
                requestRepository,
                receiptRepository,
                new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", Instant.parse("2026-08-23T16:15:00Z")),
                new FileParseProcessorRegistry(
                        processors(inProcessStages, Map.of(
                                FileParseStageCode.PREPROCESS, Set.of(FileParseExecutionTarget.MANAGED_FUNCTION)
                        )),
                        Optional.empty()
                ),
                new FileParseExecutionPolicyRegistry(List.of(
                        new FixedTargetFileParseExecutionPolicy("local-only-v1", FileParseExecutionTarget.IN_PROCESS),
                        new ManagedFunctionFileParseExecutionPolicy()
                )),
                Optional.empty(),
                payloadJson(),
                candidateDigest(),
                idSupplier(9001L),
                CLOCK,
                OBJECT_MAPPER,
                FileParseMetrics.noop()
        ).withCompletionPublisher(fact -> { });

        assertThatThrownBy(() -> orchestrator.run(job()))
                .isInstanceOf(FileParseRemoteStageAwaitingCallback.class)
                .satisfies(error -> {
                    FileParseRemoteStageAwaitingCallback waiting =
                            (FileParseRemoteStageAwaitingCallback) error;
                    assertThat(waiting.resultPayload()).containsEntry("stageCode", "PREPROCESS");
                    assertThat(waiting.resultPayload()).containsEntry("stageAttempt", 1);
                    assertThat(waiting.preparation().preparationCode()).isEqualTo("file_parse_stage");
                    assertThat(waiting.preparation().safePayload()).containsEntry("stageCode", "PREPROCESS");
                    assertThat(waiting.preparation().safePayload()).containsKey("file");
                    assertThat(objectMap(waiting.preparation().safePayload().get("safeParameters")))
                            .containsEntry("functionCode", "file-parse.document-preprocess-v1")
                            .containsEntry("invocationMode", "ASYNC")
                            .containsEntry("maximumPages", 1)
                            .containsEntry("maximumBytes", 1_048_576L)
                            .containsEntry("localPdfRenderingEnabled", false)
                            .containsEntry("maxImageWidth", 640);
                    assertNoAuthorizationMaterial(waiting.resultPayload());
                    assertNoAuthorizationMaterial(waiting.preparation().safePayload());
                });

        assertThat(receiptRepository.receipts)
                .extracting(FileParseStageReceiptSnapshot::stageCode)
                .doesNotContain(FileParseStageCode.PREPROCESS);
        assertThat(inProcessStages).containsExactly(FileParseStageCode.INPUT_VALIDATE);
        assertThat(requestRepository.status).isEqualTo(FileParseRequestStatus.PROCESSING);
        assertThat(requestRepository.currentStageCode).isEqualTo(FileParseStageCode.INPUT_VALIDATE);
    }

    @Test
    void asyncManagedFunctionPreparationUsesWorkspaceArtifactsAndDigestForProcessorInputRoles() {
        InMemoryFileParseRequestRepository requestRepository = new InMemoryFileParseRequestRepository(request());
        InMemoryFileParseStageReceiptRepository receiptRepository = new InMemoryFileParseStageReceiptRepository();
        InMemoryFileParseArtifactRepository artifactRepository = new InMemoryFileParseArtifactRepository();
        InMemoryFileParseCandidateItemRepository candidateItems = new InMemoryFileParseCandidateItemRepository();
        List<FileParseStageCode> inProcessStages = new ArrayList<>();
        List<FileParseStageProcessor> stageProcessors = new ArrayList<>(processors(inProcessStages));
        stageProcessors.removeIf(processor -> processor.stageCode() == FileParseStageCode.PREPROCESS
                || processor.stageCode() == FileParseStageCode.EXTRACT);
        stageProcessors.add(twoPagePreprocessProcessor());
        stageProcessors.add(remoteExtractProcessorForPreprocessedPages());
        FileParsePipelineOrchestrator orchestrator = new FileParsePipelineOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion(
                        Map.of(FileParseStageCode.EXTRACT, "managed-function-auto-v1"),
                        Map.of(FileParseStageCode.EXTRACT, Map.of(
                                "invocationMode", "ASYNC",
                                "remoteOutputArtifactRoles", List.of("EXTRACTED_JSON")
                        ))
                )),
                requestRepository,
                receiptRepository,
                new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", Instant.parse("2026-08-23T16:15:00Z")),
                new FileParseProcessorRegistry(stageProcessors, Optional.empty()),
                new FileParseExecutionPolicyRegistry(List.of(
                        new FixedTargetFileParseExecutionPolicy("local-only-v1", FileParseExecutionTarget.IN_PROCESS),
                        new ManagedFunctionFileParseExecutionPolicy()
                )),
                Optional.empty(),
                workspaceLoader(requestRepository, artifactRepository, candidateItems),
                workspaceWriter(artifactRepository, candidateItems, idSupplier(8101L, 8102L)),
                payloadJson(),
                candidateDigest(),
                idSupplier(9001L, 9002L),
                CLOCK,
                OBJECT_MAPPER,
                FileParseMetrics.noop()
        ).withCompletionPublisher(fact -> { });

        assertThatThrownBy(() -> orchestrator.run(job()))
                .isInstanceOf(FileParseRemoteStageAwaitingCallback.class)
                .satisfies(error -> {
                    FileParseRemoteStageAwaitingCallback waiting =
                            (FileParseRemoteStageAwaitingCallback) error;
                    Map<String, Object> safePayload = waiting.preparation().safePayload();
                    assertThat(safePayload)
                            .containsEntry("stageCode", "EXTRACT")
                            .containsEntry("inputDigest",
                                    "0857e3ab2dfef898ede6eaec0928dec654fdaf4f177efb3e6cfc98329ae7441e");
                    assertThat(safePayload).containsKey("upstreamInputDigest");
                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> files = (List<Map<String, Object>>) safePayload.get("files");
                    assertThat(files).containsExactly(
                            Map.of(
                                    "fileCode", "file-page-1",
                                    "artifactRole", "PREPROCESS_PAGE",
                                    "safeFilename", "page-1.png",
                                    "contentType", "image/png",
                                    "sizeBytes", 128L,
                                    "checksumSha256", OUTPUT_CHECKSUM
                            ),
                            Map.of(
                                    "fileCode", "file-page-2",
                                    "artifactRole", "PREPROCESS_PAGE",
                                    "safeFilename", "page-2.png",
                                    "contentType", "image/png",
                                    "sizeBytes", 256L,
                                    "checksumSha256", "4".repeat(64)
                            )
                    );
                    assertNoAuthorizationMaterial(safePayload);
                });

        assertThat(artifactRepository.artifacts)
                .extracting(FileParseArtifact::artifactRole)
                .containsExactly(FileParseArtifactRole.PREPROCESS_PAGE, FileParseArtifactRole.PREPROCESS_PAGE);
        assertThat(inProcessStages).containsExactly(FileParseStageCode.INPUT_VALIDATE);
        assertThat(requestRepository.status).isEqualTo(FileParseRequestStatus.PROCESSING);
        assertThat(requestRepository.currentStageCode).isEqualTo(FileParseStageCode.PREPROCESS);
    }

    @Test
    void recordsFailedStageMetricWithExceptionClassBeforeRethrowing() {
        RecordingFileParseMetrics metrics = new RecordingFileParseMetrics();
        FileParsePipelineOrchestrator orchestrator = new FileParsePipelineOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion()),
                new InMemoryFileParseRequestRepository(request()),
                new InMemoryFileParseStageReceiptRepository(),
                new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", Instant.parse("2026-08-23T16:15:00Z")),
                new FileParseProcessorRegistry(List.of(throwingProcessor(FileParseStageCode.INPUT_VALIDATE)), Optional.empty()),
                payloadJson(),
                candidateDigest(),
                idSupplier(9001L),
                CLOCK,
                OBJECT_MAPPER,
                metrics
        ).withCompletionPublisher(fact -> { });

        assertThatThrownBy(() -> orchestrator.run(job()))
                .isInstanceOf(FileParseStageFailedException.class)
                .hasMessageContaining("file parse stage failed: INPUT_VALIDATE: FILE_PARSE_STAGE_EXCEPTION");

        assertThat(metrics.records).hasSize(1);
        StageMetric record = metrics.records.getFirst();
        assertThat(record.profileCode()).isEqualTo("fake-invoice-v1");
        assertThat(record.stageCode()).isEqualTo(FileParseStageCode.INPUT_VALIDATE);
        assertThat(record.processorCode()).isEqualTo(processorCode(FileParseStageCode.INPUT_VALIDATE));
        assertThat(record.target()).isEqualTo(FileParseExecutionTarget.IN_PROCESS);
        assertThat(record.outcome()).isEqualTo(FileParseStageOutcome.FAILED);
        assertThat(record.errorClass()).isEqualTo("IllegalStateException");
        assertThat(record.duration().isNegative()).isFalse();
    }

    @Test
    void outputDigestIgnoresTransientProcessingUrlAndExpiry() {
        InMemoryFileParseStageReceiptRepository firstReceipts = runPipelineWithArtifactUrl(
                "https://files.example.test/internal/file-001?signature=first",
                Instant.parse("2026-08-23T16:15:00Z")
        );
        InMemoryFileParseStageReceiptRepository secondReceipts = runPipelineWithArtifactUrl(
                "https://files.example.test/internal/file-001?signature=second",
                Instant.parse("2026-08-23T16:30:00Z")
        );

        assertThat(firstReceipts.receipts)
                .extracting(FileParseStageReceiptSnapshot::outputDigest)
                .containsExactlyElementsOf(secondReceipts.receipts.stream()
                        .map(FileParseStageReceiptSnapshot::outputDigest)
                        .toList());
    }

    @Test
    void carriesProfileControlPayloadWhenStageReturnsOnlyNewOutput() {
        InMemoryFileParseRequestRepository requestRepository = new InMemoryFileParseRequestRepository(request());
        InMemoryFileParseStageReceiptRepository receiptRepository = new InMemoryFileParseStageReceiptRepository();
        List<FileParseStageProcessor> stageProcessors = new ArrayList<>(processors(new ArrayList<>()));
        Set<FileParseStageCode> replacementStages = Set.of(
                FileParseStageCode.EXTRACT,
                FileParseStageCode.NORMALIZE,
                FileParseStageCode.BUSINESS_MATCH,
                FileParseStageCode.BUSINESS_VALIDATE,
                FileParseStageCode.BUILD_CANDIDATE
        );
        stageProcessors.removeIf(processor -> replacementStages.contains(processor.stageCode()));
        stageProcessors.add(payloadReplacingExtractProcessor());
        stageProcessors.add(controlPayloadProcessor(FileParseStageCode.NORMALIZE));
        stageProcessors.add(controlPayloadProcessor(FileParseStageCode.BUSINESS_MATCH));
        stageProcessors.add(controlPayloadProcessor(FileParseStageCode.BUSINESS_VALIDATE));
        stageProcessors.add(controlPayloadProcessor(FileParseStageCode.BUILD_CANDIDATE));
        FileParsePipelineOrchestrator orchestrator = standardOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion()),
                requestRepository,
                receiptRepository,
                new InMemoryFileParseResultRepository(),
                artifactPort("https://files.example.test/internal/file-001", Instant.parse("2026-08-23T16:15:00Z")),
                new FileParseProcessorRegistry(stageProcessors, Optional.empty()),
                idSupplier(9001L, 9002L, 9003L, 9004L, 9005L, 9006L, 9007L, 9100L)
        );

        FileParsePipelineResult result = orchestrator.run(job());

        assertThat(result.requestStatus()).isEqualTo(FileParseRequestStatus.CANDIDATE_READY);
        assertThat(receiptRepository.receipts)
                .extracting(FileParseStageReceiptSnapshot::stageCode)
                .contains(FileParseStageCode.BUSINESS_MATCH);
    }

    private static AsyncJob manuallyRetriedJob(Instant createdAt) {
        AsyncJob original = job(createdAt);
        original.markRunning(createdAt);
        original.markRunningTimedOut("ASYNC_RUNNING_TIMEOUT", createdAt.plusSeconds(900));
        var persisted = new AtomicReference<>(AsyncJobSnapshots.snapshot(original));
        var jobs = mock(AsyncJobRepository.class);
        when(jobs.findById(7L, 1L, 4001L)).thenAnswer(invocation -> Optional.of(AsyncJobSnapshots.snapshot(persisted.get())));
        when(jobs.updateIfVersionMatches(any(), anyLong())).thenAnswer(invocation -> {
            long expectedVersion = invocation.getArgument(1);
            if (persisted.get().versionNo() != expectedVersion) return false;
            persisted.set(AsyncJobSnapshots.snapshot(invocation.getArgument(0)));
            return true;
        });
        AsyncJob retried = new AsyncJobControlService(jobs, CLOCK, AsyncJobTrigger.scheduled()).retry(7L, 1L, 4001L);
        assertThat(retried.createdAt()).isEqualTo(createdAt);
        assertThat(retried.createdAt().plusSeconds(900)).isBefore(CLOCK.instant());
        assertThat(persisted.get().timeoutAt()).isEqualTo(CLOCK.instant().plusSeconds(900));
        assertThat(retried.timeoutAt()).isEqualTo(CLOCK.instant().plusSeconds(900));
        assertThat(retried.nextRunAt()).isEqualTo(CLOCK.instant());
        retried.markRunning(CLOCK.instant());
        return retried;
    }

    private static AsyncJob job() {
        return job(CLOCK.instant());
    }

    private static AsyncJob job(Instant createdAt) {
        return AsyncJob.create(
                7L,
                1L,
                4001L,
                "file-parsing.pipeline",
                "fake-invoice",
                "INV-REQ-1",
                Map.of(
                        "requestId", "301",
                        "profileCode", "fake-invoice-v1",
                        "profileVersionId", "201",
                        "profileVersionNo", 1,
                        "businessHandlerCode", "fake-invoice",
                        "inputFileCode", "file-001",
                        "inputDigest", INPUT_DIGEST,
                        "bizType", "fake-invoice",
                        "bizId", "INV-REQ-1"
                ),
                3,
                "idem-1",
                AsyncJobTriggerMode.SCHEDULED,
                0,
                Duration.ofMinutes(15),
                "trace-1",
                createdAt
        );
    }

    private static FileParseRequestSnapshot request() {
        return request(FileParseRequestStatus.CREATED, null, null);
    }

    private static FileParseRequestSnapshot request(
            FileParseRequestStatus status, FileParseStageCode stage, Long checkpointId
    ) {
        return new FileParseRequestSnapshot(
                301L,
                7L,
                1L,
                101L,
                201L,
                "fake-invoice-v1",
                "fake-invoice",
                "file-001",
                INPUT_DIGEST,
                "fake-invoice",
                "INV-REQ-1",
                4001L,
                "idem-1",
                FileParseSubmissionMode.SINGLE_FILE,
                stage,
                0, 0, 0, 0, 0, 0,
                status,
                "SYS_USER",
                501L,
                CLOCK.instant(),
                null,
                null,
                checkpointId,
                0
        );
    }

    private static FileParseResultSnapshot existingResultSnapshot() {
        JsonNode candidate = OBJECT_MAPPER.createObjectNode()
                .put("invoiceNo", "INV-001")
                .put("customerName", "Ada Trading Limited");
        String digest = "fd6f7788b468251f6bbc546f40184eb3b0f503b5f521eb7f8e991f2bcbd72059";
        return new FileParseResultSnapshot(
                9100L,
                7L,
                1L,
                301L,
                201L,
                "v1",
                digest,
                96,
                2,
                0,
                0,
                Map.of(
                        "requestId", "301",
                        "resultId", "9100",
                        "candidateDigest", digest,
                        "qualityScore", 96,
                        "issueCount", 0
                ),
                CLOCK.instant()
        );
    }

    private static FileParseStageReceiptSnapshot succeededReceipt(
            FileParseStageCode stageCode,
            int stageOrder,
            String outputDigest
    ) {
        return receipt(stageCode, stageOrder, outputDigest, FileParseStageReceiptStatus.SUCCEEDED);
    }

    private static FileParseStageReceiptSnapshot waitingConfirmationReceipt(
            FileParseStageCode stageCode,
            int stageOrder,
            String outputDigest
    ) {
        return receipt(stageCode, stageOrder, outputDigest, FileParseStageReceiptStatus.WAITING_CONFIRMATION);
    }

    private static FileParseStageReceiptSnapshot receipt(
            FileParseStageCode stageCode,
            int stageOrder,
            String outputDigest,
            FileParseStageReceiptStatus status
    ) {
        return receipt(stageCode, stageOrder, outputDigest, status, Map.of());
    }

    private static FileParseStageReceiptSnapshot receipt(
            FileParseStageCode stageCode,
            int stageOrder,
            String outputDigest,
            FileParseStageReceiptStatus status,
            Map<String, Object> outputArtifactRefs
    ) {
        return new FileParseStageReceiptSnapshot(
                7000L + stageOrder,
                7L,
                1L,
                301L,
                4001L,
                stageCode,
                stageOrder,
                processorCode(stageCode),
                "v1",
                1,
                1,
                "file-parse:7:1:301:" + stageCode.name().toLowerCase(),
                FileParseExecutionTarget.IN_PROCESS,
                "file-parse:7:1:301:" + stageCode.name().toLowerCase(),
                status,
                INPUT_DIGEST,
                outputDigest,
                Map.of(),
                outputArtifactRefs,
                Map.of(),
                null,
                false,
                null,
                CLOCK.instant(),
                CLOCK.instant(),
                CLOCK.instant(),
                0L
        , 0L, null, null, null, Map.of(), null);
    }

    private static List<FileParseStageCode> pipelineStages() {
        return List.of(FileParseStageCode.INPUT_VALIDATE, FileParseStageCode.PREPROCESS, FileParseStageCode.EXTRACT,
                FileParseStageCode.NORMALIZE, FileParseStageCode.BUSINESS_MATCH, FileParseStageCode.BUSINESS_VALIDATE,
                FileParseStageCode.BUILD_CANDIDATE);
    }

    private static FileParseProfileVersion profileVersion() {
        return profileVersion(Map.of());
    }

    private static FileParseProfileVersion profileVersion(Map<FileParseStageCode, String> routePolicies) {
        return profileVersion(routePolicies, Map.of());
    }

    private static FileParseProfileVersion profileVersion(
            Map<FileParseStageCode, String> routePolicies,
            Map<FileParseStageCode, Map<String, Object>> stageParameters
    ) {
        return new FileParseProfileVersion(
                201L,
                101L,
                1L,
                "fake-invoice-v1",
                1,
                "fake-invoice",
                FileParseProfileVersion.Status.PUBLISHED,
                new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1024 * 1024, 1, 1_000_000),
                pipelineStages().stream()
                        .map(stage -> new FileParseProfileDefinition.StageDefinition(
                                stage,
                                processorCode(stage),
                                "v1",
                                routePolicies.getOrDefault(stage, "local-only-v1"),
                                stage == FileParseStageCode.BUILD_CANDIDATE ? 40 : 10,
                                false,
                                stageParameters.getOrDefault(stage, Map.of())
                        ))
                        .toList(),
                OBJECT_MAPPER.createObjectNode().put("schemaVersion", "v1"),
                new FileParseProfileDefinition.QualityPolicy(80),
                new FileParseProfileDefinition.ReviewPolicy(true),
                new FileParseProfileDefinition.RetentionPolicy(7),
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        );
    }

    private static List<FileParseStageProcessor> processors(List<FileParseStageCode> executed) {
        return processors(executed, Map.of());
    }

    private static List<FileParseStageProcessor> processors(
            List<FileParseStageCode> executed,
            Map<FileParseStageCode, Set<FileParseExecutionTarget>> stageTargets
    ) {
        return pipelineStages().stream()
                .map(stage -> processor(
                        stage,
                        executed,
                        stageTargets.getOrDefault(stage, Set.of(FileParseExecutionTarget.IN_PROCESS))
                ))
                .toList();
    }

    private static FileParseStageProcessor processor(FileParseStageCode stage, List<FileParseStageCode> executed) {
        return processor(stage, executed, Set.of(FileParseExecutionTarget.IN_PROCESS));
    }

    private static FileParseStageProcessor processor(
            FileParseStageCode stage,
            List<FileParseStageCode> executed,
            Set<FileParseExecutionTarget> allowedTargets
    ) {
        return new FileParseStageProcessor() {
            @Override
            public FileParseProcessorDescriptor descriptor() {
                return FileParseProcessorDescriptor.builder(
                                FileParsePipelineOrchestratorTest.processorCode(stage),
                                "v1",
                                stage
                        )
                        .supportedTargets(allowedTargets)
                        .build();
            }

            @Override
            public String processorCode() {
                return FileParsePipelineOrchestratorTest.processorCode(stage);
            }

            @Override
            public String processorVersion() {
                return "v1";
            }

            @Override
            public FileParseStageCode stageCode() {
                return stage;
            }

            @Override
            public Set<FileParseExecutionTarget> allowedTargets() {
                return allowedTargets;
            }

            @Override
            public boolean skippable() {
                return false;
            }

            @Override
            public long maximumInputBytes() {
                return 1024 * 1024;
            }

            @Override
            public long maximumOutputBytes() {
                return 1024 * 1024;
            }

            @Override
            public FileParseProcessorResult execute(FileParseProcessorContext context) {
                executed.add(stage);
                assertThat(org.springframework.transaction.support.TransactionSynchronizationManager
                        .isActualTransactionActive()).as("external stage must not hold transaction").isFalse();
                assertThat(context.safeInputs()).containsEntry("businessHandlerCode", "fake-invoice");
                assertThat(context.safeInputs())
                        .containsEntry("inputContentType", "image/png")
                        .containsEntry("inputSizeBytes", 512L)
                        .containsEntry("inputChecksumSha256", INPUT_DIGEST)
                        .containsEntry("inputFilename", "internal-file-001.png")
                        .containsEntry("maxBytes", 1024 * 1024L)
                        .containsEntry("maxPages", 1)
                        .containsEntry("maxPixelsPerPage", 1_000_000L)
                        .doesNotContainEntry("inputFilename", "customer-passport.png");
                assertThat(context.safeInputs().get("inputFileUrl").toString())
                        .startsWith("https://files.example.test/internal/file-001");
                Map<String, Object> next = new LinkedHashMap<>(context.safeInputs());
                next.put(stage.name().toLowerCase(), true);
                if (stage == FileParseStageCode.BUILD_CANDIDATE) {
                    next.put("schemaVersion", "v1");
                    next.put("qualityScore", 96);
                    next.put("candidate", Map.of(
                            "invoiceNo", "INV-001",
                            "companyName", "Ada Trading Limited",
                            "customerName", "Ada Trading Limited",
                            "amount", "1288.00"
                    ));
                    if (context.workspaceWriter() != null
                            && (context.workspace() == null || context.workspace().candidateItems().isEmpty())) {
                        FileParseCandidateItem item = context.workspaceWriter().addCandidateItem(
                                new FileParseCandidateItemWrite(
                                        context.tenantId(), context.sourceAppId(), context.requestId(),
                                        context.requireWorkspace().request().profileVersionId(), null, null,
                                        "candidate-1", "v1", OBJECT_MAPPER.valueToTree(next.get("candidate")),
                                        SAVED_CANDIDATE_DIGEST, 96, 0, 0, FileParseCandidateItemState.READY,
                                        Map.of("companyName", "Ada Trading Limited"), "SYSTEM", null,
                                        "async-job:4001"
                                )
                        );
                        return new FileParseProcessorResult(FileParseStageOutcome.SUCCEEDED, next, List.of())
                                .withCreatedCandidateItemIds(List.of(item.candidateItemId()));
                    }
                }
                return new FileParseProcessorResult(FileParseStageOutcome.SUCCEEDED, next, List.of());
            }
        };
    }

    private static FileParseStageProcessor payloadReplacingExtractProcessor() {
        return new FileParseStageProcessor() {
            @Override
            public FileParseProcessorDescriptor descriptor() {
                return FileParseProcessorDescriptor.builder(
                                FileParsePipelineOrchestratorTest.processorCode(FileParseStageCode.EXTRACT),
                                "v1",
                                FileParseStageCode.EXTRACT
                        )
                        .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                        .build();
            }

            @Override
            public String processorCode() {
                return FileParsePipelineOrchestratorTest.processorCode(FileParseStageCode.EXTRACT);
            }

            @Override
            public String processorVersion() {
                return "v1";
            }

            @Override
            public FileParseStageCode stageCode() {
                return FileParseStageCode.EXTRACT;
            }

            @Override
            public Set<FileParseExecutionTarget> allowedTargets() {
                return Set.of(FileParseExecutionTarget.IN_PROCESS);
            }

            @Override
            public boolean skippable() {
                return false;
            }

            @Override
            public long maximumInputBytes() {
                return 1024 * 1024;
            }

            @Override
            public long maximumOutputBytes() {
                return 1024 * 1024;
            }

            @Override
            public FileParseProcessorResult execute(FileParseProcessorContext context) {
                assertThat(context.safeInputs()).containsEntry("businessHandlerCode", "fake-invoice");
                return FileParseProcessorResult.success(Map.of(
                        "extractedCandidate", Map.of(
                                "invoiceNo", "INV-001",
                                "companyName", "Ada Trading Limited",
                                "amount", "1288.00"
                        )
                ));
            }
        };
    }

    private static FileParseStageProcessor controlPayloadProcessor(FileParseStageCode stage) {
        return new FileParseStageProcessor() {
            @Override
            public FileParseProcessorDescriptor descriptor() {
                return FileParseProcessorDescriptor.builder(
                                FileParsePipelineOrchestratorTest.processorCode(stage),
                                "v1",
                                stage
                        )
                        .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                        .build();
            }

            @Override
            public String processorCode() {
                return FileParsePipelineOrchestratorTest.processorCode(stage);
            }

            @Override
            public String processorVersion() {
                return "v1";
            }

            @Override
            public FileParseStageCode stageCode() {
                return stage;
            }

            @Override
            public Set<FileParseExecutionTarget> allowedTargets() {
                return Set.of(FileParseExecutionTarget.IN_PROCESS);
            }

            @Override
            public boolean skippable() {
                return false;
            }

            @Override
            public long maximumInputBytes() {
                return 1024 * 1024;
            }

            @Override
            public long maximumOutputBytes() {
                return 1024 * 1024;
            }

            @Override
            public FileParseProcessorResult execute(FileParseProcessorContext context) {
                assertThat(context.safeInputs())
                        .containsEntry("businessHandlerCode", "fake-invoice")
                        .containsEntry("bizType", "fake-invoice")
                        .containsEntry("bizId", "INV-REQ-1")
                        .doesNotContainKeys("inputFileUrl", "inputUrlExpiresAt");
                Map<String, Object> next = new LinkedHashMap<>(context.safeInputs());
                if (stage == FileParseStageCode.NORMALIZE) {
                    next.put("normalizedCandidate", next.get("extractedCandidate"));
                }
                if (stage == FileParseStageCode.BUILD_CANDIDATE) {
                    next.put("schemaVersion", "v1");
                    next.put("qualityScore", 96);
                    next.put("candidate", next.get("normalizedCandidate"));
                    if (context.workspaceWriter() != null
                            && (context.workspace() == null || context.workspace().candidateItems().isEmpty())) {
                        FileParseCandidateItem item = context.workspaceWriter().addCandidateItem(
                                new FileParseCandidateItemWrite(
                                        context.tenantId(), context.sourceAppId(), context.requestId(),
                                        context.requireWorkspace().request().profileVersionId(), null, null,
                                        "candidate-1", "v1", OBJECT_MAPPER.valueToTree(next.get("candidate")),
                                        SAVED_CANDIDATE_DIGEST, 96, 0, 0, FileParseCandidateItemState.READY,
                                        Map.of(), "SYSTEM", null, "async-job:4001"
                                )
                        );
                        return FileParseProcessorResult.success(next)
                                .withCreatedCandidateItemIds(List.of(item.candidateItemId()));
                    }
                }
                return FileParseProcessorResult.success(next);
            }
        };
    }

    private static FileParseStageProcessor throwingProcessor(FileParseStageCode stage) {
        return throwingProcessor(stage, "stage failed for request 301");
    }

    private static FileParseStageProcessor throwingProcessor(FileParseStageCode stage, String message) {
        return throwingProcessor(stage, new IllegalStateException(message));
    }

    private static FileParseStageProcessor throwingProcessor(FileParseStageCode stage, RuntimeException failure) {
        return new FileParseStageProcessor() {
            @Override
            public FileParseProcessorDescriptor descriptor() {
                return FileParseProcessorDescriptor.builder(
                                FileParsePipelineOrchestratorTest.processorCode(stage),
                                "v1",
                                stage
                        )
                        .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                        .build();
            }

            @Override
            public String processorCode() {
                return FileParsePipelineOrchestratorTest.processorCode(stage);
            }

            @Override
            public String processorVersion() {
                return "v1";
            }

            @Override
            public FileParseStageCode stageCode() {
                return stage;
            }

            @Override
            public Set<FileParseExecutionTarget> allowedTargets() {
                return Set.of(FileParseExecutionTarget.IN_PROCESS);
            }

            @Override
            public boolean skippable() {
                return false;
            }

            @Override
            public long maximumInputBytes() {
                return 1024 * 1024;
            }

            @Override
            public long maximumOutputBytes() {
                return 1024 * 1024;
            }

            @Override
            public FileParseProcessorResult execute(FileParseProcessorContext context) {
                throw failure;
            }
        };
    }

    private static FileParseStageProcessor failedOutcomeProcessor(FileParseStageCode stage) {
        return new FileParseStageProcessor() {
            @Override
            public FileParseProcessorDescriptor descriptor() {
                return FileParseProcessorDescriptor.builder(
                                FileParsePipelineOrchestratorTest.processorCode(stage),
                                "v1",
                                stage
                        )
                        .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                        .build();
            }

            @Override
            public String processorCode() {
                return FileParsePipelineOrchestratorTest.processorCode(stage);
            }

            @Override
            public String processorVersion() {
                return "v1";
            }

            @Override
            public FileParseStageCode stageCode() {
                return stage;
            }

            @Override
            public Set<FileParseExecutionTarget> allowedTargets() {
                return Set.of(FileParseExecutionTarget.IN_PROCESS);
            }

            @Override
            public boolean skippable() {
                return false;
            }

            @Override
            public long maximumInputBytes() {
                return 1024 * 1024;
            }

            @Override
            public long maximumOutputBytes() {
                return 1024 * 1024;
            }

            @Override
            public FileParseProcessorResult execute(FileParseProcessorContext context) {
                return new FileParseProcessorResult(
                        FileParseStageOutcome.FAILED,
                        Map.of(
                                "errorCode", "PROVIDER_UNAVAILABLE",
                                "errorMessage", "provider is temporarily unavailable",
                                "retryable", true
                        ),
                        List.of()
                );
            }
        };
    }

    private static FileParseStageProcessor observingProcessor(
            FileParseStageCode stage,
            List<Map<String, Object>> observedParameters
    ) {
        return new FileParseStageProcessor() {
            @Override
            public FileParseProcessorDescriptor descriptor() {
                return FileParseProcessorDescriptor.builder(
                                FileParsePipelineOrchestratorTest.processorCode(stage),
                                "v1",
                                stage
                        )
                        .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                        .build();
            }

            @Override
            public String processorCode() {
                return FileParsePipelineOrchestratorTest.processorCode(stage);
            }

            @Override
            public String processorVersion() {
                return "v1";
            }

            @Override
            public FileParseStageCode stageCode() {
                return stage;
            }

            @Override
            public Set<FileParseExecutionTarget> allowedTargets() {
                return Set.of(FileParseExecutionTarget.IN_PROCESS);
            }

            @Override
            public boolean skippable() {
                return false;
            }

            @Override
            public long maximumInputBytes() {
                return 1024 * 1024;
            }

            @Override
            public long maximumOutputBytes() {
                return 1024 * 1024;
            }

            @Override
            public FileParseProcessorResult execute(FileParseProcessorContext context) {
                observedParameters.add(context.safeParameters());
                Map<String, Object> output = new LinkedHashMap<>(context.safeInputs());
                output.put(stage.name().toLowerCase(), true);
                return FileParseProcessorResult.success(output);
            }
        };
    }

    private static String processorCode(FileParseStageCode stage) {
        return "test." + stage.name().toLowerCase().replace('_', '-');
    }

    private static FileParsePayloadJsonCodec payloadJson() {
        return new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(OBJECT_MAPPER);
    }

    private static Sha256FileParseCandidateDigest candidateDigest() {
        return new Sha256FileParseCandidateDigest();
    }

    private static Supplier<Long> idSupplier(Long... ids) {
        List<Long> values = new ArrayList<>(List.of(ids));
        return () -> values.removeFirst();
    }

    private static void assertNoAuthorizationMaterial(Map<String, Object> payload) {
        String serialized = payload.toString().toLowerCase();
        assertThat(serialized).doesNotContain("url");
        assertThat(serialized).doesNotContain("header");
        assertThat(serialized).doesNotContain("token");
        assertThat(serialized).doesNotContain("authorization");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> objectMap(Object value) {
        assertThat(value).isInstanceOf(Map.class);
        return (Map<String, Object>) value;
    }

    private static FileParseExecutionPolicyRegistry basicExecutionPolicyRegistry() {
        return new FileParseExecutionPolicyRegistry(List.of(
                new FixedTargetFileParseExecutionPolicy("local-only-v1", FileParseExecutionTarget.IN_PROCESS),
                new FixedTargetFileParseExecutionPolicy("sandbox-only-v1", FileParseExecutionTarget.SANDBOX),
                new FixedTargetFileParseExecutionPolicy(
                        "managed-function-only-v1",
                        FileParseExecutionTarget.MANAGED_FUNCTION
                )
        ));
    }

    private static FileParsePipelineOrchestrator standardOrchestrator(
            FileParseProfileRepository profiles,
            FileParseRequestRepository requests,
            FileParseStageReceiptRepository receipts,
            FileParseResultRepository results,
            FileParseArtifactPort artifacts,
            FileParseProcessorRegistry processors,
            Supplier<Long> ids
    ) {
        return standardOrchestrator(
                profiles, requests, receipts, results, artifacts, processors,
                basicExecutionPolicyRegistry(), Optional.empty(), ids, FileParseMetrics.noop(),
                new FileParseBusinessHandlerRegistry(List.of())
        );
    }

    private static FileParsePipelineOrchestrator standardOrchestrator(
            FileParseProfileRepository profiles,
            FileParseRequestRepository requests,
            FileParseStageReceiptRepository receipts,
            FileParseResultRepository results,
            FileParseArtifactPort artifacts,
            FileParseProcessorRegistry processors,
            FileParseExecutionPolicyRegistry executionPolicies,
            Optional<ManagedFunctionStageExecutorPort> managedFunctionExecutor,
            Supplier<Long> ids,
            FileParseMetrics metrics,
            FileParseBusinessHandlerRegistry businessHandlers
    ) {
        InMemoryFileParseCandidateItemRepository candidateItems = new InMemoryFileParseCandidateItemRepository();
        java.util.concurrent.atomic.AtomicLong candidateIds = new java.util.concurrent.atomic.AtomicLong(80_000L);
        return new FileParsePipelineOrchestrator(
                profiles,
                requests,
                receipts,
                results,
                artifacts,
                processors,
                executionPolicies,
                managedFunctionExecutor,
                workspaceLoader(requests, candidateItems),
                workspaceWriter(candidateItems, candidateIds::incrementAndGet),
                payloadJson(),
                candidateDigest(),
                ids,
                CLOCK,
                OBJECT_MAPPER,
                metrics,
                businessHandlers
        ).withCompletionPublisher(fact -> { });
    }

    private static InMemoryFileParseStageReceiptRepository runPipelineWithArtifactUrl(String url, Instant expiresAt) {
        InMemoryFileParseStageReceiptRepository receiptRepository = new InMemoryFileParseStageReceiptRepository();
        FileParsePipelineOrchestrator orchestrator = standardOrchestrator(
                new InMemoryFileParseProfileRepository(profileVersion()),
                new InMemoryFileParseRequestRepository(request()),
                receiptRepository,
                new InMemoryFileParseResultRepository(),
                artifactPort(url, expiresAt),
                new FileParseProcessorRegistry(processors(new ArrayList<>()), Optional.empty()),
                idSupplier(9001L, 9002L, 9003L, 9004L, 9005L, 9006L, 9007L, 9100L)
        );
        orchestrator.run(job());
        return receiptRepository;
    }

    private static FileParseArtifactPort artifactPort(String url, Instant expiresAt) {
        return new FileParseArtifactPort() {
            @Override
            public ResolvedFileParseInputArtifact resolveInput(ResolveFileParseInputArtifactCommand command) {
                assertThat(command).usingRecursiveComparison().ignoringFields("storageProof")
                        .isEqualTo(new ResolveFileParseInputArtifactCommand(
                        7L,
                        1L,
                        301L,
                        "file-001",
                        INPUT_DIGEST,
                        Set.of("image/png")
                ));
                return new ResolvedFileParseInputArtifact(
                        "file-001",
                        "INPUT",
                        "internal-file-001.png",
                        "image/png",
                        512L,
                        INPUT_DIGEST,
                        URI.create(url),
                        expiresAt
                );
            }

            @Override
            public FileParseArtifactContent readContent(ReadFileParseArtifactContentCommand command) {
                throw new AssertionError("not used");
            }

            @Override
            public StoredFileParseArtifact storeArtifact(StoreFileParseArtifactCommand command) {
                throw new AssertionError("not used");
            }
        };
    }

    private static FileParseArtifactPort failingArtifactPort() {
        return new FileParseArtifactPort() {
            @Override
            public ResolvedFileParseInputArtifact resolveInput(ResolveFileParseInputArtifactCommand command) {
                throw new AssertionError("artifact port must not be called for existing ready candidate");
            }

            @Override
            public FileParseArtifactContent readContent(ReadFileParseArtifactContentCommand command) {
                throw new AssertionError("artifact port must not be called for existing ready candidate");
            }

            @Override
            public StoredFileParseArtifact storeArtifact(StoreFileParseArtifactCommand command) {
                throw new AssertionError("artifact port must not be called for existing ready candidate");
            }
        };
    }

    private static FileParseStageWorkspaceLoader workspaceLoader(
            FileParseRequestRepository requestRepository,
            FileParseCandidateItemRepository candidateItems
    ) {
        return workspaceLoader(requestRepository, mock(FileParseArtifactRepository.class), candidateItems);
    }

    private static FileParseStageWorkspaceLoader workspaceLoader(
            FileParseRequestRepository requestRepository,
            FileParseArtifactRepository artifactRepository,
            FileParseCandidateItemRepository candidateItems
    ) {
        return workspaceLoader(
                requestRepository,
                artifactRepository,
                mock(FileParseGroupRepository.class),
                candidateItems
        );
    }

    private static FileParseStageWorkspaceLoader workspaceLoader(
            FileParseRequestRepository requestRepository,
            FileParseArtifactRepository artifactRepository,
            FileParseGroupRepository groupRepository,
            FileParseCandidateItemRepository candidateItems
    ) {
        return new FileParseStageWorkspaceLoader(
                requestRepository,
                mock(FileParseInputItemRepository.class),
                artifactRepository,
                groupRepository,
                candidateItems,
                mock(FileParseIssueRepository.class),
                mock(FileParseCheckpointRepository.class)
        );
    }

    private static FileParseStageWorkspaceWriter workspaceWriter(
            FileParseCandidateItemRepository candidateItems,
            Supplier<Long> ids
    ) {
        return workspaceWriter(mock(FileParseArtifactRepository.class), candidateItems, ids);
    }

    private static FileParseStageWorkspaceWriter workspaceWriter(
            FileParseArtifactRepository artifactRepository,
            FileParseCandidateItemRepository candidateItems,
            Supplier<Long> ids
    ) {
        return workspaceWriter(
                artifactRepository,
                mock(FileParseGroupRepository.class),
                candidateItems,
                ids
        );
    }

    private static FileParseStageWorkspaceWriter workspaceWriter(
            FileParseArtifactRepository artifactRepository,
            FileParseGroupRepository groupRepository,
            FileParseCandidateItemRepository candidateItems,
            Supplier<Long> ids
    ) {
        return new FileParseStageWorkspaceWriter(
                artifactRepository,
                mock(FileParseArtifactRelationRepository.class),
                mock(FileParseInputItemRepository.class),
                groupRepository,
                candidateItems,
                mock(FileParseIssueRepository.class),
                mock(FileParseCheckpointRepository.class),
                ids,
                CLOCK
        );
    }

    private static FileParseStageProcessor twoPagePreprocessProcessor() {
        return new FileParseStageProcessor() {
            @Override
            public FileParseProcessorDescriptor descriptor() {
                return FileParseProcessorDescriptor.builder(
                                FileParsePipelineOrchestratorTest.processorCode(FileParseStageCode.PREPROCESS),
                                "v1",
                                FileParseStageCode.PREPROCESS
                        )
                        .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                        .inputRoles(Set.of(FileParseArtifactRole.INPUT))
                        .outputRoles(Set.of(FileParseArtifactRole.PREPROCESS_PAGE))
                        .build();
            }

            @Override
            public String processorCode() {
                return FileParsePipelineOrchestratorTest.processorCode(FileParseStageCode.PREPROCESS);
            }

            @Override
            public String processorVersion() {
                return "v1";
            }

            @Override
            public FileParseStageCode stageCode() {
                return FileParseStageCode.PREPROCESS;
            }

            @Override
            public Set<FileParseExecutionTarget> allowedTargets() {
                return Set.of(FileParseExecutionTarget.IN_PROCESS);
            }

            @Override
            public boolean skippable() {
                return false;
            }

            @Override
            public long maximumInputBytes() {
                return 1024 * 1024;
            }

            @Override
            public long maximumOutputBytes() {
                return 1024 * 1024;
            }

            @Override
            public FileParseProcessorResult execute(FileParseProcessorContext context) {
                FileParseArtifact firstPage = context.workspaceWriter().addArtifact(new FileParseArtifactWrite(
                        context.tenantId(),
                        context.sourceAppId(),
                        context.requestId(),
                        null,
                        context.stageReceiptId(),
                        FileParseArtifactRole.PREPROCESS_PAGE,
                        "file-page-1",
                        "image/png",
                        128L,
                        OUTPUT_CHECKSUM,
                        0,
                        "page-1",
                        800,
                        1000,
                        true,
                        true,
                        Map.of("safeFilename", "page-1.png"),
                        "SYSTEM",
                        null,
                        "async-job:4001"
                ));
                FileParseArtifact secondPage = context.workspaceWriter().addArtifact(new FileParseArtifactWrite(
                        context.tenantId(),
                        context.sourceAppId(),
                        context.requestId(),
                        null,
                        context.stageReceiptId(),
                        FileParseArtifactRole.PREPROCESS_PAGE,
                        "file-page-2",
                        "image/png",
                        256L,
                        "4".repeat(64),
                        1,
                        "page-2",
                        800,
                        1000,
                        true,
                        true,
                        Map.of("safeFilename", "page-2.png"),
                        "SYSTEM",
                        null,
                        "async-job:4001"
                ));
                Map<String, Object> output = new LinkedHashMap<>(context.safeInputs());
                output.put("preprocessedPageCount", 2);
                return FileParseProcessorResult.success(output)
                        .withCreatedArtifactIds(List.of(firstPage.artifactId(), secondPage.artifactId()));
            }
        };
    }

    private static FileParseStageProcessor remoteExtractProcessorForPreprocessedPages() {
        return new FileParseStageProcessor() {
            @Override
            public FileParseProcessorDescriptor descriptor() {
                return FileParseProcessorDescriptor.builder(
                                FileParsePipelineOrchestratorTest.processorCode(FileParseStageCode.EXTRACT),
                                "v1",
                                FileParseStageCode.EXTRACT
                        )
                        .supportedTargets(Set.of(FileParseExecutionTarget.MANAGED_FUNCTION))
                        .inputRoles(Set.of(FileParseArtifactRole.PREPROCESS_PAGE))
                        .outputRoles(Set.of(FileParseArtifactRole.EXTRACTED_JSON))
                        .build();
            }

            @Override
            public String processorCode() {
                return FileParsePipelineOrchestratorTest.processorCode(FileParseStageCode.EXTRACT);
            }

            @Override
            public String processorVersion() {
                return "v1";
            }

            @Override
            public FileParseStageCode stageCode() {
                return FileParseStageCode.EXTRACT;
            }

            @Override
            public Set<FileParseExecutionTarget> allowedTargets() {
                return Set.of(FileParseExecutionTarget.MANAGED_FUNCTION);
            }

            @Override
            public boolean skippable() {
                return false;
            }

            @Override
            public long maximumInputBytes() {
                return 1024 * 1024;
            }

            @Override
            public long maximumOutputBytes() {
                return 1024 * 1024;
            }

            @Override
            public FileParseProcessorResult execute(FileParseProcessorContext context) {
                throw new AssertionError("async managed-function extract must not execute in process");
            }
        };
    }

    private static FileParseStageProcessor candidateProducingExtractProcessor() {
        return new FileParseStageProcessor() {
            @Override
            public FileParseProcessorDescriptor descriptor() {
                return FileParseProcessorDescriptor.builder(
                                FileParsePipelineOrchestratorTest.processorCode(FileParseStageCode.EXTRACT),
                                "v1",
                                FileParseStageCode.EXTRACT
                        )
                        .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                        .candidateItems(true)
                        .build();
            }

            @Override
            public String processorCode() {
                return FileParsePipelineOrchestratorTest.processorCode(FileParseStageCode.EXTRACT);
            }

            @Override
            public String processorVersion() {
                return "v1";
            }

            @Override
            public FileParseStageCode stageCode() {
                return FileParseStageCode.EXTRACT;
            }

            @Override
            public Set<FileParseExecutionTarget> allowedTargets() {
                return Set.of(FileParseExecutionTarget.IN_PROCESS);
            }

            @Override
            public boolean skippable() {
                return false;
            }

            @Override
            public long maximumInputBytes() {
                return 1024 * 1024;
            }

            @Override
            public long maximumOutputBytes() {
                return 1024 * 1024;
            }

            @Override
            public FileParseProcessorResult execute(FileParseProcessorContext context) {
                FileParseCandidateItem ready = context.workspaceWriter().addCandidateItem(new FileParseCandidateItemWrite(
                        context.tenantId(),
                        context.sourceAppId(),
                        context.requestId(),
                        context.requireWorkspace().request().profileVersionId(),
                        null,
                        null,
                        "candidate-ready",
                        "v1",
                        OBJECT_MAPPER.createObjectNode().put("index", 1),
                        "a".repeat(64),
                        100,
                        0,
                        0,
                        FileParseCandidateItemState.READY,
                        Map.of("index", 1),
                        "SYSTEM",
                        null,
                        "async-job:4001"
                ));
                FileParseCandidateItem failed = context.workspaceWriter().addCandidateItem(new FileParseCandidateItemWrite(
                        context.tenantId(),
                        context.sourceAppId(),
                        context.requestId(),
                        context.requireWorkspace().request().profileVersionId(),
                        null,
                        null,
                        "candidate-failed",
                        "v1",
                        OBJECT_MAPPER.createObjectNode().put("index", 2),
                        "b".repeat(64),
                        0,
                        1,
                        1,
                        FileParseCandidateItemState.FAILED,
                        Map.of("index", 2),
                        "SYSTEM",
                        null,
                        "async-job:4001"
                ));
                Map<String, Object> output = new LinkedHashMap<>(context.safeInputs());
                output.put("candidateDraft", Map.of("batch", "candidate"));
                return FileParseProcessorResult.success(output)
                        .withCreatedCandidateItemIds(List.of(ready.candidateItemId(), failed.candidateItemId()));
            }
        };
    }

    private static FileParseStageProcessor failedCandidateProducingExtractProcessor() {
        return new FileParseStageProcessor() {
            @Override
            public FileParseProcessorDescriptor descriptor() {
                return FileParseProcessorDescriptor.builder(
                                FileParsePipelineOrchestratorTest.processorCode(FileParseStageCode.EXTRACT),
                                "v1",
                                FileParseStageCode.EXTRACT
                        )
                        .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                        .candidateItems(true)
                        .build();
            }

            @Override
            public String processorCode() {
                return FileParsePipelineOrchestratorTest.processorCode(FileParseStageCode.EXTRACT);
            }

            @Override
            public String processorVersion() {
                return "v1";
            }

            @Override
            public FileParseStageCode stageCode() {
                return FileParseStageCode.EXTRACT;
            }

            @Override
            public Set<FileParseExecutionTarget> allowedTargets() {
                return Set.of(FileParseExecutionTarget.IN_PROCESS);
            }

            @Override
            public boolean skippable() {
                return false;
            }

            @Override
            public long maximumInputBytes() {
                return 1024 * 1024;
            }

            @Override
            public long maximumOutputBytes() {
                return 1024 * 1024;
            }

            @Override
            public FileParseProcessorResult execute(FileParseProcessorContext context) {
                FileParseCandidateItem failed = context.workspaceWriter().addCandidateItem(new FileParseCandidateItemWrite(
                        context.tenantId(),
                        context.sourceAppId(),
                        context.requestId(),
                        context.requireWorkspace().request().profileVersionId(),
                        null,
                        null,
                        "candidate-failed",
                        "v1",
                        OBJECT_MAPPER.createObjectNode().put("index", 1),
                        "b".repeat(64),
                        0,
                        1,
                        1,
                        FileParseCandidateItemState.FAILED,
                        Map.of("index", 1),
                        "SYSTEM",
                        null,
                        "async-job:4001"
                ));
                Map<String, Object> output = new LinkedHashMap<>(context.safeInputs());
                output.put("candidateDraft", Map.of("batch", "candidate"));
                return FileParseProcessorResult.success(output)
                        .withCreatedCandidateItemIds(List.of(failed.candidateItemId()));
            }
        };
    }

    private static FileParseStageProcessor waitingConfirmationPreprocessProcessor() {
        return new FileParseStageProcessor() {
            @Override
            public FileParseProcessorDescriptor descriptor() {
                return FileParseProcessorDescriptor.builder(
                                FileParsePipelineOrchestratorTest.processorCode(FileParseStageCode.PREPROCESS),
                                "v1",
                                FileParseStageCode.PREPROCESS
                        )
                        .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                        .checkpointTypes(Set.of(
                                io.saasforge.fileparsing.core.workspace.FileParseCheckpointType.MANUAL_CONTINUE
                        ))
                        .build();
            }

            @Override
            public String processorCode() {
                return FileParsePipelineOrchestratorTest.processorCode(FileParseStageCode.PREPROCESS);
            }

            @Override
            public String processorVersion() {
                return "v1";
            }

            @Override
            public FileParseStageCode stageCode() {
                return FileParseStageCode.PREPROCESS;
            }

            @Override
            public Set<FileParseExecutionTarget> allowedTargets() {
                return Set.of(FileParseExecutionTarget.IN_PROCESS);
            }

            @Override
            public boolean skippable() {
                return false;
            }

            @Override
            public long maximumInputBytes() {
                return 1024 * 1024;
            }

            @Override
            public long maximumOutputBytes() {
                return 1024 * 1024;
            }

            @Override
            public FileParseProcessorResult execute(FileParseProcessorContext context) {
                FileParseArtifact page = context.workspaceWriter().addArtifact(new FileParseArtifactWrite(
                        context.tenantId(),
                        context.sourceAppId(),
                        context.requestId(),
                        null,
                        context.stageReceiptId(),
                        FileParseArtifactRole.PREPROCESS_PAGE,
                        "file-page-1",
                        "image/png",
                        128L,
                        OUTPUT_CHECKSUM,
                        0,
                        "page-1",
                        800,
                        1000,
                        true,
                        true,
                        Map.of("safeFilename", "page-1.png"),
                        "SYSTEM",
                        null,
                        "async-job:4001"
                ));
                FileParseGroup group = context.workspaceWriter().upsertGroup(new FileParseGroupWrite(
                        context.tenantId(),
                        context.sourceAppId(),
                        context.requestId(),
                        "input-1",
                        "document",
                        0,
                        FileParseGroupState.DRAFT,
                        BigDecimal.ONE,
                        Map.of("artifactCount", 1),
                        "SYSTEM",
                        null,
                        "async-job:4001"
                ));
                var checkpoint = context.workspaceWriter().openCheckpoint(new FileParseCheckpointWrite(
                        context.tenantId(),
                        context.sourceAppId(),
                        context.requestId(),
                        4001L,
                        context.stageCode(),
                        2,
                        1,
                        io.saasforge.fileparsing.core.workspace.FileParseCheckpointType.MANUAL_CONTINUE,
                        OBJECT_MAPPER.createObjectNode().put("reason", "manual confirmation"),
                        Map.of("reason", "manual confirmation"),
                        CLOCK.instant().plusSeconds(300),
                        "SYSTEM",
                        null,
                        "async-job:4001"
                ));
                return new FileParseProcessorResult(
                        FileParseStageOutcome.WAITING_CONFIRMATION,
                        context.safeInputs(),
                        List.of(),
                        List.of(page.artifactId()),
                        List.of(group.groupId()),
                        List.of(),
                        Optional.of(checkpoint.checkpointId())
                );
            }
        };
    }

    private static final class InMemoryFileParseProfileRepository implements FileParseProfileRepository {
        @Override public java.util.List<HistoryVersion> pageHistory(Long appId, Long profileId, String code, int offset, int limit) {
            throw new UnsupportedOperationException("Native history tested with PostgreSQL");
        }
        @Override public long countHistory(Long appId, Long profileId) {
            throw new UnsupportedOperationException("Native history tested with PostgreSQL");
        }
        @Override public java.util.Optional<HistoryVersion> findHistoryVersion(Long appId, Long profileId, String code, Long id) {
            throw new UnsupportedOperationException("Native history tested with PostgreSQL");
        }

        private final FileParseProfileVersion version;

        private InMemoryFileParseProfileRepository(FileParseProfileVersion version) {
            this.version = version;
        }

        @Override
        public Optional<FileParseProfile> findProfile(Long appId, String profileCode) {
            return Optional.empty();
        }

        @Override
        public Optional<FileParseProfileVersion> findVersion(Long appId, String profileCode, int versionNo) {
            if (version.appId().equals(appId)
                    && version.profileCode().equals(profileCode)
                    && version.versionNo() == versionNo) {
                return Optional.of(version);
            }
            return Optional.empty();
        }

        @Override
        public FileParseProfileVersion savePublishedSnapshot(
                FileParseProfile profile,
                FileParseProfileVersion version
        , io.saasforge.fileparsing.port.FileParseProfilePublication publication, java.time.Instant now) {
            throw new UnsupportedOperationException();
        }

        @Override
        public io.saasforge.fileparsing.port.FileParseProfileRepository.StoredVersion insertDraftProfile(
            io.saasforge.fileparsing.core.profile.FileParseProfile profile,
            io.saasforge.fileparsing.core.profile.FileParseProfileVersion version,
            Long actorUserId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: insertDraftProfile");
        }

        @Override
        public io.saasforge.fileparsing.port.FileParseProfileRepository.StoredVersion insertDraftVersion(
            io.saasforge.fileparsing.core.profile.FileParseProfileVersion version,
            Long actorUserId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: insertDraftVersion");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.core.profile.FileParseProfileVersion> findCurrentPublishedVersion(Long appId, String profileCode) {
            throw new AssertionError("Unused repository capability: findCurrentPublishedVersion");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.core.profile.FileParseProfileVersion> findVersionById(Long appId, Long profileVersionId) {
            throw new AssertionError("Unused repository capability: findVersionById");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseProfileRepository.StoredProfile> listStoredProfiles(Long appId) {
            throw new AssertionError("Unused repository capability: listStoredProfiles");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.port.FileParseProfileRepository.StoredProfile> findStoredProfile(Long appId, String profileCode) {
            throw new AssertionError("Unused repository capability: findStoredProfile");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseProfileRepository.StoredVersion> listStoredVersions(Long appId, Long profileId, String profileCode) {
            throw new AssertionError("Unused repository capability: listStoredVersions");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.port.FileParseProfileRepository.StoredVersion> findDraftVersion(Long appId, Long profileId, String profileCode) {
            throw new AssertionError("Unused repository capability: findDraftVersion");
        }

        @Override
        public boolean updateDraftVersion(
            io.saasforge.fileparsing.core.profile.FileParseProfileVersion version,
            long expectedRowVersionNo,
            Long actorUserId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: updateDraftVersion");
        }

        @Override
        public boolean publishDraftVersion(
            io.saasforge.fileparsing.core.profile.FileParseProfile profile,
            io.saasforge.fileparsing.core.profile.FileParseProfileVersion version,
            long expectedVersionRowVersionNo,
            Long actorUserId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: publishDraftVersion");
        }

        @Override
        public boolean updateProfileStatus(
            Long appId,
            String profileCode,
            io.saasforge.fileparsing.core.profile.FileParseProfile.Status status,
            long expectedProfileRowVersionNo,
            Long actorUserId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: updateProfileStatus");
        }
}

    private static final class InMemoryFileParseCandidateItemRepository implements FileParseCandidateItemRepository {

        @Override
        public List<FileParseCandidateItemRepository.ReadBinding> findByRequestIds(Long tenantId, Long sourceAppId, List<Long> requestIds) {
            return requestIds.stream().flatMap(id -> findByRequestId(tenantId, sourceAppId, id).stream())
                    .map(FileParseCandidateItemRepository.ReadBinding::from).toList();
        }

        private final List<FileParseCandidateItem> items = new ArrayList<>();

        @Override
        public StateCounts countStatesByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            throw new AssertionError("Unused repository capability: countStatesByRequestId");
        }

        @Override
        public void save(FileParseCandidateItem item) {
            items.add(item);
        }

        @Override
        public List<FileParseCandidateItem> findByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            return items.stream()
                    .filter(item -> item.tenantId().equals(tenantId)
                            && item.sourceAppId().equals(sourceAppId)
                            && item.requestId().equals(requestId))
                    .toList();
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.core.workspace.FileParseCandidateItem> findById(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long candidateItemId
    ) {
            throw new AssertionError("Unused repository capability: findById");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.core.workspace.FileParseCandidateItem> findByIdForUpdate(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long candidateItemId
    ) {
            throw new AssertionError("Unused repository capability: findByIdForUpdate");
        }

        @Override
        public boolean compareAndSetReviewState(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long candidateItemId,
            long expectedVersionNo,
            String expectedCandidateDigest,
            io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState nextState,
            String updatedByType,
            Long updatedById,
            String updatedByRef,
            java.time.Instant updatedAt,
            java.util.Map<String, Object> safeSummary
    ) {
            throw new AssertionError("Unused repository capability: compareAndSetReviewState");
        }

        @Override
        public boolean compareAndSetDeletedState(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long candidateItemId,
            long expectedVersionNo,
            String expectedCandidateDigest,
            String updatedByType,
            Long updatedById,
            String updatedByRef,
            java.time.Instant updatedAt,
            java.util.Map<String, Object> safeSummary
    ) {
            throw new AssertionError("Unused repository capability: compareAndSetDeletedState");
        }
}

    private static final class InMemoryFileParseArtifactRepository implements FileParseArtifactRepository {

        private final List<FileParseArtifact> artifacts = new ArrayList<>();

        @Override
        public void save(FileParseArtifact artifact) {
            artifacts.add(artifact);
        }

        @Override
        public List<FileParseArtifact> findByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            return artifacts.stream()
                    .filter(artifact -> artifact.tenantId().equals(tenantId))
                    .filter(artifact -> artifact.sourceAppId().equals(sourceAppId))
                    .filter(artifact -> artifact.requestId().equals(requestId))
                    .toList();
        }

        @Override
        public List<FileParseArtifact> findByRole(
                Long tenantId,
                Long sourceAppId,
                Long requestId,
                FileParseArtifactRole role
        ) {
            return artifacts.stream()
                    .filter(artifact -> artifact.tenantId().equals(tenantId))
                    .filter(artifact -> artifact.sourceAppId().equals(sourceAppId))
                    .filter(artifact -> artifact.requestId().equals(requestId))
                    .filter(artifact -> artifact.artifactRole() == role)
                    .toList();
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.core.workspace.FileParseArtifact> findByRequestIds(Long tenantId, Long sourceAppId, java.util.List<Long> requestIds) {
            throw new AssertionError("Unused repository capability: findByRequestIds");
        }
}

    private static final class InMemoryFileParseGroupRepository implements FileParseGroupRepository {

        @Override
        public List<FileParseGroup> findByRequestIds(Long tenantId, Long sourceAppId, List<Long> requestIds) {
            return requestIds.stream().flatMap(id -> findByRequestId(tenantId, sourceAppId, id).stream()).toList();
        }

        private final List<FileParseGroup> groups = new ArrayList<>();
        private final List<FileParseGroupItem> groupItems = new ArrayList<>();

        @Override
        public void save(FileParseGroup group) {
            groups.add(group);
        }

        @Override
        public List<FileParseGroup> findByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            return groups.stream()
                    .filter(group -> group.tenantId().equals(tenantId))
                    .filter(group -> group.sourceAppId().equals(sourceAppId))
                    .filter(group -> group.requestId().equals(requestId))
                    .toList();
        }

        @Override
        public Optional<FileParseGroup> findByGroupCode(
                Long tenantId,
                Long sourceAppId,
                Long requestId,
                String groupCode
        ) {
            return groups.stream()
                    .filter(group -> group.tenantId().equals(tenantId))
                    .filter(group -> group.sourceAppId().equals(sourceAppId))
                    .filter(group -> group.requestId().equals(requestId))
                    .filter(group -> group.groupCode().equals(groupCode))
                    .findFirst();
        }

        @Override
        public List<FileParseGroupItem> findItemsByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            return groupItems.stream()
                    .filter(item -> item.tenantId().equals(tenantId))
                    .filter(item -> item.sourceAppId().equals(sourceAppId))
                    .filter(item -> item.requestId().equals(requestId))
                    .toList();
        }

        @Override
        public boolean compareAndUpdate(FileParseGroup group, long expectedVersionNo) {
            for (int index = 0; index < groups.size(); index++) {
                FileParseGroup existing = groups.get(index);
                if (existing.groupId().equals(group.groupId()) && existing.versionNo() == expectedVersionNo) {
                    groups.set(index, group);
                    return true;
                }
            }
            return false;
        }

        @Override
        public void replaceGroupItems(
                Long tenantId,
                Long sourceAppId,
                Long requestId,
                Long groupId,
                List<FileParseGroupItem> items
        ) {
            groupItems.removeIf(item -> item.tenantId().equals(tenantId)
                    && item.sourceAppId().equals(sourceAppId)
                    && item.requestId().equals(requestId)
                    && item.groupId().equals(groupId));
            groupItems.addAll(items);
        }
    }

    private static final class InMemoryFileParseRequestRepository implements FileParseRequestRepository {

        private final FileParseRequestSnapshot snapshot;
        private FileParseRequestStatus status;
        private Long activeCheckpointId;
        private FileParseStageCode currentStageCode;
        private int artifactCount;
        private int groupCount;
        private int candidateItemCount;
        private int blockingIssueCount;
        private int warningIssueCount;
        private long versionNo;

        private InMemoryFileParseRequestRepository(FileParseRequestSnapshot snapshot) {
            this.snapshot = snapshot;
            this.status = snapshot.status();
            this.activeCheckpointId = snapshot.activeCheckpointId();
            this.currentStageCode = snapshot.currentStageCode();
            this.artifactCount = snapshot.artifactCount();
            this.groupCount = snapshot.groupCount();
            this.candidateItemCount = snapshot.candidateItemCount();
            this.blockingIssueCount = snapshot.blockingIssueCount();
            this.warningIssueCount = snapshot.warningIssueCount();
            this.versionNo = snapshot.versionNo();
        }

        @Override
        public void save(FileParseRequestSnapshot request) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<FileParseRequest> findById(Long tenantId, Long sourceAppId, Long requestId) {
            return findByIdForUpdate(tenantId, sourceAppId, requestId);
        }

        @Override
        public Optional<FileParseRequest> findByIdForUpdate(Long tenantId, Long sourceAppId, Long requestId) {
            if (snapshot.tenantId().equals(tenantId)
                    && snapshot.sourceAppId().equals(sourceAppId)
                    && snapshot.requestId().equals(requestId)) {
                return Optional.of(FileParseRequest.rehydrate(
                        requestId,
                        status,
                        currentStageCode,
                        activeCheckpointId,
                        versionNo
                ));
            }
            return Optional.empty();
        }

        @Override
        public Optional<FileParseRequestSnapshot> findSnapshotById(Long tenantId, Long sourceAppId, Long requestId) {
            if (snapshot.tenantId().equals(tenantId)
                    && snapshot.sourceAppId().equals(sourceAppId)
                    && snapshot.requestId().equals(requestId)) {
                return Optional.of(snapshot);
            }
            return Optional.empty();
        }

        @Override
        public Optional<FileParseRequest> findByIdempotencyKey(
                Long tenantId,
                Long sourceAppId,
                String profileCode,
                String idempotencyKey
        ) {
            return Optional.empty();
        }

        @Override
        public Optional<FileParseRequestSnapshot> findSnapshotByIdempotencyKey(
                Long tenantId,
                Long sourceAppId,
                String profileCode,
                String idempotencyKey
        ) {
            return Optional.empty();
        }

        @Override
        public boolean compareAndSetStatus(
                Long tenantId,
                Long sourceAppId,
                Long requestId,
                long expectedVersionNo,
                FileParseRequestStatus nextStatus,
                Instant now
        ) {
            if (versionNo != expectedVersionNo) {
                return false;
            }
            status = nextStatus;
            versionNo++;
            return true;
        }

        @Override
        public boolean compareAndSetState(
                Long tenantId,
                Long sourceAppId,
                Long requestId,
                long expectedVersionNo,
                FileParseRequestStatus nextStatus,
                FileParseStageCode currentStageCode,
                Long activeCheckpointId,
                Instant now
        ) {
            if (versionNo != expectedVersionNo) {
                return false;
            }
            status = nextStatus;
            this.activeCheckpointId = activeCheckpointId;
            this.currentStageCode = currentStageCode;
            versionNo++;
            return true;
        }

        @Override
        public boolean compareAndSetState(
                Long tenantId,
                Long sourceAppId,
                Long requestId,
                long expectedVersionNo,
                FileParseRequestStatus nextStatus,
                FileParseStageCode currentStageCode,
                Long activeCheckpointId,
                int artifactCount,
                int groupCount,
                int candidateItemCount,
                int blockingIssueCount,
                int warningIssueCount,
                Instant now
        ) {
            if (!compareAndSetState(
                    tenantId,
                    sourceAppId,
                    requestId,
                    expectedVersionNo,
                    nextStatus,
                    currentStageCode,
                    activeCheckpointId,
                    now
            )) {
                return false;
            }
            this.artifactCount = artifactCount;
            this.groupCount = groupCount;
            this.candidateItemCount = candidateItemCount;
            this.blockingIssueCount = blockingIssueCount;
            this.warningIssueCount = warningIssueCount;
            return true;
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> findStatusSnapshots(
            Long tenantId, Long sourceAppId, String profileCode, String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope, java.util.List<Long> requestIds
    ) {
            throw new AssertionError("Unused repository capability: findStatusSnapshots");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.port.FileParseRequestSnapshot> findSnapshotByIdForUpdate(Long tenantId, Long sourceAppId, Long requestId) {
            throw new AssertionError("Unused repository capability: findSnapshotByIdForUpdate");
        }

        @Override
        public boolean markDetailStatusRevealed(Long tenantId, Long sourceAppId, Long requestId) {
            throw new AssertionError("Unused repository capability: markDetailStatusRevealed");
        }

        @Override
        public boolean resetForRetry(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: resetForRetry");
        }

        @Override
        public boolean compareAndSetStatus(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            io.saasforge.fileparsing.core.request.FileParseRequestStatus nextStatus,
            Long activeCheckpointId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: compareAndSetStatus");
        }

        @Override
        public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope
    ) {
            throw new AssertionError("Unused repository capability: countByScope");
        }

        @Override
        public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope
    ) {
            throw new AssertionError("Unused repository capability: countByScope");
        }

        @Override
        public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            java.util.List<io.saasforge.fileparsing.core.request.FileParseRequestStatus> statuses
    ) {
            throw new AssertionError("Unused repository capability: countByScope");
        }

        @Override
        public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            java.util.List<io.saasforge.fileparsing.core.request.FileParseRequestStatus> statuses
    ) {
            throw new AssertionError("Unused repository capability: countByScope");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            int offset,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: pageByScope");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            int offset,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: pageByScope");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            java.util.List<io.saasforge.fileparsing.core.request.FileParseRequestStatus> statuses,
            int offset,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: pageByScope");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            java.util.List<io.saasforge.fileparsing.core.request.FileParseRequestStatus> statuses,
            int offset,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: pageByScope");
        }
}

    private static final class InMemoryFileParseStageReceiptRepository extends io.saasforge.fileparsing.StageOutputMemory {

        private final List<FileParseStageReceiptSnapshot> receipts = new ArrayList<>();

        private final Map<Long,List<io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef>> flows=new LinkedHashMap<>();
        @Override public Optional<io.saasforge.fileparsing.port.FileParseFlowOpenReceipt> findOpenFlow(Long tenant,Long app,Long request,Long job,FileParseStageCode stage) {
            return receipts.stream().filter(r -> r.tenantId().equals(tenant) && r.sourceAppId().equals(app) && r.requestId().equals(request) && r.asyncJobId().equals(job) && r.stageCode()==stage
                    && (r.status()==FileParseStageReceiptStatus.WAITING_NODES || r.status()==FileParseStageReceiptStatus.PREPARED) && flows.containsKey(r.receiptId()))
                    .findFirst().map(r -> new io.saasforge.fileparsing.port.FileParseFlowOpenReceipt(r,flows.get(r.receiptId())));
        }
        @Override public boolean deferFlowNodes(io.saasforge.fileparsing.port.FileParseFlowReceiptFence fence,List<io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef> active,Instant next,String reason,Instant now) {
            var expected=fence.receipt();for(int i=0;i<receipts.size();i++) {
                var current=receipts.get(i);if(!current.receiptId().equals(expected.receiptId()) || current.versionNo()!=expected.versionNo())continue;
                flows.put(current.receiptId(),List.copyOf(active));receipts.set(i,withOutput(current,null,FileParseStageReceiptStatus.WAITING_NODES,null,Map.of(),Map.of("reason","FLOW_NODES","waitReason",reason,"nextRunAt",next.toString()),"FLOW_WAITING_NODES",false,null,current.versionNo()+1));return true;
            }return false;
        }
        @Override public boolean completeFlowNodes(io.saasforge.fileparsing.port.FileParseFlowReceiptFence fence,FileParseStageReceiptStatus status,String digest,Map<String,Object> refs,Map<String,Object> metrics,String error,boolean retryable,Instant now) {
            for(int i=0;i<receipts.size();i++) {var current=receipts.get(i);if(!current.receiptId().equals(fence.receipt().receiptId()) || current.versionNo()!=fence.receipt().versionNo())continue;
                receipts.set(i,withOutput(current,findStageOutput(current.tenantId(),current.sourceAppId(),current.receiptId()).orElse(null),status,digest,refs,metrics,error,retryable,now,current.versionNo()+1));return true;
            }return false;
        }

        @Override
        public void save(FileParseStageReceiptSnapshot receipt) {
            if (receipt.status() == FileParseStageReceiptStatus.SUCCEEDED
                    || receipt.status() == FileParseStageReceiptStatus.WAITING_CONFIRMATION) {
                var outputs = new FileParseStageOutputService(this, new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(OBJECT_MAPPER), OBJECT_MAPPER);
                Map<String, Object> seedPayload = switch (receipt.stageCode()) {
                    case EXTRACT -> Map.of("extractedCandidate", Map.of("phase", "extract"));
                    case NORMALIZE -> Map.of("normalizedCandidate", Map.of("phase", "normalize"));
                    case BUILD_CANDIDATE -> Map.of("candidate", Map.of("documentType", "generic"));
                    default -> Map.of(receipt.stageCode().name().toLowerCase(), true);
                };
                var output = outputs.snapshot(
                        receipt.tenantId(), receipt.sourceAppId(), receipt.requestId(), receipt.receiptId(),
                        101L, receipt.stageCode(), receipt.requestGeneration(), receipt.stageAttempt(),
                        seedPayload
                );
                outputs.save(receipt.tenantId(), receipt.sourceAppId(), receipt.receiptId(), receipt.versionNo(), output);
                receipts.add(withOutput(receipt, output, receipt.status(), receipt.outputDigest(),
                        receipt.outputArtifactRefs(), receipt.safeMetrics(), receipt.errorCode(), receipt.retryable(),
                        receipt.completedAt(), receipt.versionNo()));
                return;
            }
            receipts.add(receipt);
        }

        @Override
        public List<FileParseStageReceiptSnapshot> claimDispatchPending(Long tenantId, Long sourceAppId, int limit) {
            return List.of();
        }

        @Override
        public List<FileParseStageReceiptSnapshot> findByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            return receipts.stream()
                    .filter(receipt -> receipt.tenantId().equals(tenantId)
                            && receipt.sourceAppId().equals(sourceAppId)
                            && receipt.requestId().equals(requestId))
                    .toList();
        }

        @Override public Optional<FileParseStageReceiptSnapshot> findById(Long tenantId, Long sourceAppId, Long receiptId) {
            return receipts.stream().filter(receipt -> receipt.tenantId().equals(tenantId)
                    && receipt.sourceAppId().equals(sourceAppId) && receipt.receiptId().equals(receiptId)).findFirst();
        }

        @Override
        public boolean completePrepared(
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
        ) {
            for (int index = 0; index < receipts.size(); index++) {
                FileParseStageReceiptSnapshot current = receipts.get(index);
                if (!current.tenantId().equals(tenantId)
                        || !current.sourceAppId().equals(sourceAppId)
                        || !current.receiptId().equals(receiptId)
                        || current.versionNo() != expectedVersionNo
                        || current.status() != FileParseStageReceiptStatus.PREPARED) {
                    continue;
                }
                receipts.set(index, withOutput(current, findStageOutput(tenantId, sourceAppId, receiptId).orElse(null),
                        nextStatus, outputDigest, outputArtifactRefs, safeMetrics, errorCode, retryable, completedAt,
                        current.versionNo() + 1));
                return true;
            }
            return false;
        }

        private static FileParseStageReceiptSnapshot withOutput(
                FileParseStageReceiptSnapshot current,
                io.saasforge.fileparsing.port.FileParseStageOutput output,
                FileParseStageReceiptStatus status,
                String outputDigest,
                Map<String, Object> outputArtifactRefs,
                Map<String, Object> safeMetrics,
                String errorCode,
                boolean retryable,
                Instant completedAt,
                long versionNo
        ) {
            return new FileParseStageReceiptSnapshot(
                    current.receiptId(), current.tenantId(), current.sourceAppId(), current.requestId(),
                    current.asyncJobId(), current.stageCode(), current.stageOrder(), current.processorCode(),
                    current.processorVersion(), current.stageAttempt(), current.jobAttempt(),
                    current.stageIdempotencyKey(), current.executionTarget(), current.invocationCode(), status,
                    current.inputDigest(), outputDigest, current.inputArtifactRefs(), outputArtifactRefs, safeMetrics,
                    errorCode, retryable, current.callbackDeadline(), current.createdAt(), current.dispatchedAt(), completedAt,
                    versionNo, current.requestGeneration(),
                    output == null ? null : output.payload(), output == null ? null : output.payloadDigest(),
                    output == null ? null : output.schemaVersion(), output == null ? Map.of() : output.safeContext(), null
            );
        }
    }

    private static final class InMemoryFileParseResultRepository implements FileParseResultRepository {

        private FileParseResultSnapshot savedResult;

        @Override
        public void save(FileParseResultSnapshot result) {
            savedResult = result;
        }

        @Override
        public Optional<FileParseResultSnapshot> findByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            return Optional.ofNullable(savedResult)
                    .filter(result -> result.tenantId().equals(tenantId)
                            && result.sourceAppId().equals(sourceAppId)
                            && result.requestId().equals(requestId));
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseResultSnapshot> findByRequestIds(
            Long tenantId,
            Long sourceAppId,
            java.util.List<Long> requestIds
    ) {
            throw new AssertionError("Unused repository capability: findByRequestIds");
        }
}

    private static final class RecordingFileParseMetrics implements FileParseMetrics {

        private final List<StageMetric> records = new ArrayList<>();

        @Override
        public void recordStage(
                String profileCode,
                FileParseStageCode stageCode,
                String processorCode,
                FileParseExecutionTarget target,
                FileParseStageOutcome outcome,
                String errorClass,
                Duration duration
        ) {
            records.add(new StageMetric(
                    profileCode,
                    stageCode,
                    processorCode,
                    target,
                    outcome,
                    errorClass,
                    duration.isNegative() ? Duration.ZERO : duration
            ));
        }
    }

    private record StageMetric(
            String profileCode,
            FileParseStageCode stageCode,
            String processorCode,
            FileParseExecutionTarget target,
            FileParseStageOutcome outcome,
            String errorClass,
            Duration duration
    ) {
    }

    private static final class TestTransactionManager extends org.springframework.transaction.support.AbstractPlatformTransactionManager {
        private int commits;
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object transaction, org.springframework.transaction.TransactionDefinition definition) { }
        @Override protected void doCommit(org.springframework.transaction.support.DefaultTransactionStatus status) { commits++; }
        @Override protected void doRollback(org.springframework.transaction.support.DefaultTransactionStatus status) { }
    }
}
