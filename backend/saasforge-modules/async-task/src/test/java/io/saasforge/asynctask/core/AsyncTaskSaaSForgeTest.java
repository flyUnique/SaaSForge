package io.saasforge.asynctask.core;

import io.saasforge.asynctask.adapter.memory.InMemoryAsyncJobRepository;
import io.saasforge.asynctask.adapter.trigger.MqAsyncJobTrigger;
import io.saasforge.asynctask.adapter.trigger.ThreadPoolAsyncJobTrigger;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.TraceContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class AsyncTaskSaaSForgeTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-07-06T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void submitsJobWithPendingStatusAndPayload() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9001L,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );

        AsyncJob job = service.submit(new SubmitAsyncJobCommand(1L, 1L, "catalog_lookup", "catalog_query", "catalog-query-1", Map.of("keyword", "SAMPLE"), 3));

        assertThat(job.jobId()).isEqualTo(9001L);
        assertThat(job.tenantId()).isEqualTo(1L);
        assertThat(job.jobType()).isEqualTo("catalog_lookup");
        assertThat(job.bizType()).isEqualTo("catalog_query");
        assertThat(job.bizId()).isEqualTo("catalog-query-1");
        assertThat(job.status()).isEqualTo(AsyncJobStatus.PENDING);
        assertThat(job.payload()).containsEntry("keyword", "SAMPLE");
        assertThat(job.triggerMode()).isEqualTo(AsyncJobTriggerMode.SCHEDULED);
        assertThat(job.priority()).isZero();
        assertThat(job.idempotencyKey()).isNull();
        assertThat(job.timeoutAt()).isNull();
        assertThat(job.progressPercent()).isZero();
        assertThat(job.progressDescription()).isEmpty();
        assertThat(job.startedAt()).isNull();
        assertThat(job.finishedAt()).isNull();
        assertThat(job.versionNo()).isZero();
        assertThat(job.requestedBy()).isEqualTo(AsyncJobRequester.system());
        assertThat(repository.findById(9001L)).get()
                .extracting(AsyncJob::jobId)
                .isEqualTo(job.jobId());
    }

    @Test
    void serviceRecordsSubmittedMetric() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        RecordingAsyncJobMetrics metrics = new RecordingAsyncJobMetrics();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9030L,
                clock,
                AsyncJobTrigger.scheduled(),
                metrics
        );

        service.submit(new SubmitAsyncJobCommand(1L, 1L, "pdf_generate", "order", "order-1", Map.of(), 1));

        assertThat(metrics.submitted).containsExactly("pdf_generate:order");
    }

    @Test
    void waitingInputSubmissionDoesNotTriggerAndKeepsTrustedRequester() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobTrigger trigger = mock(AsyncJobTrigger.class);
        org.mockito.Mockito.when(trigger.supports(org.mockito.ArgumentMatchers.any())).thenReturn(true);
        AsyncJobService service = new AsyncJobService(repository, () -> 9023L, clock, trigger);

        AsyncJob job = service.submitWaitingInput(
                new SubmitAsyncJobCommand(1L, 1L, "data_exchange_import", "data_exchange_template_version", "3001", Map.of("templateVersionId", "3001"), 3),
                new AsyncJobRequester(PrincipalType.SYS_USER, 7001L),
                "waiting for import source"
        );

        assertThat(job.status()).isEqualTo(AsyncJobStatus.WAITING_INPUT);
        assertThat(job.progressDescription()).isEqualTo("waiting for import source");
        assertThat(job.requestedBy().actorId()).isEqualTo(7001L);
        assertThat(repository.findById(9023L)).get()
                .extracting(AsyncJob::jobId)
                .isEqualTo(job.jobId());
        org.mockito.Mockito.verify(trigger, org.mockito.Mockito.never()).trigger(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void submitCommandCarriesSourceAppIdIntoAsyncJob() {
        SubmitAsyncJobCommand command = new SubmitAsyncJobCommand(
                101L,
                201L,
                "scheduled-http-callback",
                "scheduled_task",
                "9001",
                Map.of("triggerRecordId", 3001L),
                2,
                "scheduled_task:9001:2026-07-22T01:00:00Z",
                AsyncJobTriggerMode.SCHEDULED,
                0,
                Duration.ofMinutes(5)
        );

        AsyncJob job = AsyncJob.create(
                command,
                7001L,
                AsyncJobRequester.system(),
                "trace-1",
                Instant.parse("2026-07-22T01:00:00Z")
        );

        assertThat(job.tenantId()).isEqualTo(101L);
        assertThat(job.sourceAppId()).isEqualTo(201L);
    }

    @Test
    void waitingInputSubmissionRejectsNullOrBlankDescriptionWithoutPersistenceOrTrigger() {
        AsyncJobRepository repository = mock(AsyncJobRepository.class);
        AsyncJobTrigger trigger = mock(AsyncJobTrigger.class);
        org.mockito.Mockito.when(trigger.supports(org.mockito.ArgumentMatchers.any())).thenReturn(true);
        AsyncJobService service = new AsyncJobService(repository, () -> 9024L, clock, trigger);
        SubmitAsyncJobCommand command = new SubmitAsyncJobCommand(1L, 1L, "data_exchange_import", "data_exchange_template_version", "3001", Map.of("templateVersionId", "3001"), 3);
        AsyncJobRequester requester = new AsyncJobRequester(PrincipalType.SYS_USER, 7001L);

        assertThatThrownBy(() -> service.submitWaitingInput(command, requester, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("description must not be blank");
        assertThatThrownBy(() -> service.submitWaitingInput(command, requester, " \t"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("description must not be blank");
        verifyNoInteractions(repository, trigger);
    }

    @Test
    void submitsJobWithTenantContextAndRepositoryLookupIsTenantScoped() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9002L,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );

        AsyncJob job = service.submit(new SubmitAsyncJobCommand(2L, 1L, "company_register_submit", "workflow_instance", "workflow-tenant-a", Map.of("orderId", "order-tenant-a"), 2));

        assertThat(job.tenantId()).isEqualTo(2L);
        assertThat(repository.findById(2L, 9002L)).get()
                .extracting(AsyncJob::jobId)
                .isEqualTo(job.jobId());
        assertThat(repository.findById(3L, 9002L)).isEmpty();
    }

    @Test
    void submitSavesJobBeforeTriggeringAndCarriesTriggerMetadata() {
        List<String> events = new ArrayList<>();
        RecordingAsyncJobRepository repository = new RecordingAsyncJobRepository(events);
        RecordingAsyncJobTrigger trigger = new RecordingAsyncJobTrigger(events);
        AsyncJobService service = new AsyncJobService(repository, () -> 9003L, clock, trigger);

        TraceContext.setTraceId("4bf92f3577b34da6a3ce929d0e0e4736");
        AsyncJob job;
        try {
            job = service.submit(new SubmitAsyncJobCommand(1L, 1L, "company_register_submit", "workflow_instance", "workflow-1", Map.of("orderId", "order-1"), 2, "idem-order-1-company-register", AsyncJobTriggerMode.THREAD, 9, Duration.ofMinutes(30)));
        } finally {
            TraceContext.clear();
        }

        assertThat(job.idempotencyKey()).isEqualTo("idem-order-1-company-register");
        assertThat(job.triggerMode()).isEqualTo(AsyncJobTriggerMode.THREAD);
        assertThat(job.priority()).isEqualTo(9);
        assertThat(job.timeoutAt()).isEqualTo(Instant.parse("2026-07-06T00:30:00Z"));
        assertThat(job.traceId()).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
        assertThat(repository.findById(9003L)).get()
                .extracting(AsyncJob::jobId)
                .isEqualTo(job.jobId());
        assertThat(events).containsExactly("insert:9003", "trigger:9003");
    }

    @Test
    void submitOrGetReturnsExistingMatchingAttemptWithoutAllocatingOrPublishing() {
        SubmitAsyncJobCommand command = previewAttemptCommand();
        SubmitOrGetAsyncJobRepository repository = new SubmitOrGetAsyncJobRepository();
        repository.stored = storedAttempt(command, 9101L);
        AtomicInteger allocations = new AtomicInteger();
        List<String> triggerEvents = new ArrayList<>();
        RecordingAsyncJobMetrics metrics = new RecordingAsyncJobMetrics();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> {
                    allocations.incrementAndGet();
                    return 9102L;
                },
                clock,
                new RecordingAsyncJobTrigger(triggerEvents),
                metrics
        );

        AsyncJob result = service.submitOrGet(
                command,
                new AsyncJobRequester(PrincipalType.SYS_USER, 7001L)
        );

        assertThat(result).isSameAs(repository.stored);
        assertThat(allocations).hasValue(0);
        assertThat(repository.insertCalls).isZero();
        assertThat(metrics.submitted).isEmpty();
        assertThat(triggerEvents).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"jobType", "bizType", "bizId"})
    void submitOrGetRejectsIdempotencyKeyReuseForAnotherTrustedReference(String mismatch) {
        SubmitAsyncJobCommand command = previewAttemptCommand();
        SubmitAsyncJobCommand existingCommand = switch (mismatch) {
            case "jobType" -> previewAttemptCommand(command.sourceAppId(), "contract_generate", command.bizType(), command.bizId());
            case "bizType" -> previewAttemptCommand(command.sourceAppId(), command.jobType(), "CONTRACT_INSTANCE", command.bizId());
            case "bizId" -> previewAttemptCommand(command.sourceAppId(), command.jobType(), command.bizType(), "ctpr-other");
            default -> throw new AssertionError("unexpected mismatch: " + mismatch);
        };
        SubmitOrGetAsyncJobRepository repository = new SubmitOrGetAsyncJobRepository();
        repository.stored = storedAttempt(existingCommand, 9110L);
        AtomicInteger allocations = new AtomicInteger();
        List<String> triggerEvents = new ArrayList<>();
        RecordingAsyncJobMetrics metrics = new RecordingAsyncJobMetrics();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> {
                    allocations.incrementAndGet();
                    return 9111L;
                },
                clock,
                new RecordingAsyncJobTrigger(triggerEvents),
                metrics
        );

        assertThatThrownBy(() -> service.submitOrGet(command))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("idempotencyKey is already used by another async job");
        assertThat(allocations).hasValue(0);
        assertThat(repository.insertCalls).isZero();
        assertThat(metrics.submitted).isEmpty();
        assertThat(triggerEvents).isEmpty();
    }

    @Test
    void submitOrGetRequiresNonblankExecutionAttemptKeyBeforeRepositoryAccess() {
        SubmitOrGetAsyncJobRepository repository = new SubmitOrGetAsyncJobRepository();
        AtomicInteger allocations = new AtomicInteger();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> {
                    allocations.incrementAndGet();
                    return 9120L;
                },
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );

        assertThatThrownBy(() -> service.submitOrGet(previewAttemptCommandWithKey(null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("idempotencyKey must not be blank");
        assertThatThrownBy(() -> service.submitOrGet(previewAttemptCommandWithKey(" \t")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("idempotencyKey must not be blank");
        assertThat(repository.idempotencyReads).isZero();
        assertThat(repository.insertCalls).isZero();
        assertThat(allocations).hasValue(0);
    }

    @Test
    void submitOrGetSuccessfulInsertPublishesExactlyOnce() {
        SubmitOrGetAsyncJobRepository repository = new SubmitOrGetAsyncJobRepository();
        List<String> triggerEvents = new ArrayList<>();
        RecordingAsyncJobMetrics metrics = new RecordingAsyncJobMetrics();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9130L,
                clock,
                new RecordingAsyncJobTrigger(triggerEvents),
                metrics
        );

        AsyncJob result = service.submitOrGet(previewAttemptCommand());

        assertThat(result.jobId()).isEqualTo(9130L);
        assertThat(repository.stored).isSameAs(result);
        assertThat(repository.insertCalls).isEqualTo(1);
        assertThat(metrics.submitted).containsExactly("contract_template_preview:CONTRACT_TEMPLATE_PREVIEW");
        assertThat(triggerEvents).containsExactly("trigger:9130");
    }

    @Test
    void submitOrGetDuplicateRaceReturnsVisibleWinnerWithoutPublishingLoser(CapturedOutput output) {
        SubmitAsyncJobCommand command = previewAttemptCommand();
        SubmitOrGetAsyncJobRepository repository = new SubmitOrGetAsyncJobRepository();
        repository.raceWinner = storedAttempt(command, 9140L);
        DuplicateKeyException conflict = new DuplicateKeyException("simulated concurrent winner");
        repository.insertFailure = conflict;
        List<String> triggerEvents = new ArrayList<>();
        RecordingAsyncJobMetrics metrics = new RecordingAsyncJobMetrics();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9141L,
                clock,
                new RecordingAsyncJobTrigger(triggerEvents),
                metrics
        );

        AsyncJob result = service.submitOrGet(command);

        assertThat(result).isSameAs(repository.raceWinner);
        assertThat(repository.idempotencyReads).isEqualTo(2);
        assertThat(repository.insertCalls).isEqualTo(1);
        assertThat(metrics.submitted).isEmpty();
        assertThat(triggerEvents).isEmpty();
        assertThat(output.getOut()).doesNotContain("asyncJobSubmitted");
    }

    @Test
    void submitOrGetDuplicateRaceRejectsWinnerForAnotherBusinessReference() {
        SubmitAsyncJobCommand command = previewAttemptCommand();
        SubmitOrGetAsyncJobRepository repository = new SubmitOrGetAsyncJobRepository();
        repository.raceWinner = storedAttempt(
                previewAttemptCommand(command.sourceAppId(), command.jobType(), command.bizType(), "ctpr-other"),
                9142L
        );
        repository.insertFailure = new DuplicateKeyException("simulated mismatched concurrent winner");
        List<String> triggerEvents = new ArrayList<>();
        RecordingAsyncJobMetrics metrics = new RecordingAsyncJobMetrics();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9143L,
                clock,
                new RecordingAsyncJobTrigger(triggerEvents),
                metrics
        );

        assertThatThrownBy(() -> service.submitOrGet(command))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("idempotencyKey is already used by another async job");
        assertThat(repository.idempotencyReads).isEqualTo(2);
        assertThat(repository.insertCalls).isEqualTo(1);
        assertThat(metrics.submitted).isEmpty();
        assertThat(triggerEvents).isEmpty();
    }

    @Test
    void submitOrGetPropagatesUnrelatedInsertFailureWithoutPublishing() {
        SubmitOrGetAsyncJobRepository repository = new SubmitOrGetAsyncJobRepository();
        DataIntegrityViolationException failure = new DataIntegrityViolationException("other integrity failure");
        repository.insertFailure = failure;
        List<String> triggerEvents = new ArrayList<>();
        RecordingAsyncJobMetrics metrics = new RecordingAsyncJobMetrics();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9150L,
                clock,
                new RecordingAsyncJobTrigger(triggerEvents),
                metrics
        );

        assertThatThrownBy(() -> service.submitOrGet(previewAttemptCommand()))
                .isSameAs(failure);
        assertThat(repository.idempotencyReads).isEqualTo(1);
        assertThat(repository.insertCalls).isEqualTo(1);
        assertThat(metrics.submitted).isEmpty();
        assertThat(triggerEvents).isEmpty();
    }

    @Test
    void submitOrGetRethrowsOriginalDuplicateWhenWinnerCannotBeRead() {
        SubmitOrGetAsyncJobRepository repository = new SubmitOrGetAsyncJobRepository();
        DuplicateKeyException conflict = new DuplicateKeyException("simulated invisible winner");
        repository.insertFailure = conflict;
        List<String> triggerEvents = new ArrayList<>();
        RecordingAsyncJobMetrics metrics = new RecordingAsyncJobMetrics();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9160L,
                clock,
                new RecordingAsyncJobTrigger(triggerEvents),
                metrics
        );

        assertThatThrownBy(() -> service.submitOrGet(previewAttemptCommand()))
                .isSameAs(conflict);
        assertThat(repository.idempotencyReads).isEqualTo(2);
        assertThat(repository.insertCalls).isEqualTo(1);
        assertThat(metrics.submitted).isEmpty();
        assertThat(triggerEvents).isEmpty();
    }

    @Test
    void progressServiceUpdatesPercentAndDescription() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9004L,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        service.submit(new SubmitAsyncJobCommand(2L, 1L, "pdf_generate", "document", "doc-1", Map.of(), 1));
        AsyncJobProgressService progressService = new AsyncJobProgressService(repository, clock);

        AsyncJob updated = progressService.updateProgress(2L,
                1L,
                9004L,
                35,
                "rendering pdf pages");

        AsyncJob stored = repository.findById(2L, 9004L).orElseThrow();
        assertThat(updated.progressPercent()).isEqualTo(35);
        assertThat(updated.progressDescription()).isEqualTo("rendering pdf pages");
        assertThat(stored.progressPercent()).isEqualTo(35);
        assertThat(stored.progressDescription()).isEqualTo("rendering pdf pages");
        assertThat(stored.versionNo()).isEqualTo(1);
        assertThat(repository.findById(3L, 9004L)).isEmpty();
    }

    @Test
    void progressServiceRejectsInvalidProgress() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9005L,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        service.submit(new SubmitAsyncJobCommand(1L, 1L, "pdf_generate", "document", "doc-2", Map.of(), 1));
        AsyncJobProgressService progressService = new AsyncJobProgressService(repository, clock);

        assertThatThrownBy(() -> progressService.updateProgress(1L,
                1L,
                9005L,
                -1,
                "started"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("progressPercent must be between 0 and 100");
        assertThatThrownBy(() -> progressService.updateProgress(1L,
                1L,
                9005L,
                101,
                "finished"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("progressPercent must be between 0 and 100");
        assertThatThrownBy(() -> progressService.updateProgress(1L,
                1L,
                9005L,
                20,
                null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("progressDescription must not be null");
    }

    @Test
    void progressServiceUpdatesResultPayload() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9006L,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        service.submit(new SubmitAsyncJobCommand(2L, 1L, "pdf_generate", "document", "doc-3", Map.of(), 1));
        AsyncJobProgressService progressService = new AsyncJobProgressService(repository, clock);

        AsyncJob updated = progressService.updateResultPayload(2L,
                1L,
                9006L,
                Map.of("fileId", "file-1"));

        AsyncJob stored = repository.findById(2L, 9006L).orElseThrow();
        assertThat(updated.resultPayload()).containsEntry("fileId", "file-1");
        assertThat(stored.resultPayload()).containsEntry("fileId", "file-1");
        assertThat(stored.versionNo()).isEqualTo(1);
    }

    @Test
    void progressServiceUpsertsStepResultByStepName() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9018L,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        service.submit(new SubmitAsyncJobCommand(2L, 1L, "cloud_function_job", "document", "doc-4", Map.of(), 1));
        AsyncJobProgressService progressService = new AsyncJobProgressService(repository, clock);

        AsyncJob updated = progressService.updateStepResult(2L,
                1L,
                9018L,
                "invoke-cloud-function",
                AsyncJobStepStatus.SUCCEEDED,
                Map.of("externalTaskId", "cf-task-1"),
                null);
        assertThat(updated.steps())
                .extracting(AsyncJobStep::stepName, AsyncJobStep::status)
                .containsExactly(tuple("invoke-cloud-function", AsyncJobStepStatus.SUCCEEDED));

        AsyncJob replaced = progressService.updateStepResult(2L,
                1L,
                9018L,
                "invoke-cloud-function",
                AsyncJobStepStatus.FAILED,
                Map.of(),
                "remote rejected");

        assertThat(replaced.steps())
                .extracting(
                        AsyncJobStep::stepName,
                        AsyncJobStep::status,
                        AsyncJobStep::resultPayload,
                        AsyncJobStep::errorMessage
                )
                .containsExactly(tuple(
                        "invoke-cloud-function",
                        AsyncJobStepStatus.FAILED,
                        Map.of(),
                        "remote rejected"
                ));
        assertThat(repository.findById(2L, 9018L).orElseThrow().versionNo()).isEqualTo(2);
    }

    @Test
    void progressServiceThrowsNotFoundWhenJobIsMissingInTenant() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobProgressService progressService = new AsyncJobProgressService(repository, clock);

        assertThatThrownBy(() -> progressService.updateProgress(2L,
                1L,
                9999L,
                10,
                "starting"))
                .isInstanceOf(AsyncJobNotFoundException.class)
                .hasMessage("async job not found: 9999");
        assertThatThrownBy(() -> progressService.updateResultPayload(2L,
                1L,
                9999L,
                Map.of("fileId", "file-1")))
                .isInstanceOf(AsyncJobNotFoundException.class)
                .hasMessage("async job not found: 9999");
    }

    @Test
    void threadTriggerExecutesMatchingThreadJobById() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("thread_job", job -> AsyncJobResult.success(Map.of("done", true)))),
                clock,
                Duration.ofMinutes(1));
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9007L,
                clock,
                new ThreadPoolAsyncJobTrigger(worker, Runnable::run)
        );

        service.submit(new SubmitAsyncJobCommand(1L, 1L, "thread_job", "order", "order-thread", Map.of(), 1, null, AsyncJobTriggerMode.THREAD, 0, null));

        AsyncJob stored = repository.findById(9007L).orElseThrow();
        assertThat(stored.status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(stored.resultPayload()).containsEntry("done", true);
    }

    @Test
    void mqTriggerPublishesOnlyMqJobs() {
        List<AsyncJob> publishedJobs = new ArrayList<>();
        MqAsyncJobTrigger trigger = new MqAsyncJobTrigger(publishedJobs::add);
        AsyncJob mqJob = AsyncJob.create(1L, 1L, 9008L, "mq_job", "order", "order-mq", Map.of(), 1, null, AsyncJobTriggerMode.MQ, 0, null, null, clock.instant());
        AsyncJob scheduledJob = AsyncJob.create(1L, 1L, 9009L, "scheduled_job", "order", "order-scheduled", Map.of(), 1, null, AsyncJobTriggerMode.SCHEDULED, 0, null, null, clock.instant());

        trigger.trigger(mqJob);
        trigger.trigger(scheduledJob);

        assertThat(publishedJobs).containsExactly(mqJob);
    }

    @Test
    void workerRunsMatchingHandlerAndMarksJobSucceeded(CapturedOutput output) {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9010L,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        service.submit(new SubmitAsyncJobCommand(1L, 1L, "send_notice", "order", "order-1", Map.of("token", "secret-token"), 1));
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("send_notice", job -> AsyncJobResult.success(Map.of("messageId", "msg-1")))),
                clock,
                Duration.ofMinutes(1));

        boolean executed = worker.runNext();

        AsyncJob stored = repository.findById(9010L).orElseThrow();
        assertThat(executed).isTrue();
        assertThat(stored.status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(stored.attempts()).isEqualTo(1);
        assertThat(stored.resultPayload()).containsEntry("messageId", "msg-1");
        assertThat(stored.progressPercent()).isEqualTo(100);
        assertThat(stored.startedAt()).isEqualTo(Instant.parse("2026-07-06T00:00:00Z"));
        assertThat(stored.finishedAt()).isEqualTo(Instant.parse("2026-07-06T00:00:00Z"));
        assertThat(output.getOut())
                .contains("asyncJobStarted tenantId=1 jobId=9010 jobType=send_notice bizType=order bizId=order-1 attempt=1")
                .contains("asyncJobCompleted tenantId=1 jobId=9010 jobType=send_notice bizType=order bizId=order-1 status=SUCCEEDED")
                .doesNotContain("secret-token")
                .doesNotContain("messageId");
    }

    @Test
    void permanentAsyncFailureDoesNotScheduleAnotherAttempt() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9020L,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        service.submit(new SubmitAsyncJobCommand(1L, 1L, "ai_invocation", "ai_invocation", "9001", Map.of(), 3));
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("ai_invocation", job -> AsyncJobResult.permanentFailure("OUTPUT_SCHEMA_INVALID"))),
                clock,
                Duration.ofMinutes(1));

        worker.runNext();

        AsyncJob stored = repository.findById(9020L).orElseThrow();
        assertThat(stored.status()).isEqualTo(AsyncJobStatus.FAILED);
        assertThat(stored.attempts()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void workerPersistsExceptionTypeWhenTheFailureHasNoMessage(String message) {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9026L,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        service.submit(new SubmitAsyncJobCommand(1L, 1L, "metadata_install", "installation", "701", Map.of(), 1));
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("metadata_install", job -> {
                    throw new IllegalStateException(message.isEmpty() ? null : message);
                })),
                clock,
                Duration.ofMinutes(1));

        worker.runNext();

        AsyncJob stored = repository.findById(9026L).orElseThrow();
        assertThat(stored.status()).isEqualTo(AsyncJobStatus.FAILED);
        assertThat(stored.lastError()).isEqualTo("ASYNC_JOB_HANDLER_FAILED:java.lang.IllegalStateException");
    }

    @Test
    void permanentAsyncFailurePersistsSafeResultPayload() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9025L,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        service.submit(new SubmitAsyncJobCommand(1L, 1L, "account_verify", "external-site-account", "2001", Map.of(), 3));
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("account_verify", job -> AsyncJobResult.permanentFailure(
                        "EXTERNAL_AUTHENTICATION_FAILED",
                        Map.of(
                                "outcome", "AUTHENTICATION_FAILED",
                                "message", "HK_CR_AUTHENTICATION_FAILED"
                        )
                ))),
                clock,
                Duration.ofMinutes(1));

        worker.runNext();

        AsyncJob stored = repository.findById(9025L).orElseThrow();
        assertThat(stored.status()).isEqualTo(AsyncJobStatus.FAILED);
        assertThat(stored.resultPayload())
                .containsEntry("outcome", "AUTHENTICATION_FAILED")
                .containsEntry("message", "HK_CR_AUTHENTICATION_FAILED");
    }

    @Test
    void workerSchedulesRetryAndRearmsTimeoutWhenAttemptsRemain() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9011L,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        service.submit(new SubmitAsyncJobCommand(1L, 1L, "unstable_hook", "workflow_node", "node-1", Map.of(), 2, null, AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofMinutes(10)));
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("unstable_hook", job -> {
                    throw new IllegalStateException("remote unavailable");
                })),
                clock,
                Duration.ofMinutes(5));

        boolean executed = worker.runNext();

        AsyncJob stored = repository.findById(9011L).orElseThrow();
        assertThat(executed).isTrue();
        assertThat(stored.status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
        assertThat(stored.attempts()).isEqualTo(1);
        assertThat(stored.lastError()).isEqualTo("remote unavailable");
        assertThat(stored.nextRunAt()).isEqualTo(Instant.parse("2026-07-06T00:05:00Z"));
        assertThat(stored.timeoutAt()).isEqualTo(Instant.parse("2026-07-06T00:15:00Z"));
    }

    @Test
    void transitionLogsFailureResultErrorMessage(CapturedOutput output) {
        AsyncJob job = AsyncJob.create(1L, 1L, 9012L, "ai_invocation", "ai_invocation", "9001", Map.of(), 1, clock.instant());
        job.markRunning(clock.instant());
        AsyncJobResultTransitionService transitionService = new AsyncJobResultTransitionService(
                clock,
                Duration.ofMinutes(1),
                new AsyncHookDispatcher(List.of())
        );

        transitionService.apply(job, AsyncJobResult.permanentFailure("AI_INVOCATION_FAILED: provider detail"));

        assertThat(output).contains("AI_INVOCATION_FAILED: provider detail");
    }

    @Test
    void workerKeepsJobWaitingForInputWithoutSchedulingRetry() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9021L,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        service.submit(new SubmitAsyncJobCommand(1L, 1L, "external_account_verify", "external_site_account", "2001", Map.of(), 3));
        RecordingAsyncJobHook hook = new RecordingAsyncJobHook();
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("external_account_verify", job -> AsyncJobResult.waitingForInput(
                        "customer MFA required",
                        Map.of("challengeId", "7001")
                ))),
                clock,
                Duration.ofMinutes(1),
                new AsyncHookDispatcher(List.of(hook)));

        boolean executed = worker.runNext();

        AsyncJob stored = repository.findById(9021L).orElseThrow();
        assertThat(executed).isTrue();
        assertThat(stored.status()).isEqualTo(AsyncJobStatus.WAITING_INPUT);
        assertThat(stored.attempts()).isEqualTo(1);
        assertThat(stored.resultPayload()).containsEntry("challengeId", "7001");
        assertThat(hook.events).containsExactly("WAITING_INPUT:9021");
        assertThat(worker.runNext()).isFalse();
    }

    @Test
    void workerDoesNotRunPendingJobAfterTimeoutDeadline() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJob expiredPending = AsyncJob.create(1L, 1L, 9029L, "deadline_job", "order", "order-expired", Map.of(), 1, null, AsyncJobTriggerMode.SCHEDULED, 0, Duration.ZERO, null, clock.instant());
        repository.insert(expiredPending);
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("deadline_job", job -> AsyncJobResult.success(Map.of("executed", true)))),
                clock,
                Duration.ofMinutes(1));

        boolean executed = worker.runNext();

        assertThat(executed).isFalse();
        assertThat(repository.findById(9029L).orElseThrow().status()).isEqualTo(AsyncJobStatus.PENDING);
    }

    @Test
    void workerReloadsStepsWrittenByHandlerBeforeWaitingForCallback() {
        Long tenantId = 2L;
        Long jobId = 9027L;
        SnapshotAsyncJobRepository repository = new SnapshotAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> jobId,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        service.submit(new SubmitAsyncJobCommand(tenantId, 1L, "cloud_function_submit", "document", "doc-1", Map.of(), 3));
        AsyncJobProgressService progressService = new AsyncJobProgressService(repository, clock);
        RecordingAsyncJobHook hook = new RecordingAsyncJobHook();
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("cloud_function_submit", job -> {
                    progressService.updateProgress(job.tenantId(),
                1L,
                job.jobId(),
                65,
                "accepted by provider");
                    progressService.updateStepResult(job.tenantId(),
                job.sourceAppId(),
                job.jobId(),
                "submit-cloud-function-1-1",
                AsyncJobStepStatus.SUCCEEDED,
                Map.of("submissionState", "ACCEPTED", "invocationCode", "inv-1"),
                null);
                    return AsyncJobResult.waitingForCallback(
                            "accepted by provider",
                            Map.of("invocationCode", "inv-1")
                    );
                })),
                clock,
                Duration.ofMinutes(1),
                new AsyncHookDispatcher(List.of(hook)));

        worker.runById(jobId);

        AsyncJob stored = repository.findById(tenantId, jobId).orElseThrow();
        assertThat(stored.status()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK);
        assertThat(stored.progressPercent()).isEqualTo(65);
        assertThat(stored.progressDescription()).isEqualTo("accepted by provider");
        assertThat(stored.resultPayload()).containsEntry("invocationCode", "inv-1");
        assertThat(stored.steps()).extracting(AsyncJobStep::stepName)
                .containsExactly("submit-cloud-function-1-1");
        assertThat(hook.events).isEmpty();
    }

    @Test
    void workerPreservesSynchronousSuccessAndStepsAddedByHandlerAfterReload() {
        Long jobId = 9028L;
        SnapshotAsyncJobRepository repository = new SnapshotAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> jobId,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        service.submit(new SubmitAsyncJobCommand(1L, 1L, "multi_step_job", "document", "doc-2", Map.of(), 1));
        MultiStepExecutor stepExecutor = new MultiStepExecutor();
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("multi_step_job", job -> stepExecutor.execute(job, List.of(
                        new AsyncStep("prepare", current -> AsyncStepResult.success(Map.of("prepared", true)))
                )))),
                clock,
                Duration.ofMinutes(1));

        worker.runById(jobId);

        AsyncJob stored = repository.findById(jobId).orElseThrow();
        assertThat(stored.status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(stored.steps()).extracting(AsyncJobStep::stepName)
                .containsExactly("prepare");
    }

    @Test
    void workerMapsThrowingSuccessHookToRetryAndPersistsReloadedJob() {
        Long jobId = 9030L;
        SnapshotAsyncJobRepository repository = new SnapshotAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> jobId,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        service.submit(new SubmitAsyncJobCommand(1L, 1L, "hook_failure_job", "document", "doc-4", Map.of(), 2));
        AsyncJobHook throwingSuccessHook = new AsyncJobHook() {
            @Override
            public void onSucceeded(AsyncJob job) {
                throw new IllegalStateException("success hook failed");
            }
        };
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("hook_failure_job", job -> AsyncJobResult.success(Map.of("done", true)))),
                clock,
                Duration.ofMinutes(1),
                new AsyncHookDispatcher(List.of(throwingSuccessHook)));

        assertThatCode(() -> worker.runById(jobId)).doesNotThrowAnyException();

        AsyncJob stored = repository.findById(jobId).orElseThrow();
        assertThat(stored.status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
        assertThat(stored.status()).isNotEqualTo(AsyncJobStatus.RUNNING);
        assertThat(stored.attempts()).isEqualTo(1);
        assertThat(stored.lastError()).isEqualTo("success hook failed");
        assertThat(stored.nextRunAt()).isEqualTo(clock.instant().plus(Duration.ofMinutes(1)));
    }

    @Test
    void workerDoesNotDuplicateStepsAlreadyVisibleOnReload() {
        Long jobId = 9029L;
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> jobId,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        service.submit(new SubmitAsyncJobCommand(1L, 1L, "step_update_job", "document", "doc-3", Map.of(), 1));
        AsyncJobProgressService progressService = new AsyncJobProgressService(repository, clock);
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("step_update_job", job -> {
                    progressService.updateStepResult(job.tenantId(),
                job.sourceAppId(),
                job.jobId(),
                "submit",
                AsyncJobStepStatus.SUCCEEDED,
                Map.of("accepted", true),
                null);
                    return AsyncJobResult.success(Map.of());
                })),
                clock,
                Duration.ofMinutes(1));

        worker.runById(jobId);

        assertThat(repository.findById(jobId).orElseThrow().steps())
                .extracting(AsyncJobStep::stepName)
                .containsExactly("submit");
    }

    @Test
    void waitingCallbackIsNotRunnableAndCanTimeOut() {
        AsyncJob job = runningJobWithTimeout(clock.instant().plusSeconds(30));

        job.markWaitingCallback("accepted by provider", Map.of("invocationCode", "inv-1"), clock.instant());

        assertThat(job.status()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK);
        assertThat(job.runnableAt(clock.instant().plusSeconds(60))).isFalse();
        job.markTimedOut("ASYNC_CALLBACK_TIMEOUT", clock.instant().plusSeconds(60));
        assertThat(job.status()).isEqualTo(AsyncJobStatus.TIMEOUT);
    }

    @Test
    void onlyRunningJobCanWaitForCallback() {
        AsyncJob job = AsyncJob.create(1L, 1L, 9025L, "callback_job", "document", "doc-not-running", Map.of(), 1, clock.instant());

        assertThatThrownBy(() -> job.markWaitingCallback("accepted", Map.of(), clock.instant()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("only a running async job can wait for callback");
    }

    @Test
    void continueMovesWaitingCallbackToPendingWithoutIncrementingAttempt() {
        AsyncJob job = runningJobWithTimeout(clock.instant().plusSeconds(30));
        job.markWaitingCallback("remote stage", Map.of("stageCode", "EXTRACT"), clock.instant());
        int attempts = job.attempts();

        job.continueFromCallback(clock.instant().plusSeconds(1));

        assertThat(job.status()).isEqualTo(AsyncJobStatus.PENDING);
        assertThat(job.attempts()).isEqualTo(attempts);
        assertThat(job.nextRunAt()).isEqualTo(clock.instant().plusSeconds(1));
    }

    @Test
    void continueFromCallbackRejectsPendingAndRunningJobs() {
        AsyncJob pendingJob = AsyncJob.create(1L, 1L, 9031L, "callback_job", "document", "doc-pending", Map.of(), 1, clock.instant());
        AsyncJob runningJob = runningJobWithTimeout(clock.instant().plusSeconds(30));

        assertThatThrownBy(() -> pendingJob.continueFromCallback(clock.instant()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("async job is not waiting for callback");
        assertThatThrownBy(() -> runningJob.continueFromCallback(clock.instant()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("async job is not waiting for callback");
    }

    @Test
    void runningCancellationRecordsIntentAndDoesNotFinishImmediately() {
        AsyncJob job = runningJobWithTimeout(clock.instant().plusSeconds(30));

        job.requestCancellation(clock.instant());

        assertThat(job.status()).isEqualTo(AsyncJobStatus.RUNNING);
        assertThat(job.cancellationRequestedAt()).isEqualTo(clock.instant());
        assertThat(job.finishedAt()).isNull();
    }

    @Test
    void repeatedRunningCancellationKeepsOriginalIntent() {
        AsyncJob job = runningJobWithTimeout(clock.instant().plusSeconds(30));
        Instant requestedAt = clock.instant();
        job.requestCancellation(requestedAt);

        job.requestCancellation(requestedAt.plusSeconds(1));

        assertThat(job.status()).isEqualTo(AsyncJobStatus.RUNNING);
        assertThat(job.cancellationRequestedAt()).isEqualTo(requestedAt);
    }

    @Test
    void waitingCallbackCancellationIsImmediate() {
        AsyncJob job = runningJobWithTimeout(clock.instant().plusSeconds(30));
        job.markWaitingCallback("remote stage", Map.of("stageCode", "EXTRACT"), clock.instant());

        job.requestCancellation(clock.instant());

        assertThat(job.status()).isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(job.finishedAt()).isEqualTo(clock.instant());
    }

    @Test
    void cancellationAtSafePointOnlyCompletesRunningJobWithCancellationIntent() {
        AsyncJob job = runningJobWithTimeout(clock.instant().plusSeconds(30));

        assertThatThrownBy(() -> job.markCancelledAtSafePoint(clock.instant()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("async job cancellation was not requested");

        job.requestCancellation(clock.instant());
        job.markCancelledAtSafePoint(clock.instant().plusSeconds(1));

        assertThat(job.status()).isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(job.finishedAt()).isEqualTo(clock.instant().plusSeconds(1));
    }

    @Test
    void repositoryCancellationProbeMatchesOnlyCurrentTenantJobAndAttempt() {
        Long tenantId = 2L;
        Long jobId = 9032L;
        AsyncJobRepository repository = mock(AsyncJobRepository.class);
        AsyncJob job = AsyncJob.create(tenantId, 1L, jobId, "file_parse", "document", "doc-1", Map.of(), 3, clock.instant());
        job.markRunning(clock.instant());
        job.requestCancellation(clock.instant());
        when(repository.findById(tenantId, jobId)).thenReturn(Optional.of(job));
        RepositoryAsyncJobCancellationProbe probe = new RepositoryAsyncJobCancellationProbe(repository);

        assertThat(probe.isCancellationRequested(tenantId, jobId, 1)).isTrue();
        assertThat(probe.isCancellationRequested(tenantId, jobId, 2)).isFalse();
        assertThat(probe.isCancellationRequested(1L, jobId, 1)).isFalse();
        assertThat(probe.isCancellationRequested(tenantId, 9999L, 1)).isFalse();
    }

    @Test
    void asyncJobResultProtectsPreparationPayload() {
        AsyncJobResult immediateResult = new AsyncJobResult(AsyncJobResultOutcome.SUCCEEDED,
                false,
                Map.of("done", true),
                null,
                null,
                null);
        Map<String, Object> safePayload = new java.util.HashMap<>();
        safePayload.put("stageCode", "EXTRACT");
        AsyncJobWaitingCallbackPreparation preparation = new AsyncJobWaitingCallbackPreparation(
                "file_parse",
                safePayload
        );
        safePayload.put("stageCode", "MUTATED");

        AsyncJobResult cancelled = AsyncJobResult.cancelled("cancelled by request");
        AsyncJobResult prepared = AsyncJobResult.waitingForPreparedCallback(
                "remote stage",
                Map.of(),
                preparation
        );

        assertThat(immediateResult.preparation()).isNull();
        assertThat(preparation.safePayload()).containsEntry("stageCode", "EXTRACT");
        assertThatThrownBy(() -> preparation.safePayload().put("new", "value"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThat(cancelled.outcome()).isEqualTo(AsyncJobResultOutcome.CANCELLED);
        assertThat(cancelled.retryable()).isFalse();
        assertThat(prepared.preparation()).isSameAs(preparation);
    }

    @Test
    void asyncJobResultRejectsRetryableCancelledOutcomeFromPublicConstruction() {
        assertThatThrownBy(() -> new AsyncJobResult(AsyncJobResultOutcome.CANCELLED,
                true,
                Map.of(),
                "cancelled by request",
                null,
                null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("cancelled async job result must not be retryable");
    }

    @Test
    void onlyWaitingJobCanTimeOut() {
        AsyncJob job = AsyncJob.create(1L, 1L, 9026L, "callback_job", "document", "doc-not-waiting", Map.of(), 1, clock.instant());

        assertThatThrownBy(() -> job.markTimedOut("ASYNC_CALLBACK_TIMEOUT", clock.instant()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("only a waiting async job can time out");
    }

    @Test
    void timeoutScannerClosesWaitingInputAndWaitingCallback() {
        Long callbackJobId = 9024L;
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        repository.save(expiredWaitingInputJob());
        repository.save(expiredWaitingCallbackJob());
        RecordingAsyncJobHook hook = new RecordingAsyncJobHook();
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(),
                clock,
                Duration.ofMinutes(1),
                new AsyncHookDispatcher(List.of(hook)));

        assertThat(worker.expireTimedOutWaitingJobs(10)).isEqualTo(2);
        assertThat(repository.findById(callbackJobId).orElseThrow().status())
                .isEqualTo(AsyncJobStatus.TIMEOUT);
        assertThat(hook.events).containsExactly("FAILED:9023", "FAILED:9024");
    }

    @Test
    void controlServiceResumesWaitingInputJobWithinItsTenantAndTriggersIt() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9022L,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        service.submit(new SubmitAsyncJobCommand(2L, 1L, "external_account_verify", "external_site_account", "2002", Map.of(), 3));
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("external_account_verify", job -> AsyncJobResult.waitingForInput(
                        "customer MFA required",
                        Map.of("challengeId", "7002")
                ))),
                clock,
                Duration.ofMinutes(1));
        worker.runNext();
        List<String> events = new ArrayList<>();
        AsyncJobControlService controlService = new AsyncJobControlService(
                repository,
                clock,
                new RecordingAsyncJobTrigger(events)
        );

        AsyncJob resumed = controlService.resumeWaitingInput(2L, 1L, 9022L);

        assertThat(resumed.status()).isEqualTo(AsyncJobStatus.PENDING);
        assertThat(resumed.attempts()).isEqualTo(1);
        assertThat(resumed.retryBaselineAttempt()).isEqualTo(1);
        assertThat(events).containsExactly("trigger:9022");
        assertThatThrownBy(() -> controlService.resumeWaitingInput(3L, 1L, 9022L))
                .isInstanceOf(AsyncJobNotFoundException.class)
                .hasMessage("async job not found: 9022");
    }

    @Test
    void controlServiceTimesOutWaitingInputAtDeadlineWithoutTriggering() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        repository.insert(expiredWaitingInputJob());
        List<String> events = new ArrayList<>();
        RecordingAsyncJobHook hook = new RecordingAsyncJobHook();
        AsyncHookDispatcher dispatcher = new AsyncHookDispatcher(List.of(hook));
        AsyncJobControlService controlService = new AsyncJobControlService(
                repository,
                clock,
                new RecordingAsyncJobTrigger(events),
                new AsyncJobResultTransitionService(clock, Duration.ofMinutes(1), dispatcher)
        );

        AsyncJob timedOut = controlService.resumeWaitingInput(1L, 1L, 9023L);

        assertThat(timedOut.status()).isEqualTo(AsyncJobStatus.TIMEOUT);
        assertThat(timedOut.lastError()).isEqualTo("ASYNC_INPUT_TIMEOUT");
        assertThat(events).isEmpty();
        assertThat(hook.events).containsExactly("FAILED:9023");
    }

    @Test
    void controlServiceDispatchesFailedHookWhenWaitingInputIsTimedOutDirectly() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        repository.insert(expiredWaitingInputJob());
        RecordingAsyncJobHook hook = new RecordingAsyncJobHook();
        AsyncHookDispatcher dispatcher = new AsyncHookDispatcher(List.of(hook));
        AsyncJobControlService controlService = new AsyncJobControlService(
                repository,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled(),
                new AsyncJobResultTransitionService(clock, Duration.ofMinutes(1), dispatcher)
        );

        AsyncJob timedOut = controlService.timeoutWaitingInput(1L, 1L, 9023L, "manual timeout");

        assertThat(timedOut.status()).isEqualTo(AsyncJobStatus.TIMEOUT);
        assertThat(timedOut.lastError()).isEqualTo("manual timeout");
        assertThat(hook.events).containsExactly("FAILED:9023");
    }

    @Test
    void retryUsesSameJobIdAndRetainsSucceededStepsAndAttemptHistory() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        repository.insert(jobInState(
                2L,
                9101L,
                AsyncJobStatus.FAILED,
                2,
                null,
                Instant.parse("2026-07-05T22:00:00Z"),
                List.of(AsyncJobStep.succeeded("validate:rows", Map.of("rows", 20)))
        ));
        List<String> events = new ArrayList<>();
        AsyncJobControlService control = new AsyncJobControlService(
                repository,
                clock,
                new RecordingAsyncJobTrigger(events)
        );

        AsyncJob retried = control.retry(2L, 1L, 9101L);

        assertThat(retried.jobId()).isEqualTo(9101L);
        assertThat(retried.status()).isEqualTo(AsyncJobStatus.PENDING);
        assertThat(retried.attempts()).isEqualTo(2);
        assertThat(retried.progressPercent()).isZero();
        assertThat(retried.progressDescription()).isEqualTo("retry scheduled");
        assertThat(retried.lastError()).isNull();
        assertThat(retried.finishedAt()).isNull();
        assertThat(retried.steps()).extracting(AsyncJobStep::stepName).containsExactly("validate:rows");
        assertThat(events).containsExactly("trigger:9101");
    }

    @Test
    void retryRearmsTimeoutDeadlineAndMakesTimedOutJobRunnable() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        repository.insert(jobInState(
                2L,
                9110L,
                AsyncJobStatus.TIMEOUT,
                1,
                clock.instant(),
                clock.instant().minus(Duration.ofMinutes(10)),
                List.of()
        ));
        AsyncJobControlService control = new AsyncJobControlService(
                repository,
                clock,
                AsyncJobTrigger.scheduled()
        );
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("data_exchange_import", job -> AsyncJobResult.success(Map.of()))),
                clock,
                Duration.ofMinutes(1));

        AsyncJob retried = control.retry(2L, 1L, 9110L);
        boolean executed = worker.runNext();

        assertThat(retried.status()).isEqualTo(AsyncJobStatus.PENDING);
        assertThat(retried.nextRunAt()).isEqualTo(clock.instant());
        assertThat(retried.timeoutAt()).isEqualTo(clock.instant().plus(Duration.ofMinutes(10)));
        assertThat(executed).isTrue();
        assertThat(repository.findById(2L, 9110L)).get()
                .extracting(AsyncJob::status)
                .isEqualTo(AsyncJobStatus.SUCCEEDED);
    }

    @Test
    void runningCancellationRecordsIntentWhileInvalidRetryRemainsAnApplicationConflict() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        repository.insert(jobInState(2L, 9102L, AsyncJobStatus.RUNNING, 1, null, clock.instant(), List.of()));
        repository.insert(jobInState(2L, 9103L, AsyncJobStatus.TIMEOUT, 3, clock.instant(), clock.instant(), List.of()));
        repository.insert(jobInState(2L, 9109L, AsyncJobStatus.PENDING, 0, null, clock.instant(), List.of()));
        List<String> events = new ArrayList<>();
        AsyncJobControlService control = new AsyncJobControlService(
                repository,
                clock,
                new RecordingAsyncJobTrigger(events)
        );

        AsyncJob cancellationRequested = control.cancel(2L, 1L, 9102L);

        assertThat(cancellationRequested.status()).isEqualTo(AsyncJobStatus.RUNNING);
        assertThat(cancellationRequested.cancellationRequestedAt()).isEqualTo(clock.instant());
        assertThatThrownBy(() -> control.retry(2L, 1L, 9109L))
                .isInstanceOfSatisfying(ApplicationException.class, exception -> {
                    assertThat(exception.errorType()).isEqualTo(ErrorType.CONFLICT);
                    assertThat(exception.errorCode()).isEqualTo("ASYNC_JOB_RETRY_CONFLICT");
                });
        assertThat(control.retry(2L, 1L, 9103L).status()).isEqualTo(AsyncJobStatus.PENDING);
        assertThat(events).containsExactly("trigger:9103");
    }

    @Test
    void cancellationAcceptsOnlyCancellableStatesAndNeverTriggersExecution() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        repository.insert(jobInState(2L, 9104L, AsyncJobStatus.PENDING, 0, null, clock.instant(), List.of()));
        repository.insert(jobInState(2L, 9105L, AsyncJobStatus.WAITING_RETRY, 1, null, clock.instant(), List.of()));
        repository.insert(jobInState(2L, 9106L, AsyncJobStatus.WAITING_INPUT, 1, null, clock.instant(), List.of()));
        List<String> events = new ArrayList<>();
        AsyncJobControlService control = new AsyncJobControlService(
                repository,
                clock,
                new RecordingAsyncJobTrigger(events)
        );

        assertThat(control.cancel(2L, 1L, 9104L).status()).isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(control.cancel(2L, 1L, 9105L).status()).isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(control.cancel(2L, 1L, 9106L).status()).isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(repository.findById(2L, 9104L).orElseThrow().finishedAt()).isEqualTo(clock.instant());
        assertThat(events).isEmpty();
    }

    @Test
    void controlServiceDispatchesCancelledHookAfterTerminalCancellationIsPersisted() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        repository.insert(jobInState(2L, 9110L, AsyncJobStatus.PENDING, 0, null, clock.instant(), List.of()));
        repository.insert(jobInState(2L, 9111L, AsyncJobStatus.RUNNING, 1, null, clock.instant(), List.of()));
        RecordingAsyncJobHook hook = new RecordingAsyncJobHook();
        AsyncJobControlService control = new AsyncJobControlService(
                repository,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled(),
                new AsyncJobResultTransitionService(
                        clock,
                        Duration.ofMinutes(1),
                        new AsyncHookDispatcher(List.of(hook))
                )
        );

        assertThat(control.cancel(2L, 1L, 9110L).status()).isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(control.cancel(2L, 1L, 9110L).status()).isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(control.cancel(2L, 1L, 9111L).status()).isEqualTo(AsyncJobStatus.RUNNING);

        assertThat(hook.events).containsExactly("CANCELLED:9110");
    }

    @Test
    void deletionRejectsNonTerminalJobsAndIsTenantScoped() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        repository.insert(jobInState(2L, 9107L, AsyncJobStatus.RUNNING, 1, null, clock.instant(), List.of()));
        repository.insert(jobInState(2L, 9108L, AsyncJobStatus.SUCCEEDED, 1, null, clock.instant(), List.of()));
        AsyncJobControlService control = new AsyncJobControlService(repository, clock, io.saasforge.asynctask.port.AsyncJobTrigger.scheduled());

        assertThatThrownBy(() -> control.deleteTerminal(2L,
                1L,
                9107L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("only terminal async job can be deleted");
        assertThat(control.deleteTerminal(2L,
                1L,
                9108L)).isTrue();
        assertThat(repository.findById(2L, 9108L)).isEmpty();
        assertThatThrownBy(() -> control.deleteTerminal(3L,
                1L,
                9107L))
                .isInstanceOf(AsyncJobNotFoundException.class);
    }

    @Test
    void pageAlwaysScopesTenantAppliesFiltersAndUsesStableNewestFirstOrder() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        Instant createdAt = Instant.parse("2026-07-05T23:00:00Z");
        repository.insert(jobInState(2L, 9201L, AsyncJobStatus.FAILED, 1, null, createdAt, List.of()));
        repository.insert(jobInState(2L, 9202L, AsyncJobStatus.FAILED, 1, null, createdAt, List.of()));
        repository.insert(jobInState(3L, 9203L, AsyncJobStatus.FAILED, 1, null, createdAt.plusSeconds(10), List.of()));
        repository.insert(AsyncJob.create(2L, 1L, 9204L, "pdf_generate", "document", "doc-1", Map.of(), 1, createdAt.plusSeconds(20)));
        AsyncJobControlService control = new AsyncJobControlService(repository, clock, io.saasforge.asynctask.port.AsyncJobTrigger.scheduled());
        AsyncJobPageQuery query = new AsyncJobPageQuery(
                2L,
                "data_exchange_import",
                "data_exchange_template_version",
                "3001",
                AsyncJobStatus.FAILED,
                PrincipalType.SYS_USER,
                7001L,
                createdAt.minusSeconds(1),
                createdAt.plusSeconds(1),
                1,
                1
        );

        AsyncJobPage firstPage = control.page(query);
        AsyncJobPage secondPage = control.page(new AsyncJobPageQuery(
                query.tenantId(),
                query.jobType(),
                query.bizType(),
                query.bizId(),
                query.status(),
                query.requestedByType(),
                query.requestedById(),
                query.createdFrom(),
                query.createdTo(),
                2,
                1
        ));

        assertThat(firstPage.items()).extracting(AsyncJob::jobId).containsExactly(9202L);
        assertThat(secondPage.items()).extracting(AsyncJob::jobId).containsExactly(9201L);
        assertThat(firstPage.total()).isEqualTo(2);
        assertThat(firstPage.pageNo()).isEqualTo(1);
        assertThat(firstPage.pageSize()).isEqualTo(1);
    }

    @Test
    void pageFiltersSourceAppAndExcludedTypesBeforeTotalAndSlice() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        Instant createdAt = Instant.parse("2026-07-05T23:00:00Z");
        repository.insert(scopedPageJob(2L, 21L, 9251L, "contract_template_preview", createdAt.plusSeconds(4)));
        repository.insert(scopedPageJob(2L, 21L, 9252L, "ordinary", createdAt.plusSeconds(3)));
        repository.insert(scopedPageJob(2L, 22L, 9253L, "ordinary", createdAt.plusSeconds(2)));
        repository.insert(scopedPageJob(2L, 21L, 9254L, "ordinary", createdAt.plusSeconds(1)));
        java.util.HashSet<String> exclusions = new java.util.HashSet<>(Set.of("contract_template_preview"));
        AsyncJobPageQuery query = new AsyncJobPageQuery(
                2L, 21L, exclusions, null, null, null, null, null, null, null, null, 1, 1
        );
        exclusions.clear();

        AsyncJobPage first = repository.page(query);
        AsyncJobPage second = repository.page(new AsyncJobPageQuery(
                2L, 21L, query.excludedJobTypes(), null, null, null, null, null, null, null, null, 2, 1
        ));

        assertThat(query.excludedJobTypes()).containsExactly("contract_template_preview");
        assertThat(first.total()).isEqualTo(2);
        assertThat(first.items()).extracting(AsyncJob::jobId).containsExactly(9252L);
        assertThat(second.items()).extracting(AsyncJob::jobId).containsExactly(9254L);
    }

    private AsyncJob scopedPageJob(Long tenantId, Long sourceAppId, Long jobId, String jobType, Instant createdAt) {
        return AsyncJob.create(
                tenantId, sourceAppId, jobId, jobType, "document", "doc-1", Map.of(), 1,
                null, AsyncJobTriggerMode.SCHEDULED, 0, null, null, createdAt
        );
    }

    @Test
    void pageRejectsInvalidPageNumberAndSize() {
        assertThatThrownBy(() -> new AsyncJobPageQuery(
                2L, null, null, null, null, null, null, null, null, 0, 20
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("pageNo must be greater than or equal to 1");
        assertThatThrownBy(() -> new AsyncJobPageQuery(
                2L, null, null, null, null, null, null, null, null, 1, 101
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("pageSize must be between 1 and 100");
    }

    @Test
    void runningTimeoutExpiresOnlyDueRunningJobsAndDispatchesHookAfterPersistence() {
        List<String> events = new ArrayList<>();
        RecordingAsyncJobRepository repository = new RecordingAsyncJobRepository(events);
        repository.insert(jobInState(2L, 9301L, AsyncJobStatus.RUNNING, 1, clock.instant(), clock.instant(), List.of()));
        repository.insert(jobInState(
                2L,
                9302L,
                AsyncJobStatus.RUNNING,
                1,
                clock.instant().plusSeconds(1),
                clock.instant(),
                List.of()
        ));
        repository.insert(jobInState(2L, 9303L, AsyncJobStatus.WAITING_INPUT, 1, clock.instant(), clock.instant(), List.of()));
        events.clear();
        AsyncJobHook hook = new AsyncJobHook() {
            @Override
            public void onFailed(AsyncJob job) {
                events.add("hook:" + job.jobId());
            }
        };
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(),
                clock,
                Duration.ofMinutes(1),
                new AsyncHookDispatcher(List.of(hook)));

        int expired = worker.expireRunningJobs(10);

        assertThat(expired).isEqualTo(1);
        assertThat(repository.findById(2L, 9301L).orElseThrow().status()).isEqualTo(AsyncJobStatus.TIMEOUT);
        assertThat(repository.findById(2L, 9302L).orElseThrow().status()).isEqualTo(AsyncJobStatus.RUNNING);
        assertThat(repository.findById(2L, 9303L).orElseThrow().status()).isEqualTo(AsyncJobStatus.WAITING_INPUT);
        assertThat(events).containsExactly("claim-running-timeout:9301", "hook:9301");
    }

    @Test
    void runningTimeoutCannotBeOverwrittenByLateHandlerCompletion() {
        ManualClock testClock = new ManualClock(clock.instant());
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        repository.insert(jobInState(
                2L,
                9304L,
                AsyncJobStatus.PENDING,
                0,
                testClock.instant().plusSeconds(1),
                testClock.instant(),
                List.of()
        ));
        RecordingAsyncJobHook hook = new RecordingAsyncJobHook();
        AtomicReference<AsyncJobWorker> workerReference = new AtomicReference<>();
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("data_exchange_import", job -> {
                    testClock.advance(Duration.ofSeconds(1));
                    assertThat(workerReference.get().expireRunningJobs(10)).isEqualTo(1);
                    return AsyncJobResult.success(Map.of("late", true));
                })),
                testClock,
                Duration.ofMinutes(1),
                new AsyncHookDispatcher(List.of(hook)));
        workerReference.set(worker);

        assertThat(worker.runById(9304L)).isTrue();

        assertThat(repository.findById(2L, 9304L).orElseThrow().status()).isEqualTo(AsyncJobStatus.TIMEOUT);
        assertThat(hook.events).containsExactly("FAILED:9304");
    }

    @ParameterizedTest
    @ValueSource(strings = {"success", "waiting-input", "failure", "exception"})
    void olderAttemptOutcomeCannotOverwriteNewerRunningAttempt(String outcome) {
        Long jobId = switch (outcome) {
            case "success" -> 9305L;
            case "waiting-input" -> 9306L;
            case "failure" -> 9307L;
            case "exception" -> 9308L;
            default -> throw new IllegalArgumentException("unexpected outcome: " + outcome);
        };
        ManualClock testClock = new ManualClock(clock.instant());
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        repository.insert(jobInState(
                2L,
                jobId,
                AsyncJobStatus.PENDING,
                0,
                testClock.instant().plusSeconds(1),
                testClock.instant(),
                List.of()
        ));
        RecordingAsyncJobHook hook = new RecordingAsyncJobHook();
        AsyncJobControlService control = new AsyncJobControlService(repository, testClock, io.saasforge.asynctask.port.AsyncJobTrigger.scheduled());
        AtomicReference<AsyncJobWorker> workerReference = new AtomicReference<>();
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("data_exchange_import", job -> {
                    assertThat(job.attempts()).isEqualTo(1);
                    testClock.advance(Duration.ofSeconds(1));
                    assertThat(workerReference.get().expireRunningJobs(10)).isEqualTo(1);
                    assertThat(control.retry(2L, 1L, jobId).status()).isEqualTo(AsyncJobStatus.PENDING);

                    AsyncJob newerAttempt = repository.findById(2L, jobId).orElseThrow();
                    long expectedVersionNo = newerAttempt.versionNo();
                    newerAttempt.markRunning(testClock.instant());
                    assertThat(repository.updateIfVersionMatches(newerAttempt, expectedVersionNo)).isTrue();
                    assertThat(newerAttempt.attempts()).isEqualTo(2);

                    return switch (outcome) {
                        case "success" -> AsyncJobResult.success(Map.of("late", true));
                        case "waiting-input" -> AsyncJobResult.waitingForInput(
                                "late input request",
                                Map.of("late", true)
                        );
                        case "failure" -> AsyncJobResult.failure("late failure");
                        case "exception" -> throw new IllegalStateException("late exception");
                        default -> throw new IllegalArgumentException("unexpected outcome: " + outcome);
                    };
                })),
                testClock,
                Duration.ofMinutes(1),
                new AsyncHookDispatcher(List.of(hook)));
        workerReference.set(worker);

        assertThat(worker.runById(jobId)).isTrue();

        AsyncJob stored = repository.findById(2L, jobId).orElseThrow();
        assertThat(stored.status()).isEqualTo(AsyncJobStatus.RUNNING);
        assertThat(stored.attempts()).isEqualTo(2);
        assertThat(stored.resultPayload()).containsExactly(Map.entry("processedRows", 10));
        assertThat(stored.lastError()).isNull();
        assertThat(hook.events).containsExactly("FAILED:" + jobId);
    }

    @Test
    void multiStepExecutorStopsAtFailedStepAndRecordsStepResults() {
        AsyncJob job = AsyncJob.create(1L, 1L, 9012L, "company_registration_submit", "workflow_instance", "flow-1", Map.of(), 1, clock.instant());
        MultiStepExecutor executor = new MultiStepExecutor();

        AsyncJobResult result = executor.execute(job, List.of(
                new AsyncStep("prepare", current -> AsyncStepResult.success(Map.of("prepared", true))),
                new AsyncStep("submit", current -> AsyncStepResult.failure("remote rejected")),
                new AsyncStep("finish", current -> AsyncStepResult.success(Map.of("finished", true)))
        ));

        assertThat(result.succeeded()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("remote rejected");
        assertThat(job.steps())
                .extracting(AsyncJobStep::stepName, AsyncJobStep::status)
                .containsExactly(
                        tuple("prepare", AsyncJobStepStatus.SUCCEEDED),
                        tuple("submit", AsyncJobStepStatus.FAILED)
                );
    }

    @Test
    void schedulerRunsDueJobsAndDispatchesLifecycleHooks() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9013L,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        service.submit(new SubmitAsyncJobCommand(1L, 1L, "sync_deliverable", "workflow_node", "node-5", Map.of(), 1));
        RecordingAsyncJobHook hook = new RecordingAsyncJobHook();
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("sync_deliverable", job -> AsyncJobResult.success(Map.of("fileId", "file-1")))),
                clock,
                Duration.ofMinutes(1),
                new AsyncHookDispatcher(List.of(hook)));
        AsyncJobScheduler scheduler = new AsyncJobScheduler(worker);

        int executed = scheduler.runDueJobs(10);

        assertThat(executed).isEqualTo(1);
        assertThat(hook.events).containsExactly("SUCCEEDED:9013");
    }

    @Test
    void workerDispatchesCancelledLifecycleHookWhenHandlerReturnsCancelled() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9014L,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        service.submit(new SubmitAsyncJobCommand(1L, 1L, "cancelable_job", "workflow_node", "node-6", Map.of(), 1));
        RecordingAsyncJobHook hook = new RecordingAsyncJobHook();
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("cancelable_job", job -> AsyncJobResult.cancelled("handler cancelled"))),
                clock,
                Duration.ofMinutes(1),
                new AsyncHookDispatcher(List.of(hook)));

        boolean executed = worker.runById(9014L);

        assertThat(executed).isTrue();
        assertThat(repository.findById(9014L)).get()
                .extracting(AsyncJob::status)
                .isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(hook.events).containsExactly("CANCELLED:9014");
    }

    @Test
    void workerDispatchesCancelledLifecycleHookWhenRunningJobIsCancelledAtSafePoint() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9015L,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        service.submit(new SubmitAsyncJobCommand(2L, 1L, "safe_point_cancel_job", "workflow_node", "node-7", Map.of(), 1));
        RecordingAsyncJobHook hook = new RecordingAsyncJobHook();
        AsyncHookDispatcher dispatcher = new AsyncHookDispatcher(List.of(hook));
        AsyncJobResultTransitionService transitionService = new AsyncJobResultTransitionService(
                clock,
                Duration.ofMinutes(1),
                dispatcher
        );
        AsyncJobControlService control = new AsyncJobControlService(
                repository,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled(),
                transitionService
        );
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("safe_point_cancel_job", job -> {
                    control.cancel(2L, 1L, 9015L);
                    return AsyncJobResult.success(Map.of("late", true));
                })),
                clock,
                transitionService,
                dispatcher);

        boolean executed = worker.runById(9015L);

        assertThat(executed).isTrue();
        assertThat(repository.findById(2L, 9015L)).get()
                .extracting(AsyncJob::status)
                .isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(hook.events).containsExactly("CANCELLED:9015");
    }

    @Test
    void workerRestoresJobTraceContextForHandlersAndHooks() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9014L,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        TraceContext.setTraceId("11111111111111111111111111111111");
        try {
            service.submit(new SubmitAsyncJobCommand(1L, 1L, "trace_job", "order", "order-trace", Map.of(), 1));
        } finally {
            TraceContext.clear();
        }
        List<String> observedTraceIds = new ArrayList<>();
        RecordingTraceHook hook = new RecordingTraceHook(observedTraceIds);
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("trace_job", job -> {
                    observedTraceIds.add("handler:" + TraceContext.currentTraceId());
                    return AsyncJobResult.success(Map.of());
                })),
                clock,
                Duration.ofMinutes(1),
                new AsyncHookDispatcher(List.of(hook)));

        boolean executed = worker.runNext();

        assertThat(executed).isTrue();
        assertThat(observedTraceIds).containsExactly(
                "handler:11111111111111111111111111111111",
                "hook:11111111111111111111111111111111"
        );
        assertThat(TraceContext.getTraceId()).isEmpty();
    }

    @Test
    void workerRecordsExecutionMetricAndRestoresTraceMdc() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        TraceContext.setTraceId("11111111111111111111111111111111");
        try {
            new AsyncJobService(
                repository,
                () -> 9031L,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        )
                    .submit(new SubmitAsyncJobCommand(1L, 1L, "trace_job", "order", "order-1", Map.of(), 1));
        } finally {
            TraceContext.clear();
        }
        RecordingAsyncJobMetrics metrics = new RecordingAsyncJobMetrics();
        List<String> mdcTraceIds = new ArrayList<>();
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("trace_job", job -> {
                    mdcTraceIds.add(org.slf4j.MDC.get("traceId"));
                    return AsyncJobResult.success(Map.of());
                })),
                clock,
                Duration.ofMinutes(1),
                AsyncHookDispatcher.noop(),
                metrics);

        assertThat(worker.runNext()).isTrue();

        assertThat(mdcTraceIds).containsExactly("11111111111111111111111111111111");
        assertThat(metrics.executions).containsExactly("trace_job:SUCCEEDED");
        assertThat(org.slf4j.MDC.get("traceId")).isNull();
    }

    @Test
    void workerSkipsAlreadyClaimedJobWithoutChangingItsStatus() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                () -> 9015L,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        service.submit(new SubmitAsyncJobCommand(1L, 1L, "locked_job", "order", "order-6", Map.of(), 1));
        AsyncJob pending = repository.findById(9015L).orElseThrow();
        AsyncJob claimed = repository.claimById(9015L, clock.instant()).orElseThrow();
        assertThat(claimed.status()).isEqualTo(AsyncJobStatus.RUNNING);
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(handler("locked_job", job -> AsyncJobResult.success(Map.of()))),
                clock,
                Duration.ofMinutes(1));

        boolean executed = worker.runNext();

        AsyncJob stored = repository.findById(9015L).orElseThrow();
        assertThat(executed).isFalse();
        assertThat(stored.status()).isEqualTo(AsyncJobStatus.RUNNING);
        assertThat(stored.attempts()).isEqualTo(pending.attempts() + 1);
    }

    @Test
    void schedulerContinuesToNextRunnableJobWhenFirstJobIsAlreadyClaimed() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobService service = new AsyncJobService(
                repository,
                new SequentialJobIdSupplier(9016L, 9017L),
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        service.submit(new SubmitAsyncJobCommand(1L, 1L, "locked_job", "order", "order-7", Map.of(), 1));
        service.submit(new SubmitAsyncJobCommand(1L, 1L, "runnable_job", "order", "order-8", Map.of(), 1));
        assertThat(repository.claimById(9016L, clock.instant())).isPresent();
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(
                        handler("locked_job", job -> AsyncJobResult.success(Map.of())),
                        handler("runnable_job", job -> AsyncJobResult.success(Map.of("processed", true)))
                ),
                clock,
                Duration.ofMinutes(1));
        AsyncJobScheduler scheduler = new AsyncJobScheduler(worker);

        int executed = scheduler.runDueJobs(10);

        assertThat(executed).isEqualTo(1);
        assertThat(repository.findById(9016L).orElseThrow().status()).isEqualTo(AsyncJobStatus.RUNNING);
        assertThat(repository.findById(9017L).orElseThrow().status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
    }

    private AsyncJob runningJobWithTimeout(Instant timeoutAt) {
        AsyncJob job = AsyncJob.create(1L, 1L, 9023L, "callback_job", "document", "doc-callback", Map.of(), 1, null, AsyncJobTriggerMode.SCHEDULED, 0, Duration.between(clock.instant(), timeoutAt), null, clock.instant());
        job.markRunning(clock.instant());
        return job;
    }

    private AsyncJob expiredWaitingInputJob() {
        AsyncJob job = AsyncJob.create(1L, 1L, 9023L, "input_job", "document", "doc-input", Map.of(), 1, null, AsyncJobTriggerMode.SCHEDULED, 0, Duration.ZERO, null, clock.instant());
        job.markRunning(clock.instant());
        job.markWaitingInput("waiting for input", Map.of(), clock.instant());
        return job;
    }

    private AsyncJob expiredWaitingCallbackJob() {
        AsyncJob job = AsyncJob.create(1L, 1L, 9024L, "callback_job", "document", "doc-callback", Map.of(), 1, null, AsyncJobTriggerMode.SCHEDULED, 0, Duration.ZERO, null, clock.instant());
        job.markRunning(clock.instant());
        job.markWaitingCallback("accepted by provider", Map.of("invocationCode", "inv-1"), clock.instant());
        return job;
    }

    private AsyncJobHandler handler(String jobType, AsyncJobHandlerFunction function) {
        return new AsyncJobHandler() {
            @Override
            public String jobType() {
                return jobType;
            }

            @Override
            public AsyncJobResult handle(AsyncJob job) {
                return function.handle(job);
            }
        };
    }

    private AsyncJob jobInState(
            Long tenantId,
            Long jobId,
            AsyncJobStatus status,
            int attempts,
            Instant timeoutAt,
            Instant createdAt,
            List<AsyncJobStep> steps
    ) {
        boolean started = status != AsyncJobStatus.PENDING;
        boolean finished = status == AsyncJobStatus.SUCCEEDED
                || status == AsyncJobStatus.FAILED
                || status == AsyncJobStatus.CANCELLED
                || status == AsyncJobStatus.TIMEOUT;
        return AsyncJob.rehydrate(tenantId, 1L, jobId, new AsyncJobRequester(PrincipalType.SYS_USER, 7001L), "data_exchange_import", "data_exchange_template_version", "3001", Map.of("templateVersionId", "3001"), 3, "data-exchange:" + jobId, AsyncJobTriggerMode.SCHEDULED, 0, timeoutAt, "trace-" + jobId, createdAt, steps, status, attempts, 80, "processing rows", Map.of("processedRows", 10), finished ? "previous failure" : null, createdAt, started ? createdAt : null, finished ? createdAt.plusSeconds(30) : null, createdAt.plusSeconds(30), 4);
    }

    @FunctionalInterface
    private interface AsyncJobHandlerFunction {
        AsyncJobResult handle(AsyncJob job);
    }

    private static final class RecordingAsyncJobHook implements AsyncJobHook {
        private final List<String> events = new ArrayList<>();

        @Override
        public void onSucceeded(AsyncJob job) {
            events.add("SUCCEEDED:" + job.jobId());
        }

        @Override
        public void onFailed(AsyncJob job) {
            events.add("FAILED:" + job.jobId());
        }

        @Override
        public void onWaitingInput(AsyncJob job) {
            events.add("WAITING_INPUT:" + job.jobId());
        }

        @Override
        public void onCancelled(AsyncJob job) {
            events.add("CANCELLED:" + job.jobId());
        }
    }

    private static final class RecordingTraceHook implements AsyncJobHook {
        private final List<String> observedTraceIds;

        private RecordingTraceHook(List<String> observedTraceIds) {
            this.observedTraceIds = observedTraceIds;
        }

        @Override
        public void onSucceeded(AsyncJob job) {
            observedTraceIds.add("hook:" + TraceContext.currentTraceId());
        }
    }

    private static final class RecordingAsyncJobTrigger implements AsyncJobTrigger {
        private final List<String> events;

        private RecordingAsyncJobTrigger(List<String> events) {
            this.events = events;
        }

        @Override
        public boolean supports(io.saasforge.asynctask.core.AsyncJobTriggerMode mode) {
            return java.util.EnumSet.allOf(io.saasforge.asynctask.core.AsyncJobTriggerMode.class).contains(mode);
        }

        @Override
        public void trigger(AsyncJob job) {
            events.add("trigger:" + job.jobId());
        }
    }

    private static final class ManualClock extends Clock {

        private Instant instant;

        private ManualClock(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }

        private void advance(Duration duration) {
            instant = instant.plus(duration);
        }
    }

    private static final class RecordingAsyncJobMetrics implements AsyncJobMetrics {
        private final List<String> submitted = new ArrayList<>();
        private final List<String> executions = new ArrayList<>();
        private final List<String> retries = new ArrayList<>();

        @Override
        public void recordSubmitted(String jobType, String bizType) {
            submitted.add(jobType + ":" + bizType);
        }

        @Override
        public void recordExecution(String jobType, AsyncJobStatus status, Duration duration) {
            executions.add(jobType + ":" + status);
        }

        @Override
        public void recordRetry(String jobType) {
            retries.add(jobType);
        }
    }

    private static final class SubmitOrGetAsyncJobRepository implements AsyncJobRepository {
        @Override public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            stored = job;
            return true;
        }

        private AsyncJob stored;
        private AsyncJob raceWinner;
        private RuntimeException insertFailure;
        private int idempotencyReads;
        private int insertCalls;

        @Override
        public void insert(AsyncJob job) {
            insertCalls++;
            if (insertFailure != null) {
                if (insertFailure instanceof DuplicateKeyException && raceWinner != null) {
                    stored = raceWinner;
                }
                throw insertFailure;
            }
            stored = job;
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            return Optional.ofNullable(stored)
                    .filter(job -> job.jobId().equals(jobId));
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return findById(jobId)
                    .filter(job -> job.tenantId().equals(tenantId));
        }

        @Override
        public Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, String idempotencyKey) {
            idempotencyReads++;
            return Optional.ofNullable(stored)
                    .filter(job -> job.executionScope() == executionScope)
                    .filter(job -> java.util.Objects.equals(job.sourceAppId(), sourceAppId))
                    .filter(job -> job.tenantId().equals(tenantId))
                    .filter(job -> idempotencyKey.equals(job.idempotencyKey()));
        }

        @Override
        public Optional<AsyncJob> findNextRunnable(Instant now) {
            return Optional.empty();
        }

        @Override
        public List<AsyncJob> findRunnable(Instant now, int limit) {
            return List.of();
        }

        @Override
        public List<AsyncJob> findRunnable(Long tenantId, Instant now, int limit) {
            return List.of();
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            throw new UnsupportedOperationException("test fixture does not support findByIdForUpdate");
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findLatestByBusinessReference(Long tenantId, Long sourceAppId, String jobType, String bizType, String bizId) {
            throw new UnsupportedOperationException("test fixture does not support findLatestByBusinessReference");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findFailedByBizIds(Long tenantId, String jobType, String bizType, java.util.Collection<String> bizIds) {
            throw new UnsupportedOperationException("test fixture does not support findFailedByBizIds");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunnableAfter(java.time.Instant now, io.saasforge.asynctask.core.AsyncJobRunnableCursor cursor, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findRunnableAfter");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunnable(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimRunnable");
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> claimById(Long jobId, java.time.Instant now) {
            throw new UnsupportedOperationException("test fixture does not support claimById");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimWaitingTimedOut(io.saasforge.asynctask.core.AsyncJobStatus waitingStatus, String errorCode, java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimWaitingTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunningTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimRunningTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimQueuedTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimQueuedTimedOut");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage page(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            throw new UnsupportedOperationException("test fixture does not support page");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageVisible(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            throw new UnsupportedOperationException("test fixture does not support pageVisible");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageByJobTypes(io.saasforge.asynctask.core.AsyncJobPageQuery query, java.util.Set<String> jobTypes) {
            throw new UnsupportedOperationException("test fixture does not support pageByJobTypes");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRetentionCandidates(Long tenantId, Long sourceAppId, java.util.Set<String> jobTypes, java.util.Set<io.saasforge.asynctask.core.AsyncJobStatus> statuses, java.time.Instant cutoff, java.time.Instant cursorAt, Long cursorId, int limit, Long excludedJobId) {
            throw new UnsupportedOperationException("test fixture does not support findRetentionCandidates");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunningTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findRunningTimedOut");
        }

        @Override
        public boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) {
            throw new UnsupportedOperationException("test fixture does not support deleteIfVersionMatches");
        }

        @Override
        public boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo) {
            throw new UnsupportedOperationException("test fixture does not support deletePlatformIfVersionMatches");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingInputTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findWaitingInputTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingCallbackTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findWaitingCallbackTimedOut");
        }
}

    private static final class RecordingAsyncJobRepository implements AsyncJobRepository {
        private final InMemoryAsyncJobRepository delegate = new InMemoryAsyncJobRepository();
        private final List<String> events;

        private RecordingAsyncJobRepository(List<String> events) {
            this.events = events;
        }
        public void save(AsyncJob job) {
            delegate.save(job);
            events.add("save:" + job.jobId());
        }

        @Override
        public void insert(AsyncJob job) {
            delegate.insert(job);
            events.add("insert:" + job.jobId());
        }

        @Override
        public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            boolean updated = delegate.updateIfVersionMatches(job, expectedVersionNo);
            events.add("update:" + job.jobId());
            return updated;
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            return delegate.findById(jobId);
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return delegate.findById(tenantId, jobId);
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long sourceAppId, Long jobId) {
            return findByIdForUpdate(tenantId, jobId)
                    .filter(job -> job.executionScope() == io.saasforge.security.ExecutionScope.APP)
                    .filter(job -> java.util.Objects.equals(sourceAppId, job.sourceAppId()));
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            return delegate.findByIdForUpdate(tenantId, jobId);
        }

        @Override
        public Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, String idempotencyKey) {
            return delegate.findByIdempotencyKey(executionScope, tenantId, sourceAppId, idempotencyKey);
        }

        @Override
        public Optional<AsyncJob> findNextRunnable(Instant now) {
            return delegate.findNextRunnable(now);
        }

        @Override
        public Optional<AsyncJob> findNextRunnable(Long tenantId, Instant now) {
            return delegate.findNextRunnable(tenantId, now);
        }

        @Override
        public List<AsyncJob> findRunnable(Instant now, int limit) {
            return delegate.findRunnable(now, limit);
        }

        @Override
        public List<AsyncJob> findRunnable(Long tenantId, Instant now, int limit) {
            return delegate.findRunnable(tenantId, now, limit);
        }

        @Override
        public List<AsyncJob> claimRunnable(Instant now, int limit) {
            return delegate.claimRunnable(now, limit);
        }

        @Override
        public Optional<AsyncJob> claimById(Long jobId, Instant now) {
            return delegate.claimById(jobId, now);
        }

        @Override
        public List<AsyncJob> claimWaitingTimedOut(
                AsyncJobStatus waitingStatus, String errorCode, Instant now, int limit
        ) {
            List<AsyncJob> claimed = delegate.claimWaitingTimedOut(waitingStatus, errorCode, now, limit);
            claimed.forEach(job -> events.add("claim-waiting-timeout:" + job.jobId()));
            return claimed;
        }

        @Override
        public List<AsyncJob> claimRunningTimedOut(Instant now, int limit) {
            List<AsyncJob> claimed = delegate.claimRunningTimedOut(now, limit);
            claimed.forEach(job -> events.add("claim-running-timeout:" + job.jobId()));
            return claimed;
        }

        @Override
        public AsyncJobPage page(AsyncJobPageQuery query) {
            return delegate.page(query);
        }

        @Override
        public List<AsyncJob> findRunningTimedOut(Instant now, int limit) {
            return delegate.findRunningTimedOut(now, limit);
        }

        @Override
        public boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) {
            boolean deleted = delegate.deleteIfVersionMatches(tenantId,
                sourceAppId,
                jobId,
                expectedVersionNo);
            events.add("delete:" + jobId);
            return deleted;
        }

        @Override
        public List<AsyncJob> findWaitingInputTimedOut(Instant now, int limit) {
            return delegate.findWaitingInputTimedOut(now, limit);
        }

        @Override
        public List<AsyncJob> findWaitingCallbackTimedOut(Instant now, int limit) {
            return delegate.findWaitingCallbackTimedOut(now, limit);
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findLatestByBusinessReference(Long tenantId, Long sourceAppId, String jobType, String bizType, String bizId) {
            throw new UnsupportedOperationException("test fixture does not support findLatestByBusinessReference");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findFailedByBizIds(Long tenantId, String jobType, String bizType, java.util.Collection<String> bizIds) {
            throw new UnsupportedOperationException("test fixture does not support findFailedByBizIds");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunnableAfter(java.time.Instant now, io.saasforge.asynctask.core.AsyncJobRunnableCursor cursor, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findRunnableAfter");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimQueuedTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimQueuedTimedOut");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageVisible(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            throw new UnsupportedOperationException("test fixture does not support pageVisible");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageByJobTypes(io.saasforge.asynctask.core.AsyncJobPageQuery query, java.util.Set<String> jobTypes) {
            throw new UnsupportedOperationException("test fixture does not support pageByJobTypes");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRetentionCandidates(Long tenantId, Long sourceAppId, java.util.Set<String> jobTypes, java.util.Set<io.saasforge.asynctask.core.AsyncJobStatus> statuses, java.time.Instant cutoff, java.time.Instant cursorAt, Long cursorId, int limit, Long excludedJobId) {
            throw new UnsupportedOperationException("test fixture does not support findRetentionCandidates");
        }

        @Override
        public boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo) {
            throw new UnsupportedOperationException("test fixture does not support deletePlatformIfVersionMatches");
        }
}

    private static final class SnapshotAsyncJobRepository implements AsyncJobRepository {
        private final InMemoryAsyncJobRepository delegate = new InMemoryAsyncJobRepository();
        public void save(AsyncJob job) {
            delegate.save(snapshot(job));
        }

        @Override
        public void insert(AsyncJob job) {
            delegate.insert(snapshot(job));
        }

        @Override
        public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            return delegate.updateIfVersionMatches(snapshot(job), expectedVersionNo);
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            return delegate.findById(jobId).map(SnapshotAsyncJobRepository::snapshot);
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return delegate.findById(tenantId, jobId).map(SnapshotAsyncJobRepository::snapshot);
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long sourceAppId, Long jobId) {
            return findByIdForUpdate(tenantId, jobId)
                    .filter(job -> job.executionScope() == io.saasforge.security.ExecutionScope.APP)
                    .filter(job -> java.util.Objects.equals(sourceAppId, job.sourceAppId()));
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            return delegate.findByIdForUpdate(tenantId, jobId).map(SnapshotAsyncJobRepository::snapshot);
        }

        @Override
        public Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, String idempotencyKey) {
            return delegate.findByIdempotencyKey(executionScope, tenantId, sourceAppId, idempotencyKey)
                    .map(SnapshotAsyncJobRepository::snapshot);
        }

        @Override
        public Optional<AsyncJob> findNextRunnable(Instant now) {
            return delegate.findNextRunnable(now).map(SnapshotAsyncJobRepository::snapshot);
        }

        @Override
        public List<AsyncJob> findRunnable(Instant now, int limit) {
            return delegate.findRunnable(now, limit).stream()
                    .map(SnapshotAsyncJobRepository::snapshot)
                    .toList();
        }

        @Override
        public List<AsyncJob> findRunnable(Long tenantId, Instant now, int limit) {
            return delegate.findRunnable(tenantId, now, limit).stream()
                    .map(SnapshotAsyncJobRepository::snapshot)
                    .toList();
        }

        @Override
        public List<AsyncJob> claimRunnable(Instant now, int limit) {
            return delegate.claimRunnable(now, limit).stream()
                    .map(SnapshotAsyncJobRepository::snapshot)
                    .toList();
        }

        @Override
        public Optional<AsyncJob> claimById(Long jobId, Instant now) {
            return delegate.claimById(jobId, now).map(SnapshotAsyncJobRepository::snapshot);
        }

        @Override
        public List<AsyncJob> claimWaitingTimedOut(
                AsyncJobStatus waitingStatus, String errorCode, Instant now, int limit
        ) {
            return delegate.claimWaitingTimedOut(waitingStatus, errorCode, now, limit).stream()
                    .map(SnapshotAsyncJobRepository::snapshot)
                    .toList();
        }

        @Override
        public List<AsyncJob> claimRunningTimedOut(Instant now, int limit) {
            return delegate.claimRunningTimedOut(now, limit).stream()
                    .map(SnapshotAsyncJobRepository::snapshot)
                    .toList();
        }

        @Override
        public AsyncJobPage page(AsyncJobPageQuery query) {
            AsyncJobPage page = delegate.page(query);
            return new AsyncJobPage(
                    page.items().stream().map(SnapshotAsyncJobRepository::snapshot).toList(),
                    page.total(),
                    page.pageNo(),
                    page.pageSize()
            );
        }

        @Override
        public List<AsyncJob> findRunningTimedOut(Instant now, int limit) {
            return delegate.findRunningTimedOut(now, limit).stream()
                    .map(SnapshotAsyncJobRepository::snapshot)
                    .toList();
        }

        @Override
        public boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) {
            return delegate.deleteIfVersionMatches(tenantId,
                sourceAppId,
                jobId,
                expectedVersionNo);
        }

        @Override
        public List<AsyncJob> findWaitingInputTimedOut(Instant now, int limit) {
            return delegate.findWaitingInputTimedOut(now, limit).stream()
                    .map(SnapshotAsyncJobRepository::snapshot)
                    .toList();
        }

        @Override
        public List<AsyncJob> findWaitingCallbackTimedOut(Instant now, int limit) {
            return delegate.findWaitingCallbackTimedOut(now, limit).stream()
                    .map(SnapshotAsyncJobRepository::snapshot)
                    .toList();
        }

        private static AsyncJob snapshot(AsyncJob job) {
            return AsyncJob.rehydrate(
                    job.tenantId(),
                    job.sourceAppId(),
                    job.jobId(),
                    job.requestedBy(),
                    job.jobType(),
                    job.bizType(),
                    job.bizId(),
                    job.payload(),
                    job.maxAttempts(),
                    job.idempotencyKey(),
                    job.triggerMode(),
                    job.priority(),
                    job.timeoutAt(),
                    job.traceId(),
                    job.createdAt(),
                    job.steps(),
                    job.status(),
                    job.attempts(),
                    job.progressPercent(),
                    job.progressDescription(),
                    job.resultPayload(),
                    job.lastError(),
                    job.nextRunAt(),
                    job.startedAt(),
                    job.finishedAt(),
                    job.updatedAt(),
                    job.versionNo(),
                    job.cancellationRequestedAt()
            );
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findLatestByBusinessReference(Long tenantId, Long sourceAppId, String jobType, String bizType, String bizId) {
            throw new UnsupportedOperationException("test fixture does not support findLatestByBusinessReference");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findFailedByBizIds(Long tenantId, String jobType, String bizType, java.util.Collection<String> bizIds) {
            throw new UnsupportedOperationException("test fixture does not support findFailedByBizIds");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunnableAfter(java.time.Instant now, io.saasforge.asynctask.core.AsyncJobRunnableCursor cursor, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findRunnableAfter");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimQueuedTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimQueuedTimedOut");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageVisible(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            throw new UnsupportedOperationException("test fixture does not support pageVisible");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageByJobTypes(io.saasforge.asynctask.core.AsyncJobPageQuery query, java.util.Set<String> jobTypes) {
            throw new UnsupportedOperationException("test fixture does not support pageByJobTypes");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRetentionCandidates(Long tenantId, Long sourceAppId, java.util.Set<String> jobTypes, java.util.Set<io.saasforge.asynctask.core.AsyncJobStatus> statuses, java.time.Instant cutoff, java.time.Instant cursorAt, Long cursorId, int limit, Long excludedJobId) {
            throw new UnsupportedOperationException("test fixture does not support findRetentionCandidates");
        }

        @Override
        public boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo) {
            throw new UnsupportedOperationException("test fixture does not support deletePlatformIfVersionMatches");
        }
}

    private static final class SequentialJobIdSupplier implements java.util.function.Supplier<Long> {
        private final List<Long> jobIds;
        private int index;

        private SequentialJobIdSupplier(Long... jobIds) {
            this.jobIds = List.of(jobIds);
        }

        @Override
        public Long get() {
            return jobIds.get(index++);
        }
    }

    private static SubmitAsyncJobCommand previewAttemptCommand() {
        return previewAttemptCommand(21L, "contract_template_preview", "CONTRACT_TEMPLATE_PREVIEW", "ctpr-input-hash");
    }

    private static SubmitAsyncJobCommand previewAttemptCommand(
            Long sourceAppId,
            String jobType,
            String bizType,
            String bizId
    ) {
        return new SubmitAsyncJobCommand(
                2L,
                sourceAppId,
                jobType,
                bizType,
                bizId,
                Map.of("inputHash", "0123456789abcdef"),
                3,
                "ctpa-attempt-hash",
                AsyncJobTriggerMode.SCHEDULED,
                0,
                null
        );
    }

    private static SubmitAsyncJobCommand previewAttemptCommandWithKey(String attemptKey) {
        SubmitAsyncJobCommand command = previewAttemptCommand();
        return new SubmitAsyncJobCommand(
                command.tenantId(),
                command.sourceAppId(),
                command.jobType(),
                command.bizType(),
                command.bizId(),
                command.payload(),
                command.maxAttempts(),
                attemptKey,
                command.triggerMode(),
                command.priority(),
                command.timeout()
        );
    }

    private static AsyncJob storedAttempt(SubmitAsyncJobCommand command, Long jobId) {
        return AsyncJob.create(
                command,
                jobId,
                new AsyncJobRequester(PrincipalType.SYS_USER, 7001L),
                "trace-stored-attempt",
                Instant.parse("2026-07-05T23:59:00Z")
        );
    }
}
