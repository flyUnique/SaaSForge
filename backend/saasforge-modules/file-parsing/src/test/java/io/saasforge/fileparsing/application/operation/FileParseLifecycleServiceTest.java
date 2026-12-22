package io.saasforge.fileparsing.application.operation;

import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.CancelInternalFileUploadCommand;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;

class FileParseLifecycleServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-17T04:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void publishesOnlyFirstRealTerminalFailureAndSkipsRetryableJobState() throws Exception {
        var requests = mock(FileParseRequestRepository.class);
        var checkpoints = mock(FileParseCheckpointRepository.class);
        var groups = mock(FileParseGroupRepository.class);
        var receipts = mock(FileParseStageReceiptRepository.class);
        var artifacts = mock(InternalArtifactApplicationService.class);
        when(requests.findSnapshotByIdForUpdate(7L, 11L, 301L))
                .thenReturn(Optional.of(request()), Optional.of(request(FileParseRequestStatus.FAILED)));
        when(requests.compareAndSetState(7L, 11L, 301L, 2L, FileParseRequestStatus.FAILED,
                FileParseStageCode.EXTRACT, null, NOW)).thenReturn(true);
        when(checkpoints.findOpen(7L, 11L, 301L)).thenReturn(Optional.empty());
        when(receipts.findByRequestId(7L, 11L, 301L)).thenReturn(List.of());
        var events = new java.util.ArrayList<io.saasforge.fileparsing.core.delivery.FileParseCompletionFact>();
        var service = new FileParseLifecycleService(requests, checkpoints, groups, receipts, artifacts, CLOCK).withCompletionPublisher(fact -> { }).withJobRepository(currentJobs());
        var method = FileParseLifecycleService.class.getMethod("withCompletionPublisher",
                io.saasforge.fileparsing.port.FileParseCompletionPublisher.class);
        method.invoke(service, (io.saasforge.fileparsing.port.FileParseCompletionPublisher) events::add);
        service.onJobFailed(job(AsyncJobStatus.WAITING_RETRY));
        assertThat(events).isEmpty();
        verifyNoInteractions(requests);
        service.onJobFailed(job(AsyncJobStatus.FAILED));
        service.onJobFailed(job(AsyncJobStatus.FAILED));
        assertThat(events).hasSize(1);
        assertThat(events.getFirst().kind()).isEqualTo(io.saasforge.fileparsing.core.delivery.FileParseCompletionFact.Kind.PARSING_FAILED);
        assertThat(events.getFirst().scope()).isEqualTo(new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(7L, 11L, 301L));
        assertThat(events.getFirst().executionReference()).isEqualTo("async-job:401:attempt:1");
    }

    @ParameterizedTest
    @MethodSource("invalidRequestPayloads")
    void invalidRequestIdCannotBeSilentlyIgnoredOrCloseAnotherRequest(Map<String, Object> payload) {
        var requests = mock(FileParseRequestRepository.class);
        var checkpoints = mock(FileParseCheckpointRepository.class);
        var groups = mock(FileParseGroupRepository.class);
        var receipts = mock(FileParseStageReceiptRepository.class);
        var artifacts = mock(InternalArtifactApplicationService.class);
        var service = new FileParseLifecycleService(requests, checkpoints, groups, receipts, artifacts, CLOCK).withCompletionPublisher(fact -> { }).withJobRepository(currentJobs());
        var job = AsyncJob.create(7L, 11L, 401L, "file-parsing.pipeline", "BOOK", "4001", payload, 3, NOW);

        assertThatThrownBy(() -> service.onJobFailed(job)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.onJobCancelled(job)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(requests, checkpoints, groups, receipts, artifacts);
    }

    private static Stream<Map<String, Object>> invalidRequestPayloads() {
        return Stream.of(Map.of(), Map.of("requestId", 301L), Map.of("requestId", 301.9),
                Map.of("requestId", "0301"), Map.of("requestId", "+301"), Map.of("requestId", "invalid"));
    }

    @Test
    void cancellationClosesCheckpointGroupsReceiptsAndRemoteUploads() {
        FileParseRequestRepository requests = mock(FileParseRequestRepository.class);
        FileParseCheckpointRepository checkpoints = mock(FileParseCheckpointRepository.class);
        FileParseGroupRepository groups = mock(FileParseGroupRepository.class);
        FileParseStageReceiptRepository receipts = mock(FileParseStageReceiptRepository.class);
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        FileParseRequestSnapshot request = request();
        FileParseCheckpoint checkpoint = checkpoint();
        FileParseGroup group = group();
        FileParseStageReceiptSnapshot receipt = receipt();
        when(requests.compareAndSetState(
                7L, 11L, 301L, 2L, FileParseRequestStatus.CANCELLED,
                FileParseStageCode.EXTRACT, null, NOW
        )).thenReturn(true);
        when(checkpoints.findOpen(7L, 11L, 301L)).thenReturn(Optional.of(checkpoint));
        when(checkpoints.compareAndResolveCheckpoint(
                7L, 11L, 601L, 3L, FileParseCheckpointState.CANCELLED, "SYS_USER", 501L, NOW,
                Map.of("resolution", "REQUEST_CANCELLED")
        )).thenReturn(true);
        when(groups.findByRequestId(7L, 11L, 301L)).thenReturn(List.of(group));
        when(groups.compareAndUpdate(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(4L)))
                .thenReturn(true);
        when(receipts.findByRequestId(7L, 11L, 301L)).thenReturn(List.of(
                receipt, receipt(FileParseStageReceiptStatus.SUCCEEDED, "historic-finalized-file")));
        when(receipts.cancelActiveByRequest(7L, 11L, 301L, NOW)).thenReturn(1);
        FileParseLifecycleService service = new FileParseLifecycleService(
                requests,
                checkpoints,
                groups,
                receipts,
                internalArtifacts,
                CLOCK
        ).withCompletionPublisher(fact -> { }).withJobRepository(currentJobs());

        boolean changed = service.cancel(request, context());

        assertThat(changed).isTrue();
        verify(checkpoints).compareAndResolveCheckpoint(
                7L, 11L, 601L, 3L, FileParseCheckpointState.CANCELLED, "SYS_USER", 501L, NOW,
                Map.of("resolution", "REQUEST_CANCELLED")
        );
        verify(groups).compareAndUpdate(org.mockito.ArgumentMatchers.argThat(updated ->
                updated.state() == FileParseGroupState.CANCELLED
                        && updated.versionNo() == 5L
                        && updated.updatedById().equals(501L)
        ), org.mockito.ArgumentMatchers.eq(4L));
        verify(receipts).cancelActiveByRequest(7L, 11L, 301L, NOW);
        verify(internalArtifacts).cancelUpload(new CancelInternalFileUploadCommand(
                7L,
                11L,
                "file-1",
                "async-job:401:attempt:1"
        ));
        verify(internalArtifacts, org.mockito.Mockito.never()).cancelUpload(
                org.mockito.ArgumentMatchers.argThat(command -> command.fileCode().equals("historic-finalized-file")));
    }

    @Test
    void terminalAsyncFailureExpiresCheckpointWithoutCancellingRecoverableGroups() {
        FileParseRequestRepository requests = mock(FileParseRequestRepository.class);
        FileParseCheckpointRepository checkpoints = mock(FileParseCheckpointRepository.class);
        FileParseGroupRepository groups = mock(FileParseGroupRepository.class);
        FileParseStageReceiptRepository receipts = mock(FileParseStageReceiptRepository.class);
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        FileParseRequestSnapshot request = request();
        when(requests.findSnapshotByIdForUpdate(7L, 11L, 301L)).thenReturn(Optional.of(request));
        when(requests.compareAndSetState(
                7L, 11L, 301L, 2L, FileParseRequestStatus.FAILED,
                FileParseStageCode.EXTRACT, null, NOW
        )).thenReturn(true);
        when(checkpoints.findOpen(7L, 11L, 301L)).thenReturn(Optional.of(checkpoint()));
        when(checkpoints.compareAndResolveSystemCheckpoint(
                7L, 11L, 601L, 3L, FileParseCheckpointState.EXPIRED,
                "async-job:401:attempt:1", NOW, Map.of("resolution", "ASYNC_JOB_EXPIRED")
        )).thenReturn(true);
        when(receipts.findByRequestId(7L, 11L, 301L)).thenReturn(List.of());
        FileParseLifecycleService service = new FileParseLifecycleService(
                requests, checkpoints, groups, receipts, internalArtifacts, CLOCK
        ).withCompletionPublisher(fact -> { }).withJobRepository(currentJobs());

        service.onJobFailed(job(AsyncJobStatus.FAILED));

        verify(checkpoints).compareAndResolveSystemCheckpoint(
                7L, 11L, 601L, 3L, FileParseCheckpointState.EXPIRED,
                "async-job:401:attempt:1", NOW, Map.of("resolution", "ASYNC_JOB_EXPIRED")
        );
        verify(groups, never()).findByRequestId(7L, 11L, 301L);
        verify(receipts).cancelActiveByRequest(7L, 11L, 301L, NOW);
    }

    @Test
    void repeatedTerminalCancellationCompletesPreviouslyInterruptedCleanup() {
        FileParseRequestRepository requests = mock(FileParseRequestRepository.class);
        FileParseCheckpointRepository checkpoints = mock(FileParseCheckpointRepository.class);
        FileParseGroupRepository groups = mock(FileParseGroupRepository.class);
        FileParseStageReceiptRepository receipts = mock(FileParseStageReceiptRepository.class);
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        when(requests.findSnapshotByIdForUpdate(7L, 11L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.CANCELLED)));
        when(checkpoints.findOpen(7L, 11L, 301L)).thenReturn(Optional.of(checkpoint()));
        when(checkpoints.compareAndResolveSystemCheckpoint(
                7L, 11L, 601L, 3L, FileParseCheckpointState.CANCELLED,
                "async-job:401:attempt:1", NOW, Map.of("resolution", "ASYNC_JOB_CANCELLED")
        )).thenReturn(true);
        when(groups.findByRequestId(7L, 11L, 301L)).thenReturn(List.of(group()));
        when(groups.compareAndUpdate(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(4L)))
                .thenReturn(true);
        when(receipts.findByRequestId(7L, 11L, 301L)).thenReturn(List.of());
        FileParseLifecycleService service = new FileParseLifecycleService(
                requests, checkpoints, groups, receipts, internalArtifacts, CLOCK
        ).withCompletionPublisher(fact -> { }).withJobRepository(currentJobs());

        service.onJobCancelled(job(AsyncJobStatus.CANCELLED));

        verify(checkpoints).compareAndResolveSystemCheckpoint(
                7L, 11L, 601L, 3L, FileParseCheckpointState.CANCELLED,
                "async-job:401:attempt:1", NOW, Map.of("resolution", "ASYNC_JOB_CANCELLED")
        );
        verify(groups).compareAndUpdate(org.mockito.ArgumentMatchers.argThat(updated ->
                updated.state() == FileParseGroupState.CANCELLED
                        && "SYSTEM".equals(updated.updatedByType())
                        && updated.updatedById() == null
                        && "async-job:401:attempt:1".equals(updated.updatedByRef())
        ), org.mockito.ArgumentMatchers.eq(4L));
        verify(receipts).cancelActiveByRequest(7L, 11L, 301L, NOW);
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(7L, "tenant-7", "PLATFORM", "Tenant 7", 0L),
                new AppContext(11L, "app-b", "Secondary App", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of("FINANCE"),
                Set.of("file-parse:operate"),
                List.of(),
                "trace-1"
        ).withSessionId(701L);
    }

    private static FileParseRequestSnapshot request() {
        return request(FileParseRequestStatus.WAITING_CONFIRMATION);
    }

    private static FileParseRequestSnapshot request(FileParseRequestStatus status) {
        return new FileParseRequestSnapshot(
                301L, 7L, 11L, 101L, 201L, "invoice", "invoice-handler",
                "F001", "a".repeat(64), "BOOK", "4001", 401L, "idem-1",
                FileParseSubmissionMode.SINGLE_FILE, FileParseStageCode.EXTRACT,
                1, 1, 0, 0, 0, 0, status,
                "SYS_USER", 501L, NOW.minusSeconds(60), NOW.minusSeconds(30), null,
                status == FileParseRequestStatus.WAITING_CONFIRMATION ? 601L : null,
                2L
        );
    }

    private static FileParseCheckpoint checkpoint() {
        return new FileParseCheckpoint(
                601L, 7L, 11L, 301L, 401L, FileParseStageCode.EXTRACT, 2, 1,
                FileParseCheckpointType.GROUP_CONFIRMATION, FileParseCheckpointState.OPEN,
                null, Map.of(), 3L, NOW.plusSeconds(300), "SYS_USER", 501L, null,
                NOW.minusSeconds(30), null, null, null, null
        );
    }

    private static FileParseGroup group() {
        return new FileParseGroup(
                701L, 7L, 11L, 301L, "group-1", "DOCUMENT", 0,
                FileParseGroupState.CONFIRMED, BigDecimal.ONE, Map.of(), 4L,
                "SYS_USER", 501L, null, NOW.minusSeconds(45),
                "SYS_USER", 501L, null, NOW.minusSeconds(30)
        );
    }

    private static FileParseStageReceiptSnapshot receipt() {
        return receipt(FileParseStageReceiptStatus.WAITING_CALLBACK, "file-1");
    }

    private static FileParseStageReceiptSnapshot receipt(FileParseStageReceiptStatus status, String fileCode) {
        return new FileParseStageReceiptSnapshot(
                801L, 7L, 11L, 301L, 401L, FileParseStageCode.EXTRACT, 2,
                "remote-extract", "1", 1, 1, "stage-idem",
                FileParseExecutionTarget.MANAGED_FUNCTION, "inv-1",
                status, "b".repeat(64), null,
                Map.of(),
                Map.of(fileCode, Map.of(
                        "fileCode", fileCode,
                        "artifactRole", "EXTRACTED_TEXT"
                )),
                Map.of(), null, false, NOW.plusSeconds(300), NOW.minusSeconds(20),
                NOW.minusSeconds(10), null, 0L
        , 0L, null, null, null, Map.of(), null);
    }

    private static io.saasforge.asynctask.port.AsyncJobRepository currentJobs() {
        var jobs = mock(io.saasforge.asynctask.port.AsyncJobRepository.class);
        when(jobs.findByIdForUpdate(7L, 11L, 401L)).thenReturn(Optional.of(job(AsyncJobStatus.FAILED)));
        return jobs;
    }

    private static AsyncJob job(AsyncJobStatus status) {
        return AsyncJob.rehydrate(
                7L, 11L, 401L, new AsyncJobRequester(PrincipalType.SYS_USER, 501L),
                "file-parsing.pipeline", "BOOK", "4001", Map.of("requestId", "301", "profileCode", "invoice",
                        "profileVersionId", "201", "profileVersionNo", 1, "businessHandlerCode", "invoice-handler",
                        "inputFileCode", "F001", "inputDigest", "a".repeat(64), "bizType", "BOOK", "bizId", "4001"), 3,
                "idem-1", AsyncJobTriggerMode.SCHEDULED, 0, NOW.plusSeconds(300), "trace-1",
                NOW.minusSeconds(60), List.of(), status, 1, 0, "", Map.of(), "failed", NOW,
                NOW.minusSeconds(30), NOW, NOW, 2L
        );
    }
}
