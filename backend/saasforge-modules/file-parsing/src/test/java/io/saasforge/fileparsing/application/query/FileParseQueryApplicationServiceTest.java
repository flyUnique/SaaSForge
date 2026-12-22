package io.saasforge.fileparsing.application.query;

import io.saasforge.fileparsing.application.operation.FileParseRecoveryEligibility;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.file.application.CreateInternalFileProcessingUrlCommand;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.file.application.InternalFileContent;
import io.saasforge.file.application.InternalFileDescriptor;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.ReadReferencedInternalFileCommand;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileUploadMode;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.common.crypto.Sha256Digests;
import org.junit.jupiter.params.provider.EnumSource;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadScope;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;
import io.saasforge.fileparsing.core.workspace.FileParseIssueSeverity;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.core.workspace.FileParseInputItemState;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseIssueRepository;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParseQueryApplicationServiceTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Instant NOW = Instant.parse("2026-08-24T00:00:00Z");
    private static final String DIGEST = "abcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcd";
    private static final String CANDIDATE_DIGEST =
            "1ec3b407ead0152e832d63bfe2d57bd89179a716bb62143f1dea4d5e1010baeb";

    @Test
    void requestOnlySensitiveQueryRejectsCandidateBoundToAnotherProfile() {
        var requests = mock(FileParseRequestRepository.class);
        var items = mock(FileParseCandidateItemRepository.class);
        when(requests.findSnapshotById(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.CANDIDATE_READY)));
        when(items.findById(7L, 1L, 301L, 901L))
                .thenReturn(Optional.of(candidateItem(901L, FileParseCandidateItemState.READY, Map.of(), 202L)));
        var service = queryService(requests, profileRepository(), mock(FileParseResultRepository.class),
                mock(FileParseStageReceiptRepository.class), items, mock(AsyncJobRepository.class), handler());
        assertThatThrownBy(() -> service.getCandidateItem(context(), 301L, 901L))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("profile");
    }

    @Test
    void artifactPreviewUrlUsesReadOnlyTransactionWithoutCentralWrites() throws NoSuchMethodException {
        Transactional transactional = FileParseQueryApplicationService.class
                .getMethod("createArtifactPreviewUrl", SecurityContext.class, Long.class, Long.class)
                .getAnnotation(Transactional.class);

        assertThat(transactional).isNotNull();
        assertThat(transactional.readOnly()).isTrue();
    }

    @Test
    void batchStatusesUsesAuthorizedScopeAndDoesNotLoadDetails() {
        FileParseRequestRepository requests = mock(FileParseRequestRepository.class);
        FileParseResultRepository results = mock(FileParseResultRepository.class);
        FileParseStageReceiptRepository receipts = mock(FileParseStageReceiptRepository.class);
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        FileParseBusinessHandler handler = handler();
        FileParseBusinessReadScope scope = FileParseBusinessReadScope.only(Set.of("INV-1"));
        when(handler.resolveReadScope(any(), eq(FileParseBusinessAction.READ), any())).thenReturn(scope);
        when(requests.findStatusSnapshots(7L, 1L, "invoice", "INV-1", scope, List.of(301L, 302L)))
                .thenReturn(List.of(request(FileParseRequestStatus.PROCESSING)));
        FileParseQueryApplicationService service = queryService(
                requests, profileRepository(), results, receipts, jobs, handler);

        var statuses = service.statuses(new FileParseRequestStatusQuery(
                context(), "invoice", "INV-1", List.of(301L, 302L, 301L)));

        assertThat(statuses).hasSize(1);
        assertThat(statuses.getFirst().requestId()).isEqualTo(301L);
        assertThat(statuses.getFirst().status()).isEqualTo(FileParseRequestStatus.PROCESSING);
        assertThat(statuses.getFirst().asyncJobId()).isEqualTo(401L);
        org.mockito.Mockito.verifyNoInteractions(results, receipts, jobs);
        verify(handler).requireAccess(any(), eq(new FileParseBusinessReference("ORDER", "INV-1")), eq(FileParseBusinessAction.READ));
        org.mockito.Mockito.doThrow(new IllegalArgumentException("book access denied")).when(handler)
                .requireAccess(any(), any(), eq(FileParseBusinessAction.READ));
        assertThatThrownBy(() -> service.statuses(new FileParseRequestStatusQuery(
                context(), "invoice", "INV-1", List.of(301L, 302L))))
                .hasMessage("book access denied");

        assertThatThrownBy(() -> new FileParseRequestStatusQuery(context(), "invoice", null, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FileParseRequestStatusQuery(context(), "invoice", null, List.of(0L)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nativeSourceRequiresSensitiveBusinessAccessBeforeArtifactMetadata() {
        var requests = mock(FileParseRequestRepository.class);
        var business = handler();
        when(requests.findSnapshotById(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.ACCEPTED)));
        org.mockito.Mockito.doThrow(new SecurityException("sensitive denied"))
                .when(business)
                .requireAccess(any(), any(), eq(FileParseBusinessAction.READ_SENSITIVE));
        var service =
                queryService(
                        requests,
                        profileRepository(),
                        mock(FileParseResultRepository.class),
                        mock(FileParseStageReceiptRepository.class),
                        mock(AsyncJobRepository.class),
                        business);
        assertThatThrownBy(() -> service.authorizeNativeText(context(), 301L, 801L))
                .isInstanceOf(SecurityException.class)
                .hasMessage("sensitive denied");
    }

    @Test
    void nativeInspectionDistinguishesPersistedWithdrawalFromDependencyFailure() {
        var requests = mock(FileParseRequestRepository.class);
        var results = mock(FileParseResultRepository.class);
        var receipts = mock(FileParseStageReceiptRepository.class);
        var artifacts = mock(FileParseArtifactRepository.class);
        var business = handler();
        var service = new FileParseQueryApplicationService(requests, profileRepository(), results,
                receipts, mock(FileParseCandidateItemRepository.class), artifacts,
                mock(FileParseGroupRepository.class), mock(FileParseIssueRepository.class),
                mock(FileParseCheckpointRepository.class), mock(AsyncJobRepository.class),
                new FileParseBusinessHandlerRegistry(List.of(business)));
        assertThat(service.inspectNativeText(context(), 301L, 801L).reason().name()).isEqualTo("REQUEST_MISSING");
        assertThatThrownBy(() -> service.authorizeNativeText(context(), 301L, 801L))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("file parse request not found");
        when(requests.findSnapshotById(7L, 1L, 301L)).thenReturn(Optional.of(request(FileParseRequestStatus.CREATED)));
        assertThat(service.inspectNativeText(context(), 301L, 801L).reason().name()).isEqualTo("REQUEST_NOT_READY");
        when(requests.findSnapshotById(7L, 1L, 301L)).thenReturn(Optional.of(request(FileParseRequestStatus.ACCEPTED)));
        assertThat(service.inspectNativeText(context(), 301L, 801L).reason().name()).isEqualTo("RESULT_MISSING");
        var result = mock(FileParseResultSnapshot.class);
        when(results.findByRequestId(7L, 1L, 301L)).thenReturn(Optional.of(result));
        var missingDependency = queryService(requests, profileRepository(), results, receipts,
                mock(AsyncJobRepository.class), business);
        assertThatThrownBy(() -> missingDependency.inspectNativeText(context(),301L,801L))
                .isInstanceOf(IllegalStateException.class).hasMessage("native source is unavailable");
        assertThat(service.inspectNativeText(context(), 301L, 801L).reason().name()).isEqualTo("ARTIFACT_MISSING");
        var artifact = mock(FileParseArtifact.class);
        when(artifact.artifactId()).thenReturn(801L);
        when(artifact.artifactRole()).thenReturn(FileParseArtifactRole.NATIVE_TEXT);
        when(artifacts.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(artifact));
        assertThat(service.inspectNativeText(context(), 301L, 801L).reason().name()).isEqualTo("ARTIFACT_NOT_FINALIZED");
        when(artifact.stageReceiptId()).thenReturn(901L);
        var receipt = mock(FileParseStageReceiptSnapshot.class);
        when(receipt.receiptId()).thenReturn(901L);
        when(receipt.status()).thenReturn(FileParseStageReceiptStatus.FAILED);
        when(receipts.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(receipt));
        assertThat(service.inspectNativeText(context(),301L,801L).reason().name()).isEqualTo("ARTIFACT_NOT_FINALIZED");
        when(receipt.status()).thenReturn(FileParseStageReceiptStatus.SUCCEEDED);
        when(receipt.outputRedactedAt()).thenReturn(NOW);
        assertThat(service.inspectNativeText(context(), 301L, 801L).reason().name()).isEqualTo("RESULT_REDACTED");
        when(receipt.outputRedactedAt()).thenReturn(null);
        assertThat(service.inspectNativeText(context(), 301L, 801L).artifact()).isSameAs(artifact);
        assertThat(service.authorizeNativeText(context(), 301L, 801L)).isSameAs(artifact);
        when(artifact.fileCode()).thenReturn("native-file");
        assertThat(service.authorizeNativeTextFile(context(), 301L, "native-file")).isSameAs(artifact);
    }

    @Test
    void nativeInspectionPropagatesGenericHandlerAndSqlErrors() {
        var requests = mock(FileParseRequestRepository.class);
        var business = handler();
        var service = queryService(requests, profileRepository(), mock(FileParseResultRepository.class),
                mock(FileParseStageReceiptRepository.class), mock(AsyncJobRepository.class), business);
        var sql = new org.springframework.dao.DataAccessResourceFailureException("fixture database unavailable");
        when(requests.findSnapshotById(7L, 1L, 301L)).thenThrow(sql);
        assertThatThrownBy(() -> service.inspectNativeText(context(), 301L, 801L)).isSameAs(sql);
        org.mockito.Mockito.doReturn(Optional.of(request(FileParseRequestStatus.ACCEPTED)))
                .when(requests).findSnapshotById(7L, 1L, 301L);
        var failure = new IllegalStateException("fixture dependency unavailable");
        org.mockito.Mockito.doThrow(failure).when(business).requireAccess(any(), any(), eq(FileParseBusinessAction.READ_SENSITIVE));
        assertThatThrownBy(() -> service.inspectNativeText(context(), 301L, 801L)).isSameAs(failure);
        assertThatThrownBy(() -> service.authorizeNativeText(context(), 301L, 801L)).isSameAs(failure);
    }

    @Test
    void pageResolvesHandlerScopeBeforeRepositoryAndReturnsSafeEligibility() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseProfileRepository profileRepository = profileRepository();
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseStageReceiptRepository receiptRepository = mock(FileParseStageReceiptRepository.class);
        FileParseArtifactRepository artifactRepository = mock(FileParseArtifactRepository.class);
        AsyncJobRepository asyncJobRepository = mock(AsyncJobRepository.class);
        FileParseIssueRepository issueRepository = mock(FileParseIssueRepository.class);
        FileParseBusinessHandler handler = handler();
        FileParseBusinessReadScope scope = FileParseBusinessReadScope.only(Set.of("INV-1"));
        when(handler.resolveReadScope(any(), eq(FileParseBusinessAction.READ), any())).thenReturn(scope);
        when(requestRepository.countByScope(7L, 1L, "invoice", null, scope)).thenReturn(1L);
        when(requestRepository.pageByScope(7L, 1L, "invoice", null, scope, 0, 20))
                .thenReturn(List.of(request(FileParseRequestStatus.CREATED)));
        when(artifactRepository.findByRequestIds(7L, 1L, List.of(301L))).thenReturn(List.of(artifact()));
        when(asyncJobRepository.findByIds(7L, Set.of(401L))).thenReturn(List.of(job(AsyncJobStatus.PENDING)));
        FileParseQueryApplicationService service = new FileParseQueryApplicationService(
                requestRepository,
                profileRepository,
                resultRepository,
                receiptRepository,
                mock(FileParseCandidateItemRepository.class),
                artifactRepository,
                mock(FileParseGroupRepository.class),
                issueRepository,
                mock(FileParseCheckpointRepository.class),
                asyncJobRepository,
                new FileParseBusinessHandlerRegistry(List.of(handler))
        );

        FileParseRequestPage page = service.page(new FileParseRequestPageQuery(context(), "invoice", null, 1, 20));

        InOrder order = inOrder(handler, requestRepository);
        order.verify(handler).resolveReadScope(any(), eq(FileParseBusinessAction.READ), any());
        order.verify(requestRepository).countByScope(7L, 1L, "invoice", null, scope);
        assertThat(page.total()).isEqualTo(1);
        assertThat(page.items()).hasSize(1);
        FileParseRequestView view = page.items().getFirst();
        assertThat(view.requestId()).isEqualTo(301L);
        assertThat(view.profileCode()).isEqualTo("invoice");
        assertThat(view.retryEligible()).isFalse();
        assertThat(view.cancelEligible()).isTrue();
        assertThat(view.safeSummary()).doesNotContainKeys("candidate", "candidateDigest");
        assertThat(view.artifacts()).extracting(FileParseArtifactView::artifactId).containsExactly(801L);
        assertThat(view.artifacts().getFirst().safeSummary()).doesNotContainKeys("signedUrl", "providerRawBody");
        when(requestRepository.pageByScope(7L, 1L, "invoice", null, scope, 0, 20))
                .thenReturn(List.of(request(FileParseRequestStatus.FAILED)));
        when(issueRepository.findLatestByRequestIds(7L, 1L, List.of(301L))).thenReturn(List.of(issue()));
        FileParseRequestView failed = service.page(new FileParseRequestPageQuery(context(), "invoice", null, 1, 20))
                .items().getFirst();
        assertThat(failed.issues()).singleElement().satisfies(value -> assertThat(value.safeMessage()).isEqualTo(issue().safeMessage()));

    }

    @Test
    void pageLoadsOneHundredRowsWithFixedBatchRepositoryCalls() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseStageReceiptRepository receiptRepository = mock(FileParseStageReceiptRepository.class);
        FileParseArtifactRepository artifactRepository = mock(FileParseArtifactRepository.class);
        FileParseCheckpointRepository checkpointRepository = mock(FileParseCheckpointRepository.class);
        AsyncJobRepository asyncJobRepository = mock(AsyncJobRepository.class);
        FileParseBusinessHandler handler = handler();
        FileParseBusinessReadScope scope = FileParseBusinessReadScope.only(Set.of("INV-1"));
        List<FileParseRequestSnapshot> requests = java.util.stream.LongStream.rangeClosed(1, 100)
                .mapToObj(id -> request(FileParseRequestStatus.PROCESSING, null, id))
                .toList();
        List<Long> requestIds = requests.stream().map(FileParseRequestSnapshot::requestId).toList();
        Set<Long> jobIds = requests.stream().map(FileParseRequestSnapshot::asyncJobId)
                .collect(java.util.stream.Collectors.toSet());
        when(handler.resolveReadScope(any(), eq(FileParseBusinessAction.READ), any())).thenReturn(scope);
        when(requestRepository.countByScope(7L, 1L, "invoice", null, scope)).thenReturn(100L);
        when(requestRepository.pageByScope(7L, 1L, "invoice", null, scope, 0, 100)).thenReturn(requests);
        when(resultRepository.findByRequestIds(7L, 1L, requestIds)).thenReturn(List.of());
        when(artifactRepository.findByRequestIds(7L, 1L, requestIds)).thenReturn(List.of());
        when(checkpointRepository.findLatestByRequestIds(7L, 1L, requestIds)).thenReturn(List.of());
        when(receiptRepository.findLatestByRequestIds(7L, 1L, requestIds)).thenReturn(List.of());
        when(asyncJobRepository.findByIds(7L, jobIds)).thenReturn(List.of());
        FileParseQueryApplicationService service = new FileParseQueryApplicationService(
                requestRepository, profileRepository(), resultRepository, receiptRepository,
                mock(FileParseCandidateItemRepository.class), artifactRepository,
                mock(FileParseGroupRepository.class), mock(FileParseIssueRepository.class), checkpointRepository,
                asyncJobRepository, new FileParseBusinessHandlerRegistry(List.of(handler)));

        FileParseRequestPage page = service.page(new FileParseRequestPageQuery(
                context(), "invoice", null, 1, 100));

        assertThat(page.items()).hasSize(100);
        verify(resultRepository).findByRequestIds(7L, 1L, requestIds);
        verify(artifactRepository).findByRequestIds(7L, 1L, requestIds);
        verify(checkpointRepository).findLatestByRequestIds(7L, 1L, requestIds);
        verify(receiptRepository).findLatestByRequestIds(7L, 1L, requestIds);
        verify(asyncJobRepository).findByIds(7L, jobIds);
        verify(resultRepository, never()).findByRequestId(any(), any(), any());
        verify(artifactRepository, never()).findByRequestId(any(), any(), any());
        verify(checkpointRepository, never()).findLatestByRequestId(any(), any(), any());
        verify(receiptRepository, never()).findLatestByRequestId(any(), any(), any());
        verify(asyncJobRepository, never()).findById(any(), any(), any());
    }

    @Test
    void pagePushesStatusFiltersIntoRepository() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseProfileRepository profileRepository = profileRepository();
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseStageReceiptRepository receiptRepository = mock(FileParseStageReceiptRepository.class);
        FileParseArtifactRepository artifactRepository = mock(FileParseArtifactRepository.class);
        AsyncJobRepository asyncJobRepository = mock(AsyncJobRepository.class);
        FileParseBusinessHandler handler = handler();
        FileParseBusinessReadScope scope = FileParseBusinessReadScope.only(Set.of("INV-1"));
        List<FileParseRequestStatus> statuses = List.of(
                FileParseRequestStatus.WAITING_CONFIRMATION,
                FileParseRequestStatus.CANDIDATE_READY
        );
        when(handler.resolveReadScope(any(), eq(FileParseBusinessAction.READ), any())).thenReturn(scope);
        when(requestRepository.countByScope(7L, 1L, "invoice", null, scope, statuses)).thenReturn(1L);
        when(requestRepository.pageByScope(7L, 1L, "invoice", null, scope, statuses, 0, 20))
                .thenReturn(List.of(request(FileParseRequestStatus.CANDIDATE_READY)));
        when(artifactRepository.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(artifact()));
        when(asyncJobRepository.findById(7L, 1L, 401L)).thenReturn(Optional.of(job(AsyncJobStatus.SUCCEEDED)));
        FileParseQueryApplicationService service = new FileParseQueryApplicationService(
                requestRepository,
                profileRepository,
                resultRepository,
                receiptRepository,
                mock(FileParseCandidateItemRepository.class),
                artifactRepository,
                mock(FileParseGroupRepository.class),
                mock(FileParseIssueRepository.class),
                mock(FileParseCheckpointRepository.class),
                asyncJobRepository,
                new FileParseBusinessHandlerRegistry(List.of(handler))
        );

        FileParseRequestPage page = service.page(new FileParseRequestPageQuery(
                context(),
                "invoice",
                null,
                statuses,
                1,
                20
        ));

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.items()).hasSize(1);
        verify(requestRepository).countByScope(7L, 1L, "invoice", null, scope, statuses);
        verify(requestRepository).pageByScope(7L, 1L, "invoice", null, scope, statuses, 0, 20);
    }

    @Test
    void pagePushesBizIdFilterIntoRepository() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseProfileRepository profileRepository = profileRepository();
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseStageReceiptRepository receiptRepository = mock(FileParseStageReceiptRepository.class);
        FileParseArtifactRepository artifactRepository = mock(FileParseArtifactRepository.class);
        AsyncJobRepository asyncJobRepository = mock(AsyncJobRepository.class);
        FileParseBusinessHandler handler = handler();
        FileParseBusinessReadScope scope = FileParseBusinessReadScope.only(Set.of("BOOK-1", "BOOK-2"));
        List<FileParseRequestStatus> statuses = List.of(FileParseRequestStatus.CANDIDATE_READY);
        when(handler.resolveReadScope(any(), eq(FileParseBusinessAction.READ), any())).thenReturn(scope);
        when(requestRepository.countByScope(7L, 1L, "invoice", null, "BOOK-1", scope, statuses)).thenReturn(1L);
        when(requestRepository.pageByScope(7L, 1L, "invoice", null, "BOOK-1", scope, statuses, 0, 20))
                .thenReturn(List.of(request(FileParseRequestStatus.CANDIDATE_READY)));
        when(artifactRepository.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(artifact()));
        when(asyncJobRepository.findById(7L, 1L, 401L)).thenReturn(Optional.of(job(AsyncJobStatus.SUCCEEDED)));
        FileParseQueryApplicationService service = new FileParseQueryApplicationService(
                requestRepository,
                profileRepository,
                resultRepository,
                receiptRepository,
                mock(FileParseCandidateItemRepository.class),
                artifactRepository,
                mock(FileParseGroupRepository.class),
                mock(FileParseIssueRepository.class),
                mock(FileParseCheckpointRepository.class),
                asyncJobRepository,
                new FileParseBusinessHandlerRegistry(List.of(handler))
        );

        FileParseRequestPage page = service.page(new FileParseRequestPageQuery(
                context(),
                "invoice",
                null,
                "BOOK-1",
                statuses,
                1,
                20
        ));

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.items()).hasSize(1);
        verify(requestRepository).countByScope(7L, 1L, "invoice", null, "BOOK-1", scope, statuses);
        verify(requestRepository).pageByScope(7L, 1L, "invoice", null, "BOOK-1", scope, statuses, 0, 20);
    }

    @Test
    void waitingConfirmationPageUsesOpenCheckpointSafeSummary() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseProfileRepository profileRepository = profileRepository();
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseCheckpointRepository checkpointRepository = mock(FileParseCheckpointRepository.class);
        AsyncJobRepository asyncJobRepository = mock(AsyncJobRepository.class);
        FileParseBusinessHandler handler = handler();
        FileParseBusinessReadScope scope = FileParseBusinessReadScope.only(Set.of("INV-1"));
        when(handler.resolveReadScope(any(), eq(FileParseBusinessAction.READ), any())).thenReturn(scope);
        when(requestRepository.countByScope(7L, 1L, "invoice", null, scope)).thenReturn(1L);
        when(requestRepository.pageByScope(7L, 1L, "invoice", null, scope, 0, 20))
                .thenReturn(List.of(request(FileParseRequestStatus.WAITING_CONFIRMATION, 701L)));
        when(resultRepository.findByRequestId(7L, 1L, 301L)).thenReturn(Optional.empty());
        when(checkpointRepository.findLatestByRequestIds(7L, 1L, List.of(301L)))
                .thenReturn(List.of(checkpoint(Map.of(
                        "checkpointType", "GROUP_CONFIRMATION",
                        "preparseSummary", Map.of(
                                "companyName", "香港威衡电子有限公司",
                                "bankName", "HSBC",
                                "periodCode", "2025-03",
                                "accountNo", "454-874447-838"
                        )
                ))));
        when(asyncJobRepository.findByIds(7L, Set.of(401L)))
                .thenReturn(List.of(job(AsyncJobStatus.WAITING_INPUT)));
        FileParseQueryApplicationService service = new FileParseQueryApplicationService(
                requestRepository,
                profileRepository,
                resultRepository,
                mock(FileParseStageReceiptRepository.class),
                mock(FileParseCandidateItemRepository.class),
                mock(FileParseArtifactRepository.class),
                mock(FileParseGroupRepository.class),
                mock(FileParseIssueRepository.class),
                checkpointRepository,
                asyncJobRepository,
                new FileParseBusinessHandlerRegistry(List.of(handler))
        );

        FileParseRequestPage page = service.page(new FileParseRequestPageQuery(context(), "invoice", null, 1, 20));

        assertThat(page.items()).singleElement().satisfies(view -> {
            assertThat(view.status()).isEqualTo(FileParseRequestStatus.WAITING_CONFIRMATION);
            assertThat(view.safeSummary()).containsKey("preparseSummary");
            @SuppressWarnings("unchecked")
            Map<String, Object> preparseSummary = (Map<String, Object>) view.safeSummary().get("preparseSummary");
            assertThat(preparseSummary)
                    .containsEntry("companyName", "香港威衡电子有限公司")
                    .containsEntry("bankName", "HSBC")
                    .containsEntry("periodCode", "2025-03")
                    .containsEntry("accountNo", "454-874447-838");
        });
    }

    @Test
    void processingPageUsesExtractedArchiveMemberFilenameFromPrimaryInput() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseInputItemRepository inputItemRepository = mock(FileParseInputItemRepository.class);
        AsyncJobRepository asyncJobRepository = mock(AsyncJobRepository.class);
        FileParseBusinessHandler handler = handler();
        FileParseBusinessReadScope scope = FileParseBusinessReadScope.only(Set.of("INV-1"));
        when(handler.resolveReadScope(any(), eq(FileParseBusinessAction.READ), any())).thenReturn(scope);
        when(requestRepository.countByScope(7L, 1L, "invoice", null, scope)).thenReturn(1L);
        when(requestRepository.pageByScope(7L, 1L, "invoice", null, scope, 0, 20))
                .thenReturn(List.of(request(FileParseRequestStatus.PROCESSING)));
        when(inputItemRepository.findByRequestIds(7L, 1L, List.of(301L)))
                .thenReturn(List.of(inputItem("F001", "2026年3月流水.pdf", 0)));
        when(asyncJobRepository.findByIds(7L, Set.of(401L)))
                .thenReturn(List.of(job(AsyncJobStatus.RUNNING)));
        FileParseQueryApplicationService service = queryServiceWithInputs(
                requestRepository,
                resultRepository,
                asyncJobRepository,
                handler,
                inputItemRepository
        );

        FileParseRequestPage page = service.page(new FileParseRequestPageQuery(context(), "invoice", null, 1, 20));

        assertThat(page.items()).singleElement().satisfies(view ->
                assertThat(view.safeSummary()).containsEntry("originalName", "2026年3月流水.pdf"));
    }

    @ParameterizedTest
    @CsvSource({"OTHER,0", "F001,1"})
    void pageRejectsInputThatDoesNotMatchTheDeclaredPrimary(String fileCode, int itemOrder) {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseInputItemRepository inputItemRepository = mock(FileParseInputItemRepository.class);
        AsyncJobRepository asyncJobRepository = mock(AsyncJobRepository.class);
        FileParseBusinessHandler handler = handler();
        FileParseBusinessReadScope scope = FileParseBusinessReadScope.only(Set.of("INV-1"));
        when(handler.resolveReadScope(any(), eq(FileParseBusinessAction.READ), any())).thenReturn(scope);
        when(requestRepository.countByScope(7L, 1L, "invoice", null, scope)).thenReturn(1L);
        when(requestRepository.pageByScope(7L, 1L, "invoice", null, scope, 0, 20))
                .thenReturn(List.of(request(FileParseRequestStatus.PROCESSING)));
        when(inputItemRepository.findByRequestIds(7L, 1L, List.of(301L)))
                .thenReturn(List.of(inputItem(fileCode, "unrelated.pdf", itemOrder)));
        FileParseQueryApplicationService service = queryServiceWithInputs(
                requestRepository, resultRepository, asyncJobRepository, handler, inputItemRepository);

        assertThatThrownBy(() -> service.page(new FileParseRequestPageQuery(context(), "invoice", null, 1, 20)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("primary input");
    }

    @Test
    void pageRejectsRequestWithoutPersistedPrimaryInput() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseInputItemRepository inputItemRepository = mock(FileParseInputItemRepository.class);
        FileParseBusinessHandler handler = handler();
        FileParseBusinessReadScope scope = FileParseBusinessReadScope.only(Set.of("INV-1"));
        when(handler.resolveReadScope(any(), eq(FileParseBusinessAction.READ), any())).thenReturn(scope);
        when(requestRepository.countByScope(7L, 1L, "invoice", null, scope)).thenReturn(1L);
        when(requestRepository.pageByScope(7L, 1L, "invoice", null, scope, 0, 20))
                .thenReturn(List.of(request(FileParseRequestStatus.PROCESSING)));
        when(inputItemRepository.findByRequestIds(7L, 1L, List.of(301L))).thenReturn(List.of());
        FileParseQueryApplicationService service = queryServiceWithInputs(
                requestRepository, mock(FileParseResultRepository.class), mock(AsyncJobRepository.class),
                handler, inputItemRepository);

        assertThatThrownBy(() -> service.page(new FileParseRequestPageQuery(context(), "invoice", null, 1, 20)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("primary input");
    }

    @Test
    void candidatePagePreservesResultSummaryWhenAddingPrimaryInputFilename() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseInputItemRepository inputItemRepository = mock(FileParseInputItemRepository.class);
        AsyncJobRepository asyncJobRepository = mock(AsyncJobRepository.class);
        FileParseBusinessHandler handler = handler();
        FileParseBusinessReadScope scope = FileParseBusinessReadScope.only(Set.of("INV-1"));
        when(handler.resolveReadScope(any(), eq(FileParseBusinessAction.READ), any())).thenReturn(scope);
        when(requestRepository.countByScope(7L, 1L, "invoice", null, scope)).thenReturn(1L);
        when(requestRepository.pageByScope(7L, 1L, "invoice", null, scope, 0, 20))
                .thenReturn(List.of(request(FileParseRequestStatus.CANDIDATE_READY)));
        when(resultRepository.findByRequestIds(7L, 1L, List.of(301L)))
                .thenReturn(List.of(storedResult(
                        Map.of("invoiceNo", "INV-001", "amount", 100),
                        Map.of("qualityScore", 96, "originalName", "file_v9dr5j119wa70weqd5gg90nj5s")
                )));
        when(inputItemRepository.findByRequestIds(7L, 1L, List.of(301L)))
                .thenReturn(List.of(inputItem("F001", "3月份hsbc.pdf", 0)));
        when(asyncJobRepository.findByIds(7L, Set.of(401L)))
                .thenReturn(List.of(job(AsyncJobStatus.SUCCEEDED)));
        FileParseQueryApplicationService service = queryServiceWithInputs(
                requestRepository,
                resultRepository,
                asyncJobRepository,
                handler,
                inputItemRepository
        );

        FileParseRequestPage page = service.page(new FileParseRequestPageQuery(context(), "invoice", null, 1, 20));

        assertThat(page.items()).singleElement().satisfies(view -> assertThat(view.safeSummary())
                .containsEntry("qualityScore", 96)
                .containsEntry("originalName", "3月份hsbc.pdf"));
    }

    @ParameterizedTest
    @CsvSource({"CANDIDATE_READY,true", "PROCESSING,false", "WAITING_CALLBACK,false", "PROCESSING,true"})
    void pageKeepsPreparseSummaryFromLatestCheckpoint(FileParseRequestStatus status, boolean hasResult) {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseProfileRepository profileRepository = profileRepository();
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseCheckpointRepository checkpointRepository = mock(FileParseCheckpointRepository.class);
        AsyncJobRepository asyncJobRepository = mock(AsyncJobRepository.class);
        FileParseBusinessHandler handler = handler();
        FileParseBusinessReadScope scope = FileParseBusinessReadScope.only(Set.of("INV-1"));
        when(handler.resolveReadScope(any(), eq(FileParseBusinessAction.READ), any())).thenReturn(scope);
        when(requestRepository.countByScope(7L, 1L, "invoice", null, scope)).thenReturn(1L);
        when(requestRepository.pageByScope(7L, 1L, "invoice", null, scope, 0, 20))
                .thenReturn(List.of(request(status)));
        when(resultRepository.findByRequestIds(7L, 1L, List.of(301L)))
                .thenReturn(hasResult ? List.of(storedResult(Map.of("invoiceNo", "INV-001", "amount", 100))) : List.of());
        when(checkpointRepository.findLatestByRequestIds(7L, 1L, List.of(301L)))
                .thenReturn(List.of(checkpoint(FileParseCheckpointState.CONFIRMED, Map.of(
                        "checkpointType", "GROUP_CONFIRMATION",
                        "preparseSummary", Map.of(
                                "companyName", "香港威衡电子有限公司",
                                "pageCount", 5,
                                "counterpartyPreview", List.of(Map.of("counterpartyName", "ACME TRADING LIMITED"))
                        )
                ))));
        when(asyncJobRepository.findByIds(7L, Set.of(401L)))
                .thenReturn(List.of(job(AsyncJobStatus.SUCCEEDED)));
        FileParseQueryApplicationService service = new FileParseQueryApplicationService(
                requestRepository,
                profileRepository,
                resultRepository,
                mock(FileParseStageReceiptRepository.class),
                mock(FileParseCandidateItemRepository.class),
                mock(FileParseArtifactRepository.class),
                mock(FileParseGroupRepository.class),
                mock(FileParseIssueRepository.class),
                checkpointRepository,
                asyncJobRepository,
                new FileParseBusinessHandlerRegistry(List.of(handler))
        );

        FileParseRequestPage page = service.page(new FileParseRequestPageQuery(context(), "invoice", null, 1, 20));

        assertThat(page.items()).singleElement().satisfies(view -> {
            assertThat(view.status()).isEqualTo(status);
            if (hasResult) {
                assertThat(view.safeSummary()).containsEntry("qualityScore", 96);
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> preparseSummary = (Map<String, Object>) view.safeSummary().get("preparseSummary");
            assertThat(preparseSummary)
                    .containsEntry("companyName", "香港威衡电子有限公司")
                    .containsEntry("pageCount", 5);
            assertThat((List<?>) preparseSummary.get("counterpartyPreview"))
                    .singleElement()
                    .satisfies(item -> assertThat(((Map<?, ?>) item).get("counterpartyName"))
                            .isEqualTo("ACME TRADING LIMITED"));
        });
    }

    @Test
    void pageRequiresExactlyOneProfileCode() {
        FileParseQueryApplicationService service = queryService(
                mock(FileParseRequestRepository.class),
                profileRepository(),
                mock(FileParseResultRepository.class),
                mock(FileParseStageReceiptRepository.class),
                mock(AsyncJobRepository.class),
                handler()
        );

        assertThatThrownBy(() -> service.page(new FileParseRequestPageQuery(context(), " ", null, 1, 20)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("profileCode");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"MISSING", "UNBOUND", "DIGEST", "APP"})
    void unavailablePersistedPageBlocksQueryRequestRetryAndStageRetry(String failure) {
        var requests = mock(FileParseRequestRepository.class);
        var results = mock(FileParseResultRepository.class);
        var receipts = mock(FileParseStageReceiptRepository.class);
        var jobs = mock(AsyncJobRepository.class);
        var files = mock(io.saasforge.file.application.FileApplicationService.class);
        var inputs = mock(FileParseInputItemRepository.class);
        var artifacts = mock(FileParseArtifactRepository.class);
        var controls = mock(io.saasforge.asynctask.core.AsyncJobControlService.class);
        var snapshot = request(FileParseRequestStatus.FAILED);
        when(requests.findSnapshotById(7L, 1L, 301L)).thenReturn(Optional.of(snapshot));
        when(requests.findSnapshotByIdForUpdate(7L, 1L, 301L)).thenReturn(Optional.of(snapshot));
        when(requests.resetForRetry(7L, 1L, 301L, 2L, NOW)).thenReturn(true);
        when(jobs.findById(7L, 1L, 401L)).thenReturn(Optional.of(job(AsyncJobStatus.FAILED)));
        when(controls.retry(7L, 1L, 401L)).thenReturn(job(AsyncJobStatus.PENDING));
        when(inputs.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(inputItem("F001", "input.pdf", 0)));
        var original = new FileParseArtifact(800L, 7L, 1L, 301L, 1101L, null, FileParseArtifactRole.INPUT,
                "F001", "application/pdf", 1200L, DIGEST, null, null, null, null, false, true, Map.of(),
                "SYSTEM", null, "stage:source", NOW);
        var page = new FileParseArtifact(801L, 7L, failure.equals("APP") ? 2L : 1L, 301L, 1101L, 601L,
                FileParseArtifactRole.PREPROCESS_PAGE, "PAGE-1", "image/png", 1200L, DIGEST, 0, "1", 1200, 1600,
                true, true, Map.of(), "SYSTEM", null, "stage:preprocess", NOW);
        when(artifacts.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(original, page));
        when(files.describeInternalFile(any())).thenAnswer(invocation -> {
            io.saasforge.file.application.DescribeInternalFileCommand command = invocation.getArgument(0);
            String code = command.reference().fileCode();
            if (code.equals("PAGE-1") && failure.equals("MISSING")) throw new io.saasforge.file.application.FileNotFoundException(code);
            if (code.equals("PAGE-1") && failure.equals("UNBOUND")) throw new io.saasforge.file.application.FileAccessDeniedException("binding revoked");
            return new io.saasforge.file.application.InternalFileDescriptor(code, "input.pdf",
                    code.equals("PAGE-1") ? "image/png" : "application/pdf", 1200L,
                    code.equals("PAGE-1") && failure.equals("DIGEST") ? "b".repeat(64) : DIGEST);
        });
        var failedReceipt = new FileParseStageReceiptSnapshot(601L, 7L, 1L, 301L, 401L, FileParseStageCode.EXTRACT,
                2, "document.ocr-extract", "1", 1, 1, "stage-idem", FileParseExecutionTarget.IN_PROCESS,
                null, FileParseStageReceiptStatus.FAILED, DIGEST, null, Map.of(), Map.of(), Map.of(),
                "OCR_PROVIDER_TIMEOUT", true, null, NOW, NOW, NOW, 0L, 0L, null, null, null, Map.of(), null);
        when(receipts.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(failedReceipt));
        when(receipts.findLatestByRequestId(7L, 1L, 301L)).thenReturn(Optional.of(failedReceipt));
        var readiness = new io.saasforge.fileparsing.application.operation.FileParseRecoveryReadiness(inputs, artifacts, files,
                appId -> new AppContext(appId, "app-one", "App One", 0L),
                mock(io.saasforge.fileparsing.port.FileParseResourceAdmission.class), (scope,requestId) -> true);
        var policy = new FileParseRecoveryEligibility(readiness::isReady);
        var query = queryService(requests, profileRepository(), results, receipts, jobs, handler()).withRecoveryEligibility(policy);
        var operations = new io.saasforge.fileparsing.application.operation.FileParseOperationApplicationService(requests,
                results, receipts, jobs, controls, new FileParseBusinessHandlerRegistry(List.of(handler())),
                mock(io.saasforge.fileparsing.application.operation.FileParseLifecycleService.class), Clock.fixed(NOW, ZoneOffset.UTC))
                .withRecoveryEligibility(policy);

        assertThat(query.get(context(), 301L).retryEligible()).isFalse();
        assertThatThrownBy(() -> operations.retry(context(), 301L))
                .isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class,
                        exception -> assertThat(exception.errorCode()).isEqualTo("FILE_PARSE_REQUEST_NOT_RETRYABLE"));
        assertThatThrownBy(() -> operations.retryStage(context(), 301L, FileParseStageCode.EXTRACT))
                .isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class,
                        exception -> assertThat(exception.errorCode()).isEqualTo("FILE_PARSE_STAGE_NOT_RETRYABLE"));
        verify(controls, org.mockito.Mockito.never()).retry(any(), any(), any());
    }

    @Test
    void queryAndRetryAgreeWhenAnExternalCallIsUnknownOrAnInputDisappears() {
        var requests = mock(FileParseRequestRepository.class);
        var results = mock(FileParseResultRepository.class);
        var receipts = mock(FileParseStageReceiptRepository.class);
        var jobs = mock(AsyncJobRepository.class);
        var files = mock(io.saasforge.file.application.FileApplicationService.class);
        var inputs = mock(FileParseInputItemRepository.class);
        var artifacts = mock(FileParseArtifactRepository.class);
        when(artifacts.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(new FileParseArtifact(800L, 7L, 1L, 301L,
                1101L, null, FileParseArtifactRole.INPUT, "F001", "application/pdf", 1200L, DIGEST,
                null, null, null, null, false, true, Map.of(), "SYSTEM", null, "stage:source", NOW)));
        var admission = mock(io.saasforge.fileparsing.port.FileParseResourceAdmission.class);
        var controls = mock(io.saasforge.asynctask.core.AsyncJobControlService.class);
        var handlers = new FileParseBusinessHandlerRegistry(List.of(handler()));
        var snapshot = request(FileParseRequestStatus.FAILED);
        when(requests.findSnapshotById(7L, 1L, 301L)).thenReturn(Optional.of(snapshot));
        when(requests.findSnapshotByIdForUpdate(7L, 1L, 301L)).thenReturn(Optional.of(snapshot));
        when(jobs.findById(7L, 1L, 401L)).thenReturn(Optional.of(job(AsyncJobStatus.FAILED)));
        when(inputs.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(inputItem("F001", "input.pdf", 0)));
        when(files.describeInternalFile(any())).thenReturn(new io.saasforge.file.application.InternalFileDescriptor(
                "F001", "input.pdf", "application/pdf", 1200L, DIGEST));
        var readiness = new io.saasforge.fileparsing.application.operation.FileParseRecoveryReadiness(
                inputs, artifacts, files, appId -> new AppContext(appId, "app-one", "App One", 0L), admission, (scope,requestId) -> true);
        var policy = new FileParseRecoveryEligibility(readiness::isReady);
        var query = queryService(requests, profileRepository(), results, receipts, jobs, handler())
                .withRecoveryEligibility(policy);
        var operations = new io.saasforge.fileparsing.application.operation.FileParseOperationApplicationService(
                requests, results, receipts, jobs, controls, handlers,
                mock(io.saasforge.fileparsing.application.operation.FileParseLifecycleService.class),
                Clock.fixed(NOW, ZoneOffset.UTC)).withRecoveryEligibility(policy);
        assertThat(query.get(context(), 301L).retryEligible()).isTrue();

        when(admission.hasUnknownCalls(7L, 1L, 301L)).thenReturn(true);
        assertThat(query.get(context(), 301L).retryEligible()).isFalse();
        assertThatThrownBy(() -> operations.retry(context(), 301L))
                .isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class,
                        failure -> assertThat(failure.errorCode()).isEqualTo("FILE_PARSE_REQUEST_NOT_RETRYABLE"));

        when(admission.hasUnknownCalls(7L, 1L, 301L)).thenReturn(false);
        when(files.describeInternalFile(any())).thenThrow(new io.saasforge.file.application.FileNotFoundException("F001"));
        assertThat(query.get(context(), 301L).retryEligible()).isFalse();
        assertThatThrownBy(() -> operations.retry(context(), 301L))
                .isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class,
                        failure -> assertThat(failure.errorCode()).isEqualTo("FILE_PARSE_REQUEST_NOT_RETRYABLE"));
        verify(controls, org.mockito.Mockito.never()).retry(any(), any(), any());
    }

    @Test
    void detailMarksDiscardableFailedAndCandidateRequestsCancelEligible() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseStageReceiptRepository receiptRepository = mock(FileParseStageReceiptRepository.class);
        AsyncJobRepository asyncJobRepository = mock(AsyncJobRepository.class);
        FileParseBusinessHandler handler = handler();
        when(requestRepository.findSnapshotById(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.FAILED)));
        when(resultRepository.findByRequestId(7L, 1L, 301L)).thenReturn(Optional.empty());
        when(asyncJobRepository.findById(7L, 1L, 401L)).thenReturn(Optional.of(job(AsyncJobStatus.FAILED)));
        when(receiptRepository.findLatestByRequestId(7L, 1L, 301L)).thenReturn(Optional.empty());
        FileParseQueryApplicationService service = queryService(
                requestRepository,
                profileRepository(),
                resultRepository,
                receiptRepository,
                asyncJobRepository,
                handler
        );

        FileParseRequestView failedView = service.get(context(), 301L);

        assertThat(failedView.cancelEligible()).isTrue();
        assertThat(failedView.retryEligible()).isTrue();

        when(requestRepository.findSnapshotById(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.CANDIDATE_READY)));
        when(resultRepository.findByRequestId(7L, 1L, 301L)).thenReturn(Optional.of(storedResult(Map.of(
                "invoiceNo",
                "INV-001"
        ))));
        when(asyncJobRepository.findById(7L, 1L, 401L)).thenReturn(Optional.of(job(AsyncJobStatus.SUCCEEDED)));

        FileParseRequestView candidateView = service.get(context(), 301L);

        assertThat(candidateView.cancelEligible()).isTrue();

        when(requestRepository.findSnapshotById(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.ACCEPTED)));

        FileParseRequestView acceptedView = service.get(context(), 301L);

        assertThat(acceptedView.cancelEligible()).isFalse();
    }

    @Test
    void requestDetailIncludesWorkspaceSummaryTimelineAndNoSensitivePayload() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseStageReceiptRepository receiptRepository = mock(FileParseStageReceiptRepository.class);
        FileParseArtifactRepository artifactRepository = mock(FileParseArtifactRepository.class);
        FileParseGroupRepository groupRepository = mock(FileParseGroupRepository.class);
        FileParseIssueRepository issueRepository = mock(FileParseIssueRepository.class);
        AsyncJobRepository asyncJobRepository = mock(AsyncJobRepository.class);
        FileParseBusinessHandler handler = handler();
        when(requestRepository.findSnapshotById(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.PROCESSING)));
        when(resultRepository.findByRequestId(7L, 1L, 301L)).thenReturn(Optional.of(storedResult(Map.of(
                "invoiceNo", "INV-001"
        ))));
        when(asyncJobRepository.findById(7L, 1L, 401L)).thenReturn(Optional.of(job(AsyncJobStatus.RUNNING)));
        when(artifactRepository.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(artifact()));
        when(groupRepository.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(group()));
        when(issueRepository.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(issue()));
        when(receiptRepository.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(receipt()));
        FileParseQueryApplicationService service = new FileParseQueryApplicationService(
                requestRepository,
                profileRepository(),
                resultRepository,
                receiptRepository,
                mock(FileParseCandidateItemRepository.class),
                artifactRepository,
                groupRepository,
                issueRepository,
                mock(FileParseCheckpointRepository.class),
                asyncJobRepository,
                new FileParseBusinessHandlerRegistry(List.of(handler))
        );

        FileParseRequestView view = service.get(context(), 301L);

        verify(handler).requireAccess(any(), eq(new FileParseBusinessReference("ORDER", "INV-1")),
                eq(FileParseBusinessAction.READ));
        assertThat(view.inputItemCount()).isEqualTo(1);
        assertThat(view.artifacts()).extracting(FileParseArtifactView::artifactRole)
                .contains(FileParseArtifactRole.PREPROCESS_PAGE.name());
        assertThat(view.groups()).extracting(FileParseGroupView::groupCode).contains("group-1");
        assertThat(view.issues()).extracting(FileParseIssueView::issueCode)
                .contains("FILE_PARSE_LOW_CONFIDENCE");
        assertThat(view.stageTimeline()).extracting(FileParseStageTimelineView::stageCode)
                .contains(FileParseStageCode.EXTRACT.name());
        assertThat(view.timingAnalysis()).isNotNull();
        assertThat(view.timingAnalysis().stages()).extracting(FileParseStageTimingView::stageCode)
                .containsExactly(FileParseStageCode.EXTRACT.name());
        assertThat(view.stageTimeline().getFirst().durationMs()).isGreaterThanOrEqualTo(0);
        assertThat(view.toString()).doesNotContain(
                "candidate_payload",
                "secret-value",
                "private-detail-ref",
                "https://signed.internal"
        );
    }

    @Test
    void createsPreviewUrlForRequestArtifactWithExpectedBinding() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseResultRepository resultRepository = mock(FileParseResultRepository.class);
        FileParseStageReceiptRepository receiptRepository = mock(FileParseStageReceiptRepository.class);
        FileParseArtifactRepository artifactRepository = mock(FileParseArtifactRepository.class);
        AsyncJobRepository asyncJobRepository = mock(AsyncJobRepository.class);
        FileApplicationService fileApplicationService = mock(FileApplicationService.class);
        FileParseBusinessHandler handler = handler();
        when(requestRepository.findSnapshotById(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.CANDIDATE_READY)));
        when(artifactRepository.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(artifact()));
        when(fileApplicationService.createInternalProcessingUrl(
                any(CreateInternalFileProcessingUrlCommand.class),
                any(InternalFileExecutionContext.class)
        ))
                .thenReturn(new InternalFileProcessingUrl(
                        URI.create("http://localhost:9000/saasforge/page.png?token=preview"),
                        "page.png",
                        "image/png",
                        NOW.plus(Duration.ofMinutes(5))
                ));
        FileParseQueryApplicationService service = new FileParseQueryApplicationService(
                requestRepository,
                profileRepository(),
                resultRepository,
                receiptRepository,
                mock(FileParseCandidateItemRepository.class),
                artifactRepository,
                mock(FileParseGroupRepository.class),
                mock(FileParseIssueRepository.class),
                mock(FileParseCheckpointRepository.class),
                asyncJobRepository,
                new FileParseBusinessHandlerRegistry(List.of(handler)),
                Clock.fixed(NOW, ZoneOffset.UTC),
                fileApplicationService
        );

        FileParseArtifactPreviewUrlView view = service.createArtifactPreviewUrl(context(), 301L, 801L);

        assertThat(view.requestId()).isEqualTo(301L);
        assertThat(view.artifactId()).isEqualTo(801L);
        assertThat(view.fileCode()).isEqualTo("PAGE-1");
        assertThat(view.url()).hasToString("http://localhost:9000/saasforge/page.png?token=preview");
        verify(handler).requireAccess(any(), eq(new FileParseBusinessReference("ORDER", "INV-1")),
                eq(FileParseBusinessAction.READ));
        ArgumentCaptor<CreateInternalFileProcessingUrlCommand> commandCaptor =
                ArgumentCaptor.forClass(CreateInternalFileProcessingUrlCommand.class);
        ArgumentCaptor<InternalFileExecutionContext> executionContextCaptor =
                ArgumentCaptor.forClass(InternalFileExecutionContext.class);
        verify(fileApplicationService).createInternalProcessingUrl(
                commandCaptor.capture(),
                executionContextCaptor.capture()
        );
        assertThat(commandCaptor.getValue().tenantId()).isEqualTo(7L);
        assertThat(commandCaptor.getValue().fileCode()).isEqualTo("PAGE-1");
        assertThat(commandCaptor.getValue().purpose()).isEqualTo("file-parse-artifact-preview");
        assertThat(commandCaptor.getValue().expectedBinding().bizType()).isEqualTo("FILE_PARSE_REQUEST");
        assertThat(commandCaptor.getValue().expectedBinding().bizId()).isEqualTo("301");
        assertThat(commandCaptor.getValue().expectedBinding().bizRole()).isEqualTo("PREPROCESS_PAGE");
        assertThat(executionContextCaptor.getValue().appContext()).isEqualTo(context().appContext());
        assertThat(executionContextCaptor.getValue().executionReference())
                .isEqualTo("FILE_PARSE_REQUEST:301:file-parse-artifact-preview");
    }

    @Test
    void candidateItemListRequiresReadAccessAndReturnsOnlySafeFields() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseProfileRepository profileRepository = profileRepository();
        FileParseCandidateItemRepository candidateItemRepository = mock(FileParseCandidateItemRepository.class);
        FileParseBusinessHandler handler = handler();
        when(requestRepository.findSnapshotById(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.PARTIALLY_READY)));
        when(candidateItemRepository.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(candidateItem(
                901L,
                FileParseCandidateItemState.READY,
                Map.of(
                        "qualityBand", "HIGH",
                        "candidate", Map.of("invoiceNo", "INV-001"),
                        "candidateDigest", CANDIDATE_DIGEST
                )
        )));
        FileParseQueryApplicationService service = queryService(
                requestRepository,
                profileRepository,
                mock(FileParseResultRepository.class),
                mock(FileParseStageReceiptRepository.class),
                candidateItemRepository,
                mock(AsyncJobRepository.class),
                handler
        );

        List<FileParseCandidateItemView> items = service.listCandidateItems(context(), 301L);

        verify(handler).requireAccess(any(), eq(new FileParseBusinessReference("ORDER", "INV-1")),
                eq(FileParseBusinessAction.READ));
        assertThat(items).hasSize(1);
        FileParseCandidateItemView item = items.getFirst();
        assertThat(item.candidateItemId()).isEqualTo(901L);
        assertThat(item.state()).isEqualTo(FileParseCandidateItemState.READY);
        assertThat(item.qualityScore()).isEqualTo(96);
        assertThat(item.safeSummary()).containsEntry("qualityBand", "HIGH");
        assertThat(item.safeSummary()).doesNotContainKeys("candidate", "candidateDigest");
    }

    @Test
    void candidateItemListExcludesDeletedItems() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseProfileRepository profileRepository = profileRepository();
        FileParseCandidateItemRepository candidateItemRepository = mock(FileParseCandidateItemRepository.class);
        FileParseBusinessHandler handler = handler();
        when(requestRepository.findSnapshotById(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.PARTIALLY_READY)));
        when(candidateItemRepository.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(
                candidateItem(901L, FileParseCandidateItemState.READY, Map.of("qualityBand", "HIGH")),
                candidateItem(902L, FileParseCandidateItemState.DELETED, Map.of("qualityBand", "LOW")),
                candidateItem(903L, FileParseCandidateItemState.FAILED, Map.of("qualityBand", "LOW"))
        ));
        FileParseQueryApplicationService service = queryService(
                requestRepository,
                profileRepository,
                mock(FileParseResultRepository.class),
                mock(FileParseStageReceiptRepository.class),
                candidateItemRepository,
                mock(AsyncJobRepository.class),
                handler
        );

        List<FileParseCandidateItemView> items = service.listCandidateItems(context(), 301L);

        assertThat(items).extracting(FileParseCandidateItemView::candidateItemId)
                .containsExactly(901L, 903L);
    }

    @Test
    void candidateItemDetailRequiresSensitiveAccessAndReturnsCandidatePayload() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseProfileRepository profileRepository = profileRepository();
        FileParseCandidateItemRepository candidateItemRepository = mock(FileParseCandidateItemRepository.class);
        FileParseBusinessHandler handler = handler();
        when(requestRepository.findSnapshotById(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.CANDIDATE_READY)));
        when(candidateItemRepository.findById(7L, 1L, 301L, 901L)).thenReturn(Optional.of(candidateItem(
                901L,
                FileParseCandidateItemState.READY,
                Map.of("qualityBand", "HIGH")
        )));
        FileParseQueryApplicationService service = queryService(
                requestRepository,
                profileRepository,
                mock(FileParseResultRepository.class),
                mock(FileParseStageReceiptRepository.class),
                candidateItemRepository,
                mock(AsyncJobRepository.class),
                handler
        );

        FileParseSensitiveCandidateItemView item = service.getCandidateItem(context(), 301L, 901L);

        verify(handler).requireAccess(any(), eq(new FileParseBusinessReference("ORDER", "INV-1")),
                eq(FileParseBusinessAction.READ_SENSITIVE));
        assertThat(item.candidateItemId()).isEqualTo(901L);
        assertThat(item.candidate().get("invoiceNo").asText()).isEqualTo("INV-001");
        assertThat(item.safeSummary()).containsEntry("qualityBand", "HIGH");
    }

    @ParameterizedTest
    @EnumSource(value = FileParseArtifactRole.class, names = {"INPUT", "ARCHIVE_MEMBER", "PREPROCESS_PAGE", "NATIVE_TEXT"})
    void protectedArtifactBodyUsesSensitiveAccessAndActualRequestBinding(FileParseArtifactRole role) {
        var fixture = contentFixture(role, "image/png", 3L, Sha256Digests.bytes(new byte[]{1, 2, 3}));
        var content = fixture.service().readArtifactContent(context(), 301L, 801L);
        assertThat(content.bytes()).containsExactly((byte) 1, (byte) 2, (byte) 3);
        assertThat(content.safeFilename()).isEqualTo("internal-PAGE-1.png");
        verify(fixture.handler()).requireAccess(any(), eq(new FileParseBusinessReference("ORDER", "INV-1")),
                eq(FileParseBusinessAction.READ_SENSITIVE));
        var command = ArgumentCaptor.forClass(ReadReferencedInternalFileCommand.class);
        verify(fixture.files()).readReferencedInternalFile(command.capture(), eq(20 * 1024 * 1024));
        assertThat(command.getValue().context().appContext()).isEqualTo(context().appContext());
        assertThat(command.getValue().runtimeTenantId()).isEqualTo(7L);
        assertThat(command.getValue().reference().fileCode()).isEqualTo("PAGE-1");
        assertThat(command.getValue().expectedBinding())
                .isEqualTo(new ExpectedFileBinding("FILE_PARSE_REQUEST", "301", role.name()));
        assertThat(command.getValue().allowedContentTypes()).containsExactlyInAnyOrder(
                "image/png", "image/jpeg", "image/webp", "application/pdf", "text/plain", "application/json", "text/csv");
        verify(fixture.files(), never()).createInternalProcessingUrl(any(), any());
    }

    @Test
    void protectedArtifactBodyChecksCurrentAuthorizationBeforeArtifactOrFileRead() {
        var fixture = contentFixture(FileParseArtifactRole.PREPROCESS_PAGE, "image/png", 3L,
                Sha256Digests.bytes(new byte[]{1, 2, 3}));
        org.mockito.Mockito.doThrow(new SecurityException("sensitive denied")).when(fixture.handler())
                .requireAccess(any(), any(), eq(FileParseBusinessAction.READ_SENSITIVE));
        assertThatThrownBy(() -> fixture.service().readArtifactContent(context(), 301L, 801L))
                .isInstanceOf(SecurityException.class).hasMessage("sensitive denied");
        org.mockito.Mockito.verifyNoInteractions(fixture.artifacts(), fixture.files());
    }

    @ParameterizedTest
    @CsvSource({"2,7", "1,8"})
    void protectedArtifactBodyDoesNotCrossAppOrTenant(Long appId, Long tenantId) {
        var fixture = contentFixture(FileParseArtifactRole.INPUT, "image/png", 3L,
                Sha256Digests.bytes(new byte[]{1, 2, 3}));
        SecurityContext current = new SecurityContext(new TenantContext(tenantId, "tenant", "PLATFORM", "Tenant", 1L),
                new AppContext(appId, "app", "App", 0L), Set.of(tenantId), context().actor(), Set.of(), Set.of(),
                List.of(), null, Set.of(), Set.of(), "cross-scope", AuthenticationMethod.BEARER, 901L);
        assertThatThrownBy(() -> fixture.service().readArtifactContent(current, 301L, 801L))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("request not found");
        verify(fixture.requests()).findSnapshotById(tenantId, appId, 301L);
        org.mockito.Mockito.verifyNoInteractions(fixture.artifacts(), fixture.files());
    }

    @Test
    void protectedArtifactBodyRejectsAnArtifactFromAnotherRequest() {
        var fixture = contentFixture(FileParseArtifactRole.INPUT, "image/png", 3L,
                Sha256Digests.bytes(new byte[]{1, 2, 3}));
        when(fixture.artifacts().findByRequestId(7L, 1L, 301L)).thenReturn(List.of(
                contentArtifact(FileParseArtifactRole.INPUT, "image/png", 3L,
                        Sha256Digests.bytes(new byte[]{1, 2, 3}), 302L)));
        assertThatThrownBy(() -> fixture.service().readArtifactContent(context(), 301L, 801L))
                .isInstanceOf(IllegalArgumentException.class);
        org.mockito.Mockito.verifyNoInteractions(fixture.files());
    }

    @ParameterizedTest
    @EnumSource(value = FileParseArtifactRole.class, names = {"OCR_RAW", "EVIDENCE", "AI_RAW", "EXTRACTED_JSON"})
    void protectedArtifactBodyDoesNotExpandDiagnosticProofRoles(FileParseArtifactRole role) {
        var fixture = contentFixture(role, "application/json", 3L, Sha256Digests.bytes(new byte[]{1, 2, 3}));
        assertThatThrownBy(() -> fixture.service().readArtifactContent(context(), 301L, 801L))
                .isInstanceOf(IllegalArgumentException.class);
        org.mockito.Mockito.verifyNoInteractions(fixture.files());
    }

    @Test
    void protectedArtifactBodyReadsOnlyPdfLayoutEvidenceFromItsSystemProducer() {
        String digest = Sha256Digests.bytes(new byte[]{1, 2, 3});
        var fixture = contentFixture(FileParseArtifactRole.EVIDENCE, "application/json", 3L, digest);
        var summary = Map.<String, Object>of("schema", "pdf-native-layout-v1", "sourceArtifactId", "91", "pdfArtifactId", "90");
        var foreignProducer = new FileParseArtifact(801L, 7L, 1L, 301L, 90L, 710L, FileParseArtifactRole.EVIDENCE,
                "PAGE-1", "application/json", 3L, digest, 0, "1", null, null, false, true, summary,
                "SYSTEM", null, "stage:other", NOW);
        when(fixture.artifacts().findByRequestId(7L, 1L, 301L)).thenReturn(List.of(foreignProducer));
        assertThatThrownBy(() -> fixture.service().readArtifactContent(context(), 301L, 801L))
                .hasMessage("file parse artifact content is not readable");
        org.mockito.Mockito.verifyNoInteractions(fixture.files());

        var pdfLayout = new FileParseArtifact(801L, 7L, 1L, 301L, 90L, 710L, FileParseArtifactRole.EVIDENCE,
                "PAGE-1", "application/json", 3L, digest, 0, "1", null, null, false, true, summary,
                "SYSTEM", null, "file-parse-stage:pdf-layout:710", NOW);
        when(fixture.artifacts().findByRequestId(7L, 1L, 301L)).thenReturn(List.of(pdfLayout));
        assertThat(fixture.service().readArtifactContent(context(), 301L, 801L).bytes()).containsExactly((byte) 1, (byte) 2, (byte) 3);
        verify(fixture.handler(), org.mockito.Mockito.times(2)).requireAccess(any(),
                eq(new FileParseBusinessReference("ORDER", "INV-1")), eq(FileParseBusinessAction.READ_SENSITIVE));
        var command = ArgumentCaptor.forClass(ReadReferencedInternalFileCommand.class);
        verify(fixture.files()).readReferencedInternalFile(command.capture(), eq(20 * 1024 * 1024));
        assertThat(command.getValue().expectedBinding())
                .isEqualTo(new ExpectedFileBinding("FILE_PARSE_REQUEST", "301", "EVIDENCE"));
        assertThat(command.getValue().allowedContentTypes()).containsExactly("application/json");
    }

    @ParameterizedTest
    @CsvSource({"text/html,3,valid", "image/svg+xml,3,valid", "image/png,20971521,valid", "image/png,3,invalid"})
    void protectedArtifactBodyRejectsUnsafeOrUnboundedArtifactMetadata(String mime, long size, String digest) {
        var fixture = contentFixture(FileParseArtifactRole.INPUT, mime, size,
                digest.equals("valid") ? Sha256Digests.bytes(new byte[]{1, 2, 3}) : digest);
        assertThatThrownBy(() -> fixture.service().readArtifactContent(context(), 301L, 801L))
                .isInstanceOf(IllegalArgumentException.class);
        org.mockito.Mockito.verifyNoInteractions(fixture.files());
    }

    @ParameterizedTest
    @CsvSource({"other,image/png,3,valid", "PAGE-1,image/jpeg,3,valid", "PAGE-1,image/png,4,valid", "PAGE-1,image/png,3,other"})
    void protectedArtifactBodyRejectsFileMetadataThatDiffersBeforeStorageRead(String code, String mime, long size, String digest) {
        var fixture = contentFixture(FileParseArtifactRole.PREPROCESS_PAGE, "image/png", 3L,
                Sha256Digests.bytes(new byte[]{1, 2, 3}));
        when(fixture.files().describeReferencedInternalFile(any())).thenReturn(new InternalFileDescriptor(
                code, "page.png", mime, size, digest.equals("valid") ? Sha256Digests.bytes(new byte[]{1, 2, 3}) : "b".repeat(64)));
        assertThatThrownBy(() -> fixture.service().readArtifactContent(context(), 301L, 801L))
                .isInstanceOf(IllegalStateException.class);
        verify(fixture.files(), never()).readReferencedInternalFile(any(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void protectedArtifactBodyReadsThroughRealFileBindingAndBoundedStream() {
        String digest = Sha256Digests.bytes(new byte[]{1, 2, 3});
        var fixture = contentFixture(FileParseArtifactRole.PREPROCESS_PAGE, "image/png", 3L, digest);
        var repository = mock(FileRepository.class);
        var storage = mock(ObjectStoragePort.class);
        var asset = new FileAsset(101L, 7L, "PAGE-1", "private-original.png", "image/png", "png", 3L, digest,
                "TEST", "bucket", "object", null, FileUploadMode.DIRECT, null, null, "upload", FileAssetStatus.AVAILABLE,
                FileSensitivityLevel.INTERNAL, FileActorType.SYS_USER, 501L, NOW, NOW, null, 0L);
        when(repository.findAssetByCode(7L, "PAGE-1")).thenReturn(Optional.of(asset));
        var files = new FileApplicationService(repository, storage, () -> 1L, () -> "unused",
                Clock.fixed(NOW, ZoneOffset.UTC), new FileProperties(), List.of());
        var service = new FileParseQueryApplicationService(fixture.requests(), profileRepository(), mock(FileParseResultRepository.class),
                mock(FileParseStageReceiptRepository.class), mock(FileParseCandidateItemRepository.class), fixture.artifacts(),
                mock(FileParseGroupRepository.class), mock(FileParseIssueRepository.class), mock(FileParseCheckpointRepository.class),
                mock(AsyncJobRepository.class), new FileParseBusinessHandlerRegistry(List.of(fixture.handler())),
                Clock.fixed(NOW, ZoneOffset.UTC), files);

        // A file bound to the business record cannot substitute for the derived artifact's actual request binding.
        when(repository.findBindingsByFileId(7L, 1L, 101L)).thenReturn(List.of(new FileBinding(
                102L, 7L, 1L, 101L, "ORDER", "INV-1", "PREPROCESS_PAGE", FileVisibility.INTERNAL, 0,
                FileActorType.SYS_USER, 501L, NOW, null, null, null, null, null)));
        assertThatThrownBy(() -> service.readArtifactContent(context(), 301L, 801L))
                .isInstanceOf(FileAccessDeniedException.class);
        org.mockito.Mockito.verifyNoInteractions(storage);

        when(repository.findBindingsByFileId(7L, 1L, 101L)).thenReturn(List.of(new FileBinding(
                103L, 7L, 1L, 101L, "FILE_PARSE_REQUEST", "301", "PREPROCESS_PAGE", FileVisibility.INTERNAL, 0,
                FileActorType.SYS_USER, 501L, NOW, null, null, null, null, null)));
        when(storage.openObjectBounded("object", 3)).thenReturn(new java.io.ByteArrayInputStream(new byte[]{1, 2, 3}));
        assertThat(service.readArtifactContent(context(), 301L, 801L).bytes()).containsExactly((byte) 1, (byte) 2, (byte) 3);
        verify(storage).openObjectBounded("object", 3);
        verify(storage, never()).getObject(any());
    }

    @Test
    void protectedArtifactBodyRejectsChangedBytesDespiteUnchangedMetadata() {
        var fixture = contentFixture(FileParseArtifactRole.PREPROCESS_PAGE, "image/png", 3L,
                Sha256Digests.bytes(new byte[]{1, 2, 3}));
        when(fixture.files().readReferencedInternalFile(any(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new InternalFileContent("PAGE-1", "page.png", "image/png", 3L,
                        Sha256Digests.bytes(new byte[]{1, 2, 3}), new byte[]{1, 2, 4}));
        assertThatThrownBy(() -> fixture.service().readArtifactContent(context(), 301L, 801L))
                .isInstanceOf(IllegalStateException.class);
    }

    private static ContentFixture contentFixture(FileParseArtifactRole role, String mime, long size, String digest) {
        var requests = mock(FileParseRequestRepository.class);
        when(requests.findSnapshotById(7L, 1L, 301L)).thenReturn(Optional.of(request(FileParseRequestStatus.ACCEPTED)));
        var artifacts = mock(FileParseArtifactRepository.class);
        when(artifacts.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(contentArtifact(role, mime, size, digest, 301L)));
        var files = mock(FileApplicationService.class);
        when(files.describeReferencedInternalFile(any())).thenReturn(new InternalFileDescriptor("PAGE-1", "unsafe-original-name", mime, size, digest));
        when(files.readReferencedInternalFile(any(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new InternalFileContent("PAGE-1", "unsafe-original-name", mime, size, digest, new byte[]{1, 2, 3}));
        var handler = handler();
        var service = new FileParseQueryApplicationService(requests, profileRepository(), mock(FileParseResultRepository.class),
                mock(FileParseStageReceiptRepository.class), mock(FileParseCandidateItemRepository.class), artifacts,
                mock(FileParseGroupRepository.class), mock(FileParseIssueRepository.class), mock(FileParseCheckpointRepository.class),
                mock(AsyncJobRepository.class), new FileParseBusinessHandlerRegistry(List.of(handler)), Clock.fixed(NOW, ZoneOffset.UTC), files);
        return new ContentFixture(service, requests, artifacts, files, handler);
    }

    private static FileParseArtifact contentArtifact(FileParseArtifactRole role, String mime, long size, String digest, Long requestId) {
        var original = artifact();
        return new FileParseArtifact(801L, 7L, 1L, requestId, original.inputItemId(), original.stageReceiptId(), role,
                "PAGE-1", mime, size, digest, 0, "1", 1200, 1600, true, true, Map.of(), "SYSTEM", null, "stage:preprocess", NOW);
    }

    private record ContentFixture(FileParseQueryApplicationService service, FileParseRequestRepository requests,
            FileParseArtifactRepository artifacts, FileApplicationService files, FileParseBusinessHandler handler) { }

    private static FileParseQueryApplicationService queryService(
            FileParseRequestRepository requestRepository,
            FileParseProfileRepository profileRepository,
            FileParseResultRepository resultRepository,
            FileParseStageReceiptRepository receiptRepository,
            AsyncJobRepository asyncJobRepository,
            FileParseBusinessHandler handler
    ) {
        return queryService(
                requestRepository,
                profileRepository,
                resultRepository,
                receiptRepository,
                mock(FileParseCandidateItemRepository.class),
                asyncJobRepository,
                handler
        );
    }

    private static FileParseQueryApplicationService queryServiceWithInputs(
            FileParseRequestRepository requestRepository,
            FileParseResultRepository resultRepository,
            AsyncJobRepository asyncJobRepository,
            FileParseBusinessHandler handler,
            FileParseInputItemRepository inputItemRepository
    ) {
        return new FileParseQueryApplicationService(
                requestRepository,
                profileRepository(),
                resultRepository,
                mock(FileParseStageReceiptRepository.class),
                mock(FileParseCandidateItemRepository.class),
                mock(FileParseArtifactRepository.class),
                mock(FileParseGroupRepository.class),
                mock(FileParseIssueRepository.class),
                mock(FileParseCheckpointRepository.class),
                asyncJobRepository,
                new FileParseBusinessHandlerRegistry(List.of(handler)),
                Clock.fixed(NOW, ZoneOffset.UTC),
                null,
                inputItemRepository
        );
    }

    private static FileParseQueryApplicationService queryService(
            FileParseRequestRepository requestRepository,
            FileParseProfileRepository profileRepository,
            FileParseResultRepository resultRepository,
            FileParseStageReceiptRepository receiptRepository,
            FileParseCandidateItemRepository candidateItemRepository,
            AsyncJobRepository asyncJobRepository,
            FileParseBusinessHandler handler
    ) {
        return new FileParseQueryApplicationService(
                requestRepository,
                profileRepository,
                resultRepository,
                receiptRepository,
                candidateItemRepository,
                asyncJobRepository,
                new FileParseBusinessHandlerRegistry(List.of(handler))
        ).withRecoveryEligibility(new FileParseRecoveryEligibility(request -> true));
    }

    private static FileParseBusinessHandler handler() {
        FileParseBusinessHandler handler = mock(FileParseBusinessHandler.class);
        when(handler.handlerCode()).thenReturn("invoice-handler");
        return handler;
    }

    private static FileParseProfileRepository profileRepository() {
        FileParseProfileRepository repository = mock(FileParseProfileRepository.class);
        when(repository.findProfile(1L, "invoice")).thenReturn(Optional.of(new FileParseProfile(
                101L,
                1L,
                "invoice",
                "Invoice",
                "invoice-handler",
                201L,
                FileParseProfile.Status.ACTIVE
        )));
        return repository;
    }

    private static FileParseRequestSnapshot request(FileParseRequestStatus status) {
        return request(status, null);
    }

    private static FileParseRequestSnapshot request(FileParseRequestStatus status, Long activeCheckpointId) {
        return request(status, activeCheckpointId, 301L);
    }

    private static FileParseRequestSnapshot request(
            FileParseRequestStatus status,
            Long activeCheckpointId,
            Long requestId
    ) {
        return new FileParseRequestSnapshot(
                requestId,
                7L,
                1L,
                101L,
                201L,
                "invoice",
                "invoice-handler",
                "F001",
                DIGEST,
                "ORDER",
                "INV-1",
                requestId.equals(301L) ? 401L : 10_000L + requestId,
                "idem-" + requestId,
                FileParseSubmissionMode.SINGLE_FILE,
                null,
                1, 1, 1, 0, 0, 1,
                status,
                "SYS_USER",
                501L,
                NOW,
                status == FileParseRequestStatus.CANDIDATE_READY ? NOW : null,
                status.isTerminal() ? NOW : null,
                activeCheckpointId,
                2L
        );
    }

    private static FileParseCheckpoint checkpoint(Map<String, Object> safeSummary) {
        return checkpoint(FileParseCheckpointState.OPEN, safeSummary);
    }

    private static FileParseInputItem inputItem(String fileCode, String originalFilename, int itemOrder) {
        return new FileParseInputItem(
                1101L + itemOrder,
                7L,
                1L,
                301L,
                null,
                FileParseInputSourceKind.BOUND_FILE,
                fileCode,
                "client-" + itemOrder,
                originalFilename,
                "application/pdf",
                1200L,
                DIGEST,
                null,
                itemOrder,
                FileParseInputItemState.PENDING,
                Map.of(),
                "SYS_USER",
                501L,
                NOW
        );
    }

    private static FileParseCheckpoint checkpoint(FileParseCheckpointState state, Map<String, Object> safeSummary) {
        return new FileParseCheckpoint(
                701L,
                7L,
                1L,
                301L,
                401L,
                FileParseStageCode.PREPROCESS,
                2,
                1,
                FileParseCheckpointType.GROUP_CONFIRMATION,
                state,
                OBJECT_MAPPER.createObjectNode(),
                safeSummary,
                1L,
                NOW.plus(Duration.ofMinutes(10)),
                "SYSTEM",
                null,
                "stage:preprocess",
                NOW,
                state == FileParseCheckpointState.OPEN ? null : "SYS_USER",
                state == FileParseCheckpointState.OPEN ? null : 501L,
                state == FileParseCheckpointState.OPEN ? null : "checkpoint-confirm",
                state == FileParseCheckpointState.OPEN ? null : NOW.plus(Duration.ofMinutes(1))
        );
    }

    private static FileParseCandidateItem candidateItem(
            Long candidateItemId,
            FileParseCandidateItemState state,
            Map<String, Object> safeSummary
    ) {
        return candidateItem(candidateItemId, state, safeSummary, 201L);
    }

    private static FileParseCandidateItem candidateItem(Long candidateItemId, FileParseCandidateItemState state,
            Map<String, Object> safeSummary, Long profileVersionId) {
        return new FileParseCandidateItem(
                candidateItemId,
                7L,
                1L,
                301L,
                profileVersionId,
                null,
                601L,
                "item-" + candidateItemId,
                "v1",
                OBJECT_MAPPER.valueToTree(Map.of("invoiceNo", "INV-001", "amount", 100)),
                CANDIDATE_DIGEST,
                96,
                1,
                0,
                state,
                safeSummary,
                4L,
                "SYSTEM",
                null,
                "stage:build-candidate",
                NOW,
                "SYSTEM",
                null,
                "stage:build-candidate",
                NOW,
                null
        );
    }

    private static FileParseArtifact artifact() {
        return new FileParseArtifact(
                801L,
                7L,
                1L,
                301L,
                501L,
                601L,
                FileParseArtifactRole.PREPROCESS_PAGE,
                "PAGE-1",
                "image/png",
                1200L,
                DIGEST,
                0,
                "1",
                1200,
                1600,
                true,
                true,
                Map.of(
                        "pageIndex", 0,
                        "signedUrl", "https://signed.internal/page.png",
                        "providerRawBody", "secret-value"
                ),
                "SYSTEM",
                null,
                "stage:preprocess",
                NOW
        );
    }

    private static FileParseGroup group() {
        return new FileParseGroup(
                601L,
                7L,
                1L,
                301L,
                "group-1",
                "document",
                0,
                FileParseGroupState.CONFIRMED,
                BigDecimal.ONE,
                Map.of("pageCount", 1, "candidatePayload", "secret-value"),
                0L,
                "SYSTEM",
                null,
                "stage:group",
                NOW,
                "SYSTEM",
                null,
                "stage:group",
                NOW
        );
    }

    private static FileParseIssue issue() {
        return new FileParseIssue(
                901L,
                7L,
                1L,
                301L,
                601L,
                601L,
                null,
                801L,
                "FILE_PARSE_LOW_CONFIDENCE",
                FileParseIssueSeverity.WARNING,
                false,
                false,
                "low confidence",
                "private-detail-ref",
                "SYSTEM",
                null,
                "stage:extract",
                NOW
        );
    }

    private static FileParseStageReceiptSnapshot receipt() {
        return new FileParseStageReceiptSnapshot(
                601L,
                7L,
                1L,
                301L,
                401L,
                FileParseStageCode.EXTRACT,
                2,
                "builtin.document-multimodal-ai-extract-v1",
                "1",
                1,
                1,
                "stage-idem",
                FileParseExecutionTarget.IN_PROCESS,
                null,
                FileParseStageReceiptStatus.SUCCEEDED,
                DIGEST,
                "sha256:" + DIGEST,
                Map.of(),
                Map.of("createdArtifactIds", List.of("801")),
                Map.of("durationMs", 30, "providerRawBody", "secret-value", "prompt", "unsafe"),
                null,
                false,
                null,
                NOW,
                NOW,
                NOW,
                0L
        , 0L, null, null, null, Map.of(), null);
    }

    private static FileParseResultSnapshot storedResult(Map<String, Object> candidate) {
        return storedResult(candidate, Map.of("qualityScore", 96));
    }

    private static FileParseResultSnapshot storedResult(
            Map<String, Object> candidate,
            Map<String, Object> safeSummary
    ) {
        JsonNode candidateNode = OBJECT_MAPPER.valueToTree(candidate);
        return new FileParseResultSnapshot(
                701L,
                7L,
                1L,
                301L,
                201L,
                "v1",
                CANDIDATE_DIGEST,
                96,
                2,
                0,
                0,
                safeSummary,
                NOW
        );
    }

    private static AsyncJob job(AsyncJobStatus status) {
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
                NOW.plus(Duration.ofMinutes(15)),
                "trace-1",
                NOW,
                List.of(),
                status,
                0,
                0,
                "",
                Map.of(),
                null,
                NOW,
                null,
                status == AsyncJobStatus.FAILED ? NOW : null,
                NOW,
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
}
