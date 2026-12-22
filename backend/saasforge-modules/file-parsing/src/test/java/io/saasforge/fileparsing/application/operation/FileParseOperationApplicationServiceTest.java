package io.saasforge.fileparsing.application.operation;

import io.saasforge.fileparsing.AsyncJobSnapshots;
import io.saasforge.fileparsing.application.scheduling.FileParseExecutionDeadline;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobPage;
import io.saasforge.asynctask.core.AsyncJobPageQuery;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseResultRepository;
import io.saasforge.fileparsing.port.FileParseResultSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParseOperationApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-24T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void retryFailsClosedUntilTrustedSourceReadinessIsConfigured() {
        var requests = mock(FileParseRequestRepository.class);
        var results = mock(FileParseResultRepository.class);
        var receipts = mock(FileParseStageReceiptRepository.class);
        var jobs = new InMemoryAsyncJobRepository(job(AsyncJobStatus.FAILED));
        when(requests.findSnapshotByIdForUpdate(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.FAILED)));
        when(requests.resetForRetry(7L, 1L, 301L, 2L, NOW)).thenReturn(true);
        var service = operationServiceWithoutReadiness(requests, results, receipts, jobs, handler());

        assertThatThrownBy(() -> service.retry(context(), 301L))
                .isInstanceOfSatisfying(ApplicationException.class, failure ->
                        assertThat(failure.errorCode()).isEqualTo("FILE_PARSE_REQUEST_NOT_RETRYABLE"));
        assertThat(jobs.job.status()).isEqualTo(AsyncJobStatus.FAILED);
        verify(requests, never()).resetForRetry(any(), any(), any(), org.mockito.ArgumentMatchers.anyLong(), any());
    }

    @Test
    void retryRequiresOperateAccessTrustedRetryableReceiptAndRetriesAsyncJobOnly() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseStageReceiptRepository receiptRepository = mock(FileParseStageReceiptRepository.class);
        InMemoryAsyncJobRepository asyncJobRepository = new InMemoryAsyncJobRepository(job(AsyncJobStatus.FAILED));
        FileParseBusinessHandler handler = handler();
        when(requestRepository.findSnapshotByIdForUpdate(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.CREATED)));
        when(resultRepository.findByRequestId(7L, 1L, 301L)).thenReturn(Optional.empty());
        when(receiptRepository.findLatestByRequestId(7L, 1L, 301L)).thenReturn(Optional.of(failedRetryableReceipt()));
        when(requestRepository.resetForRetry(7L, 1L, 301L, 2L, NOW)).thenReturn(true);
        FileParseOperationApplicationService service = operationService(
                requestRepository,
                resultRepository,
                receiptRepository,
                asyncJobRepository,
                handler
        );

        FileParseOperationResult result = service.retry(context(), 301L);

        verify(handler).requireAccess(any(), eq(new FileParseBusinessReference("ORDER", "INV-1")),
                eq(FileParseBusinessAction.OPERATE));
        assertThat(result.requestId()).isEqualTo(301L);
        assertThat(result.status()).isEqualTo(FileParseRequestStatus.CREATED);
        assertThat(asyncJobRepository.job.status()).isEqualTo(AsyncJobStatus.PENDING);
    }

    @Test
    void retriesFailedRequestWithoutCandidateResultOrStageReceipt() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseStageReceiptRepository receiptRepository = mock(FileParseStageReceiptRepository.class);
        InMemoryAsyncJobRepository asyncJobRepository = new InMemoryAsyncJobRepository(job(AsyncJobStatus.FAILED));
        when(requestRepository.findSnapshotByIdForUpdate(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.FAILED)));
        when(resultRepository.findByRequestId(7L, 1L, 301L)).thenReturn(Optional.empty());
        when(receiptRepository.findLatestByRequestId(7L, 1L, 301L)).thenReturn(Optional.empty());
        when(requestRepository.resetForRetry(7L, 1L, 301L, 2L, NOW)).thenReturn(true);
        FileParseOperationApplicationService service = operationService(
                requestRepository,
                resultRepository,
                receiptRepository,
                asyncJobRepository,
                handler()
        );

        FileParseOperationResult result = service.retry(context(), 301L);

        assertThat(result.status()).isEqualTo(FileParseRequestStatus.CREATED);
        assertThat(asyncJobRepository.job.status()).isEqualTo(AsyncJobStatus.PENDING);
        verify(requestRepository).resetForRetry(7L, 1L, 301L, 2L, NOW);
    }

    @Test
    void cancelPersistsAsyncCancellationBeforeCancellingRequest() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseStageReceiptRepository receiptRepository = mock(FileParseStageReceiptRepository.class);
        InMemoryAsyncJobRepository asyncJobRepository = new InMemoryAsyncJobRepository(job(AsyncJobStatus.PENDING));
        FileParseBusinessHandler handler = handler();
        when(requestRepository.findSnapshotByIdForUpdate(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.CREATED)));
        when(resultRepository.findByRequestId(7L, 1L, 301L)).thenReturn(Optional.empty());
        when(requestRepository.compareAndSetState(
                7L, 1L, 301L, 2L, FileParseRequestStatus.CANCELLED, null, null, NOW
        ))
                .thenReturn(true);
        FileParseOperationApplicationService service = operationService(
                requestRepository,
                resultRepository,
                receiptRepository,
                asyncJobRepository,
                handler
        );

        FileParseOperationResult result = service.cancel(context(), 301L);

        assertThat(asyncJobRepository.job.status()).isEqualTo(AsyncJobStatus.CANCELLED);
        verify(requestRepository).compareAndSetState(
                7L, 1L, 301L, 2L, FileParseRequestStatus.CANCELLED, null, null, NOW
        );
        assertThat(result.status()).isEqualTo(FileParseRequestStatus.CANCELLED);
    }

    @Test
    void cancelDiscardsFailedRequestWithoutCancellingTerminalAsyncJob() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseStageReceiptRepository receiptRepository = mock(FileParseStageReceiptRepository.class);
        InMemoryAsyncJobRepository asyncJobRepository = new InMemoryAsyncJobRepository(job(AsyncJobStatus.FAILED));
        when(requestRepository.findSnapshotByIdForUpdate(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.FAILED)));
        when(resultRepository.findByRequestId(7L, 1L, 301L)).thenReturn(Optional.empty());
        when(requestRepository.compareAndSetState(
                7L, 1L, 301L, 2L, FileParseRequestStatus.CANCELLED, null, null, NOW
        ))
                .thenReturn(true);
        FileParseOperationApplicationService service = operationService(
                requestRepository,
                resultRepository,
                receiptRepository,
                asyncJobRepository,
                handler()
        );

        FileParseOperationResult result = service.cancel(context(), 301L);

        assertThat(asyncJobRepository.job.status()).isEqualTo(AsyncJobStatus.FAILED);
        verify(requestRepository).compareAndSetState(
                7L, 1L, 301L, 2L, FileParseRequestStatus.CANCELLED, null, null, NOW
        );
        assertThat(result.status()).isEqualTo(FileParseRequestStatus.CANCELLED);
        assertThat(result.asyncJobStatus()).isEqualTo(AsyncJobStatus.FAILED);
    }

    @Test
    void cancelTreatsConcurrentLifecycleCancellationAsSuccess() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseStageReceiptRepository receiptRepository = mock(FileParseStageReceiptRepository.class);
        InMemoryAsyncJobRepository asyncJobRepository = new InMemoryAsyncJobRepository(job(AsyncJobStatus.PENDING));
        when(requestRepository.findSnapshotByIdForUpdate(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.CREATED)))
                .thenReturn(Optional.of(request(FileParseRequestStatus.CANCELLED)));
        when(resultRepository.findByRequestId(7L, 1L, 301L)).thenReturn(Optional.empty());
        when(requestRepository.compareAndSetState(
                7L, 1L, 301L, 2L, FileParseRequestStatus.CANCELLED, null, null, NOW
        ))
                .thenReturn(false);
        FileParseOperationApplicationService service = operationService(
                requestRepository, resultRepository, receiptRepository, asyncJobRepository, handler());

        FileParseOperationResult result = service.cancel(context(), 301L);

        assertThat(result.status()).isEqualTo(FileParseRequestStatus.CANCELLED);
    }

    @Test
    void cancelDiscardsCandidateReadyRequestWithoutCancellingCompletedAsyncJob() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseStageReceiptRepository receiptRepository = mock(FileParseStageReceiptRepository.class);
        InMemoryAsyncJobRepository asyncJobRepository = new InMemoryAsyncJobRepository(job(AsyncJobStatus.SUCCEEDED));
        when(requestRepository.findSnapshotByIdForUpdate(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.CANDIDATE_READY)));
        when(resultRepository.findByRequestId(7L, 1L, 301L)).thenReturn(Optional.of(resultSnapshot()));
        when(requestRepository.compareAndSetState(
                7L, 1L, 301L, 2L, FileParseRequestStatus.CANCELLED, null, null, NOW
        ))
                .thenReturn(true);
        FileParseOperationApplicationService service = operationService(
                requestRepository,
                resultRepository,
                receiptRepository,
                asyncJobRepository,
                handler()
        );

        FileParseOperationResult result = service.cancel(context(), 301L);

        assertThat(asyncJobRepository.job.status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        verify(requestRepository).compareAndSetState(
                7L, 1L, 301L, 2L, FileParseRequestStatus.CANCELLED, null, null, NOW
        );
        assertThat(result.status()).isEqualTo(FileParseRequestStatus.CANCELLED);
        assertThat(result.asyncJobStatus()).isEqualTo(AsyncJobStatus.SUCCEEDED);
    }

    @Test
    void revealDetailStatusPersistsReadFlagWithoutRetryingAsyncJob() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseStageReceiptRepository receiptRepository = mock(FileParseStageReceiptRepository.class);
        InMemoryAsyncJobRepository asyncJobRepository = new InMemoryAsyncJobRepository(job(AsyncJobStatus.FAILED));
        FileParseBusinessHandler handler = handler();
        when(requestRepository.findSnapshotById(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.FAILED)));
        when(requestRepository.markDetailStatusRevealed(7L, 1L, 301L)).thenReturn(true);
        FileParseOperationApplicationService service = operationService(
                requestRepository,
                resultRepository,
                receiptRepository,
                asyncJobRepository,
                handler
        );

        FileParseDetailStatusRevealResult result = service.revealDetailStatus(context(), 301L);

        verify(handler).requireAccess(any(), eq(new FileParseBusinessReference("ORDER", "INV-1")),
                eq(FileParseBusinessAction.READ));
        verify(requestRepository).markDetailStatusRevealed(7L, 1L, 301L);
        assertThat(result.requestId()).isEqualTo(301L);
        assertThat(result.detailStatusRevealed()).isTrue();
        assertThat(result.status()).isEqualTo(FileParseRequestStatus.FAILED);
        assertThat(result.asyncJobId()).isEqualTo(401L);
        assertThat(result.asyncJobStatus()).isEqualTo(AsyncJobStatus.FAILED);
        assertThat(asyncJobRepository.job.status()).isEqualTo(AsyncJobStatus.FAILED);
        verify(requestRepository, never()).findSnapshotByIdForUpdate(7L, 1L, 301L);
    }

    @Test
    void revealDetailStatusToleratesLockedRevealFlagUpdate() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseStageReceiptRepository receiptRepository = mock(FileParseStageReceiptRepository.class);
        InMemoryAsyncJobRepository asyncJobRepository = new InMemoryAsyncJobRepository(job(AsyncJobStatus.RUNNING));
        FileParseBusinessHandler handler = handler();
        when(requestRepository.findSnapshotById(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.PROCESSING)));
        when(requestRepository.markDetailStatusRevealed(7L, 1L, 301L)).thenReturn(false);
        FileParseOperationApplicationService service = operationService(
                requestRepository,
                resultRepository,
                receiptRepository,
                asyncJobRepository,
                handler
        );

        FileParseDetailStatusRevealResult result = service.revealDetailStatus(context(), 301L);

        verify(handler).requireAccess(any(), eq(new FileParseBusinessReference("ORDER", "INV-1")),
                eq(FileParseBusinessAction.READ));
        verify(requestRepository).markDetailStatusRevealed(7L, 1L, 301L);
        verify(requestRepository, never()).findSnapshotByIdForUpdate(7L, 1L, 301L);
        assertThat(result.detailStatusRevealed()).isFalse();
        assertThat(result.status()).isEqualTo(FileParseRequestStatus.PROCESSING);
        assertThat(result.asyncJobStatus()).isEqualTo(AsyncJobStatus.RUNNING);
    }

    @Test
    void retryStageResetsFailedRequestBeforeRetryingAsyncJob() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseStageReceiptRepository receiptRepository = mock(FileParseStageReceiptRepository.class);
        InMemoryAsyncJobRepository asyncJobRepository = new InMemoryAsyncJobRepository(job(AsyncJobStatus.FAILED));
        when(requestRepository.findSnapshotByIdForUpdate(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.FAILED)));
        when(resultRepository.findByRequestId(7L, 1L, 301L)).thenReturn(Optional.empty());
        when(receiptRepository.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(failedRetryableReceipt()));
        when(requestRepository.resetForRetry(7L, 1L, 301L, 2L, NOW)).thenReturn(true);
        FileParseOperationApplicationService service = operationService(
                requestRepository,
                resultRepository,
                receiptRepository,
                asyncJobRepository,
                handler()
        );

        FileParseStageOperationResult result = service.retryStage(context(), 301L, FileParseStageCode.EXTRACT);

        verify(requestRepository).resetForRetry(7L, 1L, 301L, 2L, NOW);
        assertThat(result.accepted()).isTrue();
        assertThat(result.stageCode()).isEqualTo(FileParseStageCode.EXTRACT);
        assertThat(asyncJobRepository.job.status()).isEqualTo(AsyncJobStatus.PENDING);
    }

    @Test
    void retryStageRejectsTerminalAcceptedRequestAndAllowsFailedTechnicalStage() {
        FileParseRequestRepository terminalRequestRepository = mock(FileParseRequestRepository.class);
        FileParseResultRepository terminalResultRepository = mock(FileParseResultRepository.class);
        FileParseStageReceiptRepository terminalReceiptRepository = mock(FileParseStageReceiptRepository.class);
        InMemoryAsyncJobRepository terminalJobRepository =
                new InMemoryAsyncJobRepository(job(AsyncJobStatus.FAILED));
        when(terminalRequestRepository.findSnapshotByIdForUpdate(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.ACCEPTED)));
        FileParseOperationApplicationService terminalService = operationService(
                terminalRequestRepository,
                terminalResultRepository,
                terminalReceiptRepository,
                terminalJobRepository,
                handler()
        );

        assertThatThrownBy(() -> terminalService.retryStage(context(), 301L, FileParseStageCode.EXTRACT))
                .isInstanceOf(io.saasforge.error.ApplicationException.class)
                .hasMessageContaining("terminal");

        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseStageReceiptRepository receiptRepository = mock(FileParseStageReceiptRepository.class);
        InMemoryAsyncJobRepository asyncJobRepository = new InMemoryAsyncJobRepository(job(AsyncJobStatus.FAILED));
        when(requestRepository.findSnapshotByIdForUpdate(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.CREATED)));
        when(resultRepository.findByRequestId(7L, 1L, 301L)).thenReturn(Optional.empty());
        when(receiptRepository.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(failedRetryableReceipt()));
        FileParseOperationApplicationService service = operationService(
                requestRepository,
                resultRepository,
                receiptRepository,
                asyncJobRepository,
                handler()
        );

        FileParseStageOperationResult result = service.retryStage(context(), 301L, FileParseStageCode.EXTRACT);

        assertThat(result.accepted()).isTrue();
        assertThat(result.stageCode()).isEqualTo(FileParseStageCode.EXTRACT);
        assertThat(asyncJobRepository.job.status()).isEqualTo(AsyncJobStatus.PENDING);
    }

    @Test
    void historicalRetryableStageCannotOverrideALaterFailure() {
        var requests = mock(FileParseRequestRepository.class);
        var results = mock(FileParseResultRepository.class);
        var receipts = mock(FileParseStageReceiptRepository.class);
        var jobs = new InMemoryAsyncJobRepository(job(AsyncJobStatus.FAILED));
        when(requests.findSnapshotByIdForUpdate(7L, 1L, 301L)).thenReturn(Optional.of(request(FileParseRequestStatus.CREATED)));
        when(results.findByRequestId(7L, 1L, 301L)).thenReturn(Optional.empty());
        var earlier = failedReceipt(true);
        var later = new FileParseStageReceiptSnapshot(602L, 7L, 1L, 301L, 401L, FileParseStageCode.NORMALIZE,
                4, earlier.processorCode(), "1", 1, 1, "later-stage", FileParseExecutionTarget.IN_PROCESS,
                null, FileParseStageReceiptStatus.FAILED, earlier.inputDigest(), null, Map.of(), Map.of(), Map.of(),
                "AI_FINAL_OUTPUT_SCHEMA_INVALID", false, null, NOW.plusSeconds(1), null, NOW.plusSeconds(1), 0L, 0L, null, null, null, Map.of(), null);
        when(receipts.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(earlier, later));
        var service = operationService(requests, results, receipts, jobs, handler());
        assertThatThrownBy(() -> service.retryStage(context(), 301L, FileParseStageCode.EXTRACT))
                .isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class, failure ->
                        assertThat(failure.errorCode()).isEqualTo("FILE_PARSE_STAGE_NOT_RETRYABLE"));
        verify(requests, never()).resetForRetry(any(), any(), any(), org.mockito.ArgumentMatchers.anyLong(), any());
        assertThat(jobs.job.status()).isEqualTo(AsyncJobStatus.FAILED);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = FileParseRequestStatus.class, names = {"CREATED", "FAILED"})
    void nonRetryableStageReturnsConflictWithoutResettingRequestOrJob(FileParseRequestStatus status) {
        var requests = mock(FileParseRequestRepository.class);
        var results = mock(FileParseResultRepository.class);
        var receipts = mock(FileParseStageReceiptRepository.class);
        var jobs = new InMemoryAsyncJobRepository(job(AsyncJobStatus.FAILED));
        when(requests.findSnapshotByIdForUpdate(7L, 1L, 301L)).thenReturn(Optional.of(request(status)));
        when(results.findByRequestId(7L, 1L, 301L)).thenReturn(Optional.empty());
        when(receipts.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(failedReceipt(false)));
        var service = operationService(requests, results, receipts, jobs, handler());
        assertThatThrownBy(() -> service.retryStage(context(), 301L, FileParseStageCode.EXTRACT))
                .isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class, failure -> {
                    assertThat(failure.errorType()).isEqualTo(io.saasforge.error.ErrorType.CONFLICT);
                    assertThat(failure.errorCode()).isEqualTo("FILE_PARSE_STAGE_NOT_RETRYABLE");
                });
        verify(requests, never()).resetForRetry(any(), any(), any(), org.mockito.ArgumentMatchers.anyLong(), any());
        assertThat(jobs.job.status()).isEqualTo(AsyncJobStatus.FAILED);
    }

    @Test
    void manualRetryAfterOriginalDeadlineUsesNewNativeJobDeadline() {
        var requests = mock(FileParseRequestRepository.class);
        var results = mock(FileParseResultRepository.class);
        var receipts = mock(FileParseStageReceiptRepository.class);
        var jobs = new InMemoryAsyncJobRepository(job(AsyncJobStatus.TIMEOUT, NOW.minus(Duration.ofHours(1))));
        var request = request(FileParseRequestStatus.FAILED, NOW.minus(Duration.ofHours(1)));
        when(requests.findSnapshotByIdForUpdate(7L, 1L, 301L)).thenReturn(Optional.of(request));
        when(requests.resetForRetry(7L, 1L, 301L, 2L, NOW)).thenReturn(true);

        var result = operationService(requests, results, receipts, jobs, handler()).retry(context(), 301L);

        assertThat(result.asyncJobStatus()).isEqualTo(AsyncJobStatus.PENDING);
        assertThat(new FileParseExecutionDeadline(jobs).require(request)).isEqualTo(NOW.plusSeconds(900));
    }

    @Test
    void retryStageRequiresTheSameTrustedReadinessAsWholeRequestRetry() {
        var requests = mock(FileParseRequestRepository.class);
        var results = mock(FileParseResultRepository.class);
        var receipts = mock(FileParseStageReceiptRepository.class);
        var jobs = new InMemoryAsyncJobRepository(job(AsyncJobStatus.FAILED));
        when(requests.findSnapshotByIdForUpdate(7L, 1L, 301L)).thenReturn(Optional.of(request(FileParseRequestStatus.FAILED)));
        when(receipts.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(failedRetryableReceipt()));
        var service = operationServiceWithoutReadiness(requests, results, receipts, jobs, handler());

        assertThatThrownBy(() -> service.retryStage(context(), 301L, FileParseStageCode.EXTRACT))
                .isInstanceOfSatisfying(ApplicationException.class, failure ->
                        assertThat(failure.errorCode()).isEqualTo("FILE_PARSE_STAGE_NOT_RETRYABLE"));
        assertThat(jobs.job.status()).isEqualTo(AsyncJobStatus.FAILED);
        verify(requests, never()).resetForRetry(any(), any(), any(), org.mockito.ArgumentMatchers.anyLong(), any());
    }

    private static FileParseOperationApplicationService operationService(
            FileParseRequestRepository requestRepository,
            FileParseResultRepository resultRepository,
            FileParseStageReceiptRepository receiptRepository,
            InMemoryAsyncJobRepository asyncJobRepository,
            FileParseBusinessHandler handler
    ) {
        return operationServiceWithoutReadiness(requestRepository, resultRepository, receiptRepository, asyncJobRepository, handler)
                .withRecoveryEligibility(new FileParseRecoveryEligibility(request -> true));
    }

    private static FileParseOperationApplicationService operationServiceWithoutReadiness(
            FileParseRequestRepository requestRepository,
            FileParseResultRepository resultRepository,
            FileParseStageReceiptRepository receiptRepository,
            InMemoryAsyncJobRepository asyncJobRepository,
            FileParseBusinessHandler handler
    ) {
        AsyncJobTrigger trigger = AsyncJobTrigger.scheduled();
        FileParseLifecycleService lifecycleService = new FileParseLifecycleService(
                requestRepository,
                mock(io.saasforge.fileparsing.port.FileParseCheckpointRepository.class),
                mock(io.saasforge.fileparsing.port.FileParseGroupRepository.class),
                receiptRepository,
                mock(io.saasforge.file.application.InternalArtifactApplicationService.class),
                CLOCK
        ).withCompletionPublisher(fact -> { });
        return new FileParseOperationApplicationService(
                requestRepository,
                resultRepository,
                receiptRepository,
                asyncJobRepository,
                new AsyncJobControlService(asyncJobRepository, CLOCK, trigger),
                new FileParseBusinessHandlerRegistry(List.of(handler)),
                lifecycleService,
                CLOCK
        );
    }

    private static FileParseBusinessHandler handler() {
        FileParseBusinessHandler handler = mock(FileParseBusinessHandler.class);
        when(handler.handlerCode()).thenReturn("invoice-handler");
        return handler;
    }

    private static FileParseRequestSnapshot request(FileParseRequestStatus status) {
        return request(status, NOW);
    }

    private static FileParseRequestSnapshot request(FileParseRequestStatus status, Instant createdAt) {
        return new FileParseRequestSnapshot(
                301L,
                7L,
                1L,
                101L,
                201L,
                "invoice",
                "invoice-handler",
                "F001",
                "abcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcd",
                "ORDER",
                "INV-1",
                401L,
                "idem-1",
                FileParseSubmissionMode.SINGLE_FILE,
                null,
                0, 0, 0, 0, 0, 0,
                status,
                "SYS_USER",
                501L,
                createdAt,
                null,
                status.isTerminal() ? NOW : null,
                null,
                2L
        );
    }

    private static FileParseStageReceiptSnapshot failedRetryableReceipt() {
        return failedReceipt(true);
    }

    private static FileParseStageReceiptSnapshot failedReceipt(boolean retryable) {
        return new FileParseStageReceiptSnapshot(
                601L,
                7L,
                1L,
                301L,
                401L,
                FileParseStageCode.EXTRACT,
                3,
                "document.ocr-extract",
                "1",
                1,
                1,
                "stage-idem",
                FileParseExecutionTarget.IN_PROCESS,
                null,
                FileParseStageReceiptStatus.FAILED,
                "abcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcd",
                null,
                Map.of(),
                Map.of(),
                Map.of("errorCode", "OCR_PROVIDER_TIMEOUT"),
                "OCR_PROVIDER_TIMEOUT",
                retryable,
                null,
                NOW,
                null,
                NOW,
                0L
        , 0L, null, null, null, Map.of(), null);
    }

    private static FileParseResultSnapshot resultSnapshot() {
        return new FileParseResultSnapshot(
                701L,
                7L,
                1L,
                301L,
                201L,
                "v1",
                "abcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcd",
                96,
                2,
                0,
                0,
                Map.of("qualityScore", 96),
                NOW
        );
    }

    private static AsyncJob job(AsyncJobStatus status) {
        return job(status, NOW);
    }

    private static AsyncJob job(AsyncJobStatus status, Instant createdAt) {
        return AsyncJob.rehydrate(
                7L,
                1L,
                401L,
                AsyncJobRequester.system(),
                "file-parsing.pipeline",
                "ORDER",
                "INV-1",
                Map.of("requestId", "301"),
                3,
                "idem-1",
                AsyncJobTriggerMode.SCHEDULED,
                0,
                createdAt.plus(Duration.ofMinutes(15)),
                "trace-1",
                createdAt,
                List.of(),
                status,
                1,
                0,
                "",
                Map.of(),
                status == AsyncJobStatus.FAILED ? "failed" : null,
                createdAt,
                null,
                status == AsyncJobStatus.TIMEOUT ? createdAt.plusSeconds(900) : status == AsyncJobStatus.FAILED ? createdAt : null,
                createdAt,
                1L
        );
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(7L, "tenant-7", "PLATFORM", "Tenant 7", 1L),
                new AppContext(1L, "app-one", "App One", 0L),
                Set.of(7L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of(),
                Set.of(),
                List.<SecurityDataScope>of(),
                null,
                Set.of(),
                Set.of(),
                "trace-1",
                AuthenticationMethod.BEARER,
                901L
        );
    }

    private static final class InMemoryAsyncJobRepository implements AsyncJobRepository {

        private AsyncJob job;

        private InMemoryAsyncJobRepository(AsyncJob job) {
            this.job = AsyncJobSnapshots.snapshot(job);
        }

        @Override
        public void insert(AsyncJob job) {
            this.job = AsyncJobSnapshots.snapshot(job);
        }

        @Override
        public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            if (job.versionNo() != expectedVersionNo + 1 && this.job.versionNo() != expectedVersionNo) {
                return false;
            }
            this.job = AsyncJobSnapshots.snapshot(job);
            return true;
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            return this.job.jobId().equals(jobId) ? Optional.of(AsyncJobSnapshots.snapshot(this.job)) : Optional.empty();
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return this.job.tenantId().equals(tenantId) && this.job.jobId().equals(jobId)
                    ? Optional.of(AsyncJobSnapshots.snapshot(this.job))
                    : Optional.empty();
        }

        @Override
        public Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope scope, Long tenantId, Long sourceAppId, String idempotencyKey) {
            return Optional.empty();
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
        public AsyncJobPage page(AsyncJobPageQuery query) {
            return new AsyncJobPage(List.of(job), 1, query.pageNo(), query.pageSize());
        }

        @Override
        public List<AsyncJob> findFailedByBizIds(
                Long tenantId,
                String jobType,
                String bizType,
                Collection<String> bizIds
        ) {
            return List.of();
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            return findById(tenantId, jobId);
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findLatestByBusinessReference(
            Long tenantId,
            Long sourceAppId,
            String jobType,
            String bizType,
            String bizId
    ) {
            return java.util.Optional.empty();
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunnableAfter(java.time.Instant now, io.saasforge.asynctask.core.AsyncJobRunnableCursor cursor, int limit) {
            throw new AssertionError("Unused async capability: findRunnableAfter");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunnable(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimRunnable");
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> claimById(Long jobId, java.time.Instant now) {
            throw new AssertionError("Unused async capability: claimById");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimWaitingTimedOut(io.saasforge.asynctask.core.AsyncJobStatus waitingStatus, String errorCode, java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimWaitingTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunningTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimRunningTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimQueuedTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimQueuedTimedOut");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageVisible(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            return page(query);
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageByJobTypes(io.saasforge.asynctask.core.AsyncJobPageQuery query, java.util.Set<String> jobTypes) {
            throw new AssertionError("Unused async capability: pageByJobTypes");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRetentionCandidates(
            Long tenantId,
            Long sourceAppId,
            java.util.Set<String> jobTypes,
            java.util.Set<io.saasforge.asynctask.core.AsyncJobStatus> statuses,
            java.time.Instant cutoff,
            java.time.Instant cursorAt,
            Long cursorId,
            int limit,
            Long excludedJobId
    ) {
            throw new AssertionError("Unused async capability: findRetentionCandidates");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunningTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: findRunningTimedOut");
        }

        @Override
        public boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) {
            throw new AssertionError("Unused async capability: deleteIfVersionMatches");
        }

        @Override
        public boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo) {
            throw new AssertionError("Unused async capability: deletePlatformIfVersionMatches");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingInputTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: findWaitingInputTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingCallbackTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: findWaitingCallbackTimedOut");
        }
}

}
