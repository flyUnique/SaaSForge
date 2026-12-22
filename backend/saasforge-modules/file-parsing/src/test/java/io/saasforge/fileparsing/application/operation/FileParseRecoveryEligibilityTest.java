package io.saasforge.fileparsing.application.operation;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.file.application.DescribeInternalFileCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileNotFoundException;
import io.saasforge.file.application.InternalFileDescriptor;
import io.saasforge.fileparsing.application.scheduling.FileParseExecutionDeadline;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.core.workspace.FileParseInputItemState;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParseRecoveryEligibilityTest {

    private static final Instant NOW = Instant.parse("2026-10-30T00:00:00Z");
    private static final String DIGEST = "a".repeat(64);
    private static final AppContext APP = new AppContext(1L, "app-one", "App One", 0L);

    @Test
    void verifiesEveryPersistedInputWithItsExactBindingAndChecksum() {
        var items = mock(FileParseInputItemRepository.class);
        var files = mock(FileApplicationService.class);
        var admission = mock(FileParseResourceAdmission.class);
        var root = input(11L, null, FileParseInputSourceKind.BOUND_FILE, "input-one", DIGEST, 1L);
        var second = input(12L, null, FileParseInputSourceKind.UPLOAD_FILE, "input-two", DIGEST, 1L);
        var member = input(13L, 11L, FileParseInputSourceKind.ARCHIVE_MEMBER, "archive-member", DIGEST, 1L);
        when(items.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(root, second, member));
        when(files.describeInternalFile(any())).thenAnswer(invocation -> {
            DescribeInternalFileCommand command = invocation.getArgument(0);
            String code = command.reference().fileCode();
            assertThat(command.tenantId()).isEqualTo(7L);
            assertThat(command.appContext()).isEqualTo(APP);
            assertThat(command.expectedBinding()).isEqualTo(new ExpectedFileBinding("FILE_PARSE_REQUEST", "301",
                    code.equals("archive-member") ? "ARCHIVE_MEMBER" : "INPUT"));
            return new InternalFileDescriptor(code, "input.pdf", "application/pdf", 12L, DIGEST);
        });
        var readiness = new FileParseRecoveryReadiness(items, inputArtifacts(items), files, id -> APP, admission, (scope,requestId) -> true);

        assertThat(readiness.isReady(request(2))).isTrue();
        org.mockito.Mockito.doAnswer(invocation -> {
            DescribeInternalFileCommand command = invocation.getArgument(0);
            if (command.reference().fileCode().equals("input-two")) throw new FileNotFoundException("input-two");
            return new InternalFileDescriptor(command.reference().fileCode(), "input.pdf", "application/pdf", 12L, DIGEST);
        }).when(files).describeInternalFile(any());
        assertThat(readiness.isReady(request(2))).isFalse();
    }

    @Test
    void unknownExternalCallBlocksRecoveryEvenWhenAllFilesStillExist() {
        var items = mock(FileParseInputItemRepository.class);
        var files = mock(FileApplicationService.class);
        var admission = mock(FileParseResourceAdmission.class);
        when(admission.hasUnknownCalls(7L, 1L, 301L)).thenReturn(true);
        var readiness = new FileParseRecoveryReadiness(items, inputArtifacts(items), files, id -> APP, admission, (scope,requestId) -> true);

        assertThat(readiness.isReady(request())).isFalse();
        verify(files, never()).describeInternalFile(any());
    }

    @Test void unresolvedFlowNativeFactsBlockTheSharedReadinessBeforeQuotaOrFileChecks() {
        var items=mock(FileParseInputItemRepository.class);var files=mock(FileApplicationService.class);var admission=mock(FileParseResourceAdmission.class);
        var readiness=new FileParseRecoveryReadiness(items,inputArtifacts(items),files,id -> APP,admission,(scope,requestId) -> {
            assertThat(scope.tenantId()).isEqualTo(7L);assertThat(scope.sourceAppId()).isEqualTo(1L);assertThat(requestId).isEqualTo(301L);return false;
        });
        assertThat(readiness.isReady(request())).isFalse();
        verify(admission,never()).hasUnknownCalls(any(),any(),any());verify(files,never()).describeInternalFile(any());
    }

    @Test
    void missingInputsWrongAppChecksumOrRevokedBindingFailClosed() {
        var items = mock(FileParseInputItemRepository.class);
        var files = mock(FileApplicationService.class);
        var readiness = new FileParseRecoveryReadiness(items, inputArtifacts(items), files, id -> APP, mock(FileParseResourceAdmission.class), (scope,requestId) -> true);
        when(items.findByRequestId(7L, 1L, 301L)).thenReturn(List.of());
        assertThat(readiness.isReady(request())).isFalse();
        when(items.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(input(11L, null, FileParseInputSourceKind.BOUND_FILE, "input-one", DIGEST, 2L)));
        assertThat(readiness.isReady(request())).isFalse();
        when(items.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(input(11L, null, FileParseInputSourceKind.BOUND_FILE, "input-one", DIGEST, 1L)));
        when(files.describeInternalFile(any())).thenReturn(new InternalFileDescriptor("input-one", "input.pdf", "application/pdf", 12L, "b".repeat(64)));
        assertThat(readiness.isReady(request())).isFalse();
        when(files.describeInternalFile(any())).thenThrow(new FileAccessDeniedException("binding revoked"));
        assertThat(readiness.isReady(request())).isFalse();
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"MISSING", "UNBOUND", "DIGEST", "APP"})
    void persistedPreprocessPageMustRemainAvailableBoundAndUnchanged(String failure) {
        var items = mock(FileParseInputItemRepository.class);
        var artifacts = mock(FileParseArtifactRepository.class);
        var files = mock(FileApplicationService.class);
        when(items.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(input(11L, null, FileParseInputSourceKind.BOUND_FILE, "input-one", DIGEST, 1L)));
        when(artifacts.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(
                artifact(21L, 1L, 11L, FileParseArtifactRole.INPUT, "input-one"),
                artifact(22L, failure.equals("APP") ? 2L : 1L, 11L, FileParseArtifactRole.PREPROCESS_PAGE, "page-one")));
        when(files.describeInternalFile(any())).thenAnswer(invocation -> {
            DescribeInternalFileCommand command = invocation.getArgument(0);
            String code = command.reference().fileCode();
            if (code.equals("page-one")) {
                assertThat(command.expectedBinding()).isEqualTo(new ExpectedFileBinding("FILE_PARSE_REQUEST", "301", "PREPROCESS_PAGE"));
                if (failure.equals("MISSING")) throw new FileNotFoundException(code);
                if (failure.equals("UNBOUND")) throw new FileAccessDeniedException("binding revoked");
            }
            return new InternalFileDescriptor(code, "input.pdf", "application/pdf", 12L,
                    code.equals("page-one") && failure.equals("DIGEST") ? "b".repeat(64) : DIGEST);
        });
        var readiness = new FileParseRecoveryReadiness(items, artifacts, files, id -> APP, mock(FileParseResourceAdmission.class), (scope,requestId) -> true);

        assertThat(readiness.isReady(request())).isFalse();
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"NONE", "NO_PRIMARY", "CROSS_APP"})
    void requiredInputArtifactMetadataMustRemainPresentAndScoped(String failure) {
        var items = mock(FileParseInputItemRepository.class);
        var artifacts = mock(FileParseArtifactRepository.class);
        var files = mock(FileApplicationService.class);
        when(items.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(input(11L, null, FileParseInputSourceKind.BOUND_FILE, "input-one", DIGEST, 1L)));
        var persisted = failure.equals("NONE") ? List.<FileParseArtifact>of()
                : List.of(artifact(21L, failure.equals("CROSS_APP") ? 2L : 1L, 11L,
                        failure.equals("NO_PRIMARY") ? FileParseArtifactRole.PREPROCESS_PAGE : FileParseArtifactRole.INPUT,
                        "input-one"));
        when(artifacts.findByRequestId(7L, 1L, 301L)).thenReturn(persisted);
        when(files.describeInternalFile(any())).thenReturn(new InternalFileDescriptor("input-one", "input.pdf", "application/pdf", 12L, DIGEST));
        var readiness = new FileParseRecoveryReadiness(items, artifacts, files, id -> APP, mock(FileParseResourceAdmission.class), (scope,requestId) -> true);

        assertThat(readiness.isReady(request())).isFalse();
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("invalidInputClosures")
    void rejectsIncompleteDuplicatedOrCyclicPersistedInputs(int submittedRootCount, List<FileParseInputItem> persistedInputs) {
        var items = mock(FileParseInputItemRepository.class);
        var files = mock(FileApplicationService.class);
        when(items.findByRequestId(7L, 1L, 301L)).thenReturn(persistedInputs);
        when(files.describeInternalFile(any())).thenAnswer(invocation -> {
            DescribeInternalFileCommand command = invocation.getArgument(0);
            return new InternalFileDescriptor(command.reference().fileCode(), "input.pdf", "application/pdf", 12L, DIGEST);
        });
        var readiness = new FileParseRecoveryReadiness(items, inputArtifacts(items), files, id -> APP, mock(FileParseResourceAdmission.class), (scope,requestId) -> true);

        assertThat(readiness.isReady(request(submittedRootCount))).isFalse();
    }

    private static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> invalidInputClosures() {
        var root = input(11L, null, FileParseInputSourceKind.BOUND_FILE, "input-one", DIGEST, 1L);
        return java.util.stream.Stream.of(
                org.junit.jupiter.params.provider.Arguments.of(2, List.of(root)),
                org.junit.jupiter.params.provider.Arguments.of(2, List.of(root, root)),
                org.junit.jupiter.params.provider.Arguments.of(1, List.of(root,
                        input(12L, 12L, FileParseInputSourceKind.ARCHIVE_MEMBER, "member-self", DIGEST, 1L))),
                org.junit.jupiter.params.provider.Arguments.of(1, List.of(root,
                        input(12L, 13L, FileParseInputSourceKind.ARCHIVE_MEMBER, "member-cycle-a", DIGEST, 1L),
                        input(13L, 12L, FileParseInputSourceKind.ARCHIVE_MEMBER, "member-cycle-b", DIGEST, 1L))));
    }

    @Test
    void dependencyFailurePropagatesInsteadOfBeingReportedAsMissingSource() {
        var items = mock(FileParseInputItemRepository.class);
        var files = mock(FileApplicationService.class);
        when(items.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(input(11L, null, FileParseInputSourceKind.BOUND_FILE, "input-one", DIGEST, 1L)));
        when(files.describeInternalFile(any())).thenThrow(new IllegalStateException("database unavailable"));
        var readiness = new FileParseRecoveryReadiness(items, inputArtifacts(items), files, id -> APP, mock(FileParseResourceAdmission.class), (scope,requestId) -> true);

        assertThatThrownBy(() -> readiness.isReady(request())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void sharedPolicyRejectsRequestAndStageRecoveryWhenReadinessIsFalse() {
        var policy = new FileParseRecoveryEligibility(value -> false);
        assertThat(policy.retryEligible(request(), false, Optional.of(job(1L, 401L, "file-parsing.pipeline", "ORDER", "301", NOW)), Optional.empty())).isFalse();
        assertThat(policy.retryStageEligible(request(), false, Optional.of(job(1L, 401L, "file-parsing.pipeline", "ORDER", "301", NOW)),
                Optional.empty(), FileParseStageCode.EXTRACT)).isFalse();
    }

    @Test
    void missingNativeDeadlineDoesNotAdvertiseRetryEligibility() {
        var policy = new FileParseRecoveryEligibility(value -> true);
        assertThat(policy.retryEligible(request(), false,
                Optional.of(job(1L, 401L, "file-parsing.pipeline", "ORDER", "301", null)), Optional.empty())).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"2,401,file-parsing.pipeline,ORDER,301", "1,402,file-parsing.pipeline,ORDER,301", "1,401,other-job,ORDER,301", "1,401,file-parsing.pipeline,OTHER,301", "1,401,file-parsing.pipeline,ORDER,302"})
    void cancelEligibilityRejectsADifferentNativeExecutionIdentity(Long appId, Long jobId, String type, String bizType, String payloadRequestId) {
        var policy = new FileParseRecoveryEligibility(value -> true);
        assertThat(policy.cancelEligible(request(), false,
                Optional.of(job(appId, jobId, type, bizType, payloadRequestId, NOW.plusSeconds(900))))).isFalse();
    }

    @Test
    void cancelEligibilityKeepsAValidFailedExecutionDiscardableEvenWithUnavailableInputs() {
        var policy = new FileParseRecoveryEligibility(value -> false);
        assertThat(policy.cancelEligible(request(), false,
                Optional.of(job(1L, 401L, "file-parsing.pipeline", "ORDER", "301", NOW.plusSeconds(900))))).isTrue();
    }

    @Test
    void persistedNativeDeadlineIsUsedWithoutReconstructingItFromRequestAge() {
        var jobs = mock(AsyncJobRepository.class);
        when(jobs.findById(7L, 1L, 401L)).thenReturn(Optional.of(job(1L, 401L, "file-parsing.pipeline", "ORDER", "301", NOW.plusSeconds(900))));
        assertThat(new FileParseExecutionDeadline(jobs).require(request())).isEqualTo(NOW.plusSeconds(900));
    }

    @ParameterizedTest
    @CsvSource({"2,401,file-parsing.pipeline,ORDER,301", "1,402,file-parsing.pipeline,ORDER,301", "1,401,other-job,ORDER,301", "1,401,file-parsing.pipeline,OTHER,301", "1,401,file-parsing.pipeline,ORDER,302"})
    void rejectsWrongAppJobTypeBusinessOrRequestIdentity(Long appId, Long jobId, String type, String bizType, String payloadRequestId) {
        var jobs = mock(AsyncJobRepository.class);
        when(jobs.findById(7L, 1L, 401L)).thenReturn(Optional.of(job(appId, jobId, type, bizType, payloadRequestId, NOW.plusSeconds(900))));
        assertThatThrownBy(() -> new FileParseExecutionDeadline(jobs).require(request())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void missingPersistedTimeoutIsRejectedWithoutAConfiguredFallback() {
        var jobs = mock(AsyncJobRepository.class);
        when(jobs.findById(7L, 1L, 401L)).thenReturn(Optional.of(job(1L, 401L, "file-parsing.pipeline", "ORDER", "301", null)));
        assertThatThrownBy(() -> new FileParseExecutionDeadline(jobs).require(request())).isInstanceOf(IllegalStateException.class);
    }

    private static FileParseRequestSnapshot request() {
        return request(1);
    }

    private static FileParseRequestSnapshot request(int inputCount) {
        return new FileParseRequestSnapshot(301L, 7L, 1L, 101L, 201L, "invoice", "invoice-handler", "input-one", DIGEST,
                "ORDER", "INV-1", 401L, "request-301", FileParseSubmissionMode.SINGLE_FILE, null,
                inputCount, 1, 0, 0, 0, 0, FileParseRequestStatus.FAILED, "SYS_USER", 501L,
                NOW.minusSeconds(3600), null, NOW.minusSeconds(2700), null, 2L);
    }

    private static FileParseInputItem input(Long id, Long parentId, FileParseInputSourceKind kind, String fileCode, String digest, Long appId) {
        return new FileParseInputItem(id, 7L, appId, 301L, parentId, kind, fileCode, null, "input.pdf", "application/pdf", 12L,
                digest, null, id.intValue(), FileParseInputItemState.INSPECTED, Map.of(), "SYS_USER", 501L, NOW.minusSeconds(3600));
    }

    private static FileParseArtifactRepository inputArtifacts(FileParseInputItemRepository inputs) {
        var artifacts = mock(FileParseArtifactRepository.class);
        when(artifacts.findByRequestId(7L, 1L, 301L)).thenAnswer(invocation -> inputs.findByRequestId(7L, 1L, 301L).stream()
                .map(input -> artifact(input.inputItemId() + 100L, input.sourceAppId(), input.inputItemId(),
                        switch (input.sourceKind()) {
                            case BOUND_FILE, UPLOAD_FILE -> FileParseArtifactRole.INPUT;
                            case ARCHIVE_MEMBER -> FileParseArtifactRole.ARCHIVE_MEMBER;
                            case DERIVED_PAGE -> FileParseArtifactRole.PREPROCESS_PAGE;
                        }, input.fileCode())).toList());
        return artifacts;
    }

    private static FileParseArtifact artifact(Long id, Long appId, Long inputItemId, FileParseArtifactRole role, String fileCode) {
        return new FileParseArtifact(id, 7L, appId, 301L, inputItemId, role == FileParseArtifactRole.INPUT ? null : 601L,
                role, fileCode, "application/pdf", 12L, DIGEST, null, null, null, null, false, true, Map.of(),
                "SYSTEM", null, "stage:source", NOW.minusSeconds(3600));
    }

    private static AsyncJob job(Long appId, Long jobId, String type, String bizType, String payloadRequestId, Instant timeoutAt) {
        return AsyncJob.rehydrate(7L, appId, jobId, AsyncJobRequester.system(), type, bizType, "INV-1", Map.of("requestId", payloadRequestId),
                3, "job-401", AsyncJobTriggerMode.SCHEDULED, 0, timeoutAt, "trace", NOW.minusSeconds(3600), List.of(),
                AsyncJobStatus.FAILED, 1, 0, "", Map.of(), "failure", NOW.minusSeconds(3600), null, NOW.minusSeconds(2700), NOW.minusSeconds(2700), 1L);
    }
}
