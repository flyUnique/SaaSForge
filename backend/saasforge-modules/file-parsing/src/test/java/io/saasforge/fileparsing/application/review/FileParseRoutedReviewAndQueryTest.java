package io.saasforge.fileparsing.application.review;

import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.adapter.crypto.Sha256FileParseCandidateDigest;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspaceLoader;
import io.saasforge.fileparsing.application.flow.FileParseGroupProfileService;
import io.saasforge.fileparsing.application.query.FileParseQueryApplicationService;
import io.saasforge.fileparsing.application.query.FileParseRequestPageQuery;
import io.saasforge.fileparsing.application.query.FileParseRequestStatusQuery;
import io.saasforge.fileparsing.core.business.BusinessAdoptionResult;
import io.saasforge.fileparsing.core.business.BusinessValidationResult;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadScope;
import io.saasforge.fileparsing.core.business.FileParseReviewedCandidate;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.flow.FileParseUnitProfileBinding;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.core.workspace.FileParseInputItemState;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseCandidateDigestContext;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseCompletionPublisher;
import io.saasforge.fileparsing.port.FileParseDocumentProfilePort;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParseIssueRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseResultRepository;
import io.saasforge.fileparsing.port.FileParseResultSnapshot;
import io.saasforge.fileparsing.port.FileParseReviewRepository;
import io.saasforge.fileparsing.port.FileParseReviewSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.CALLS_REAL_METHODS;

class FileParseRoutedReviewAndQueryTest {
    private static final Instant NOW = Instant.parse("2026-10-23T01:00:00Z");
    private static final ObjectMapper JSON = new JsonMapper();
    private static final String HASH = "a".repeat(64);
    private static final FileParseExecutionScope SCOPE = new FileParseExecutionScope(7L, 1L, 301L);
    private static final Sha256FileParseCandidateDigest DIGEST = new Sha256FileParseCandidateDigest();

    @Test
    void acceptsEachTargetsSchemaAndQualityWithRealGroupLineageAndPublishesAdoptionOnce() {
        Fixture f = new Fixture();
        var command = f.command();
        assertThat(f.first.get().resultId()).isNull();
        FileParseReviewSnapshot review = f.review().acceptItem(command);
        assertThat(review.profileVersionId()).isEqualTo(202L);
        assertThat(review.reviewedCandidateDigest()).isEqualTo(f.first.get().candidateDigest());
        ArgumentCaptor<FileParseReviewedCandidate> adopted = ArgumentCaptor.forClass(FileParseReviewedCandidate.class);
        verify(f.firstHandler).adopt(any(), any(), adopted.capture());
        assertThat(adopted.getValue().identity().profileVersionId()).isEqualTo(202L);
        assertThat(adopted.getValue().identity().inputReferences()).extracting(ref -> ref.fileCode())
                .containsExactly("file-a");
        assertThat(adopted.getValue().identity().artifactReferences()).extracting(ref -> ref.fileCode())
                .containsExactly("page-a");
        assertThat(adopted.getValue().identity().artifactReferences().getFirst().groupPageNumber()).isEqualTo(1);
        verify(f.rootHandler, never()).adopt(any(), any(), any());
        ArgumentCaptor<FileParseCompletionFact> completion = ArgumentCaptor.forClass(FileParseCompletionFact.class);
        verify(f.completion).publish(completion.capture());
        assertThat(completion.getValue().kind()).isEqualTo(FileParseCompletionFact.Kind.ADOPTED);
        assertThat(completion.getValue().reviewId()).isEqualTo(review.reviewId());
        assertThat(completion.getValue().candidateItemId()).isEqualTo(901L);
        assertThat(completion.getValue().resultId()).isEqualTo(701L);
        assertThat(f.review().acceptItem(command)).isEqualTo(review);
        verify(f.completion, times(1)).publish(any());
        verify(f.firstHandler, times(1)).adopt(any(), any(), any());
    }

    @Test
    void adoptionUsesTheScopedAggregateResultInsteadOfAnOptionalCandidateResultReference() {
        Fixture f = new Fixture();
        f.first.set(candidate(901L, 202L, 601L, "a", FileParseCandidateItemState.READY, 4, 999L));
        f.review().acceptItem(f.command());
        ArgumentCaptor<FileParseCompletionFact> completion = ArgumentCaptor.forClass(FileParseCompletionFact.class);
        verify(f.completion).publish(completion.capture());
        assertThat(completion.getValue().resultId()).isEqualTo(701L);
        verify(f.results).findByRequestId(7L, 1L, 301L);
    }

    @Test
    void missingAggregateResultRejectsBeforeAdoptionOrReviewWrites() {
        Fixture f = new Fixture();
        when(f.results.findByRequestId(7L, 1L, 301L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> f.review().acceptItem(f.command()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("result");
        verify(f.firstHandler, never()).adopt(any(), any(), any());
        verify(f.reviews, never()).save(any());
        verifyNoInteractions(f.completion);
    }

    @Test
    void aggregateResultMustMatchTenantAppRequestAndRootProfileBeforeAdoption() {
        for (FileParseResultSnapshot invalid : List.of(result(8L, 1L, 301L, 201L),
                result(7L, 2L, 301L, 201L), result(7L, 1L, 302L, 201L), result(7L, 1L, 301L, 202L))) {
            Fixture f = new Fixture();
            when(f.results.findByRequestId(7L, 1L, 301L)).thenReturn(Optional.of(invalid));
            assertThatThrownBy(() -> f.review().acceptItem(f.command()))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("result");
            verify(f.firstHandler, never()).adopt(any(), any(), any());
            verify(f.reviews, never()).save(any());
            verifyNoInteractions(f.completion);
        }
    }

    @Test
    void acceptsADifferentTargetsOwnSchemaWithoutCallingTheFirstOrRootHandler() {
        Fixture f = new Fixture();
        f.first.set(candidate(901L, 203L, 601L, "b", FileParseCandidateItemState.READY, 4));
        when(f.profiles.resolve(SCOPE, 601L, 201L)).thenReturn(profile(203L, 1L, "target-b", "b", 80));
        var review = f.review().acceptItem(new AcceptFileParseCandidateItemCommand(
                context(), 301L, 901L, 4, f.first.get().candidateDigest(), JSON.valueToTree(Map.of("b", "value"))));
        assertThat(review.profileVersionId()).isEqualTo(203L);
        verify(f.secondHandler).adopt(any(), any(), any());
        verify(f.firstHandler, never()).adopt(any(), any(), any());
        verify(f.rootHandler, never()).adopt(any(), any(), any());
    }

    @Test
    void replayAndRejectRecheckCurrentTargetReviewAuthorization() {
        Fixture f = new Fixture();
        var service = f.review();
        var command = f.command();
        service.acceptItem(command);
        doThrow(new SecurityException("target review revoked")).when(f.firstHandler)
                .requireAccess(any(), any(), eq(FileParseBusinessAction.REVIEW));
        assertThatThrownBy(() -> service.acceptItem(command)).hasMessage("target review revoked");
        assertThatThrownBy(() -> service.rejectItem(new RejectFileParseCandidateItemCommand(
                context(), 301L, 901L, 4, command.candidateDigest(), "BAD", "bad")))
                .hasMessage("target review revoked");
        verify(f.completion, times(1)).publish(any());
    }

    @Test
    void rejectsCrossAppProfileAndWrongFrozenCandidateBindingBeforeAnyAdoption() {
        Fixture f = new Fixture();
        when(f.profiles.resolve(SCOPE, 601L, 201L)).thenReturn(profile(202L, 2L, "target-a", "a", 70));
        assertThatThrownBy(() -> f.review().acceptItem(f.command())).hasMessageContaining("App binding");
        assertThatThrownBy(() -> f.query().get(context(), 301L)).hasMessageContaining("request App");
        verify(f.firstHandler, never()).adopt(any(), any(), any());
        verifyNoInteractions(f.completion);
        when(f.profiles.resolve(SCOPE, 601L, 201L)).thenReturn(profile(203L, 1L, "target-b", "b", 70));
        assertThatThrownBy(() -> f.review().acceptItem(f.command())).hasMessageContaining("binding");
    }

    @Test
    void allContentAndStatusQueriesRejectTheEntireRequestWhenAnyTargetActionIsRevoked() {
        Fixture f = new Fixture();
        doThrow(new SecurityException("target-b read revoked")).when(f.secondHandler)
                .requireAccess(any(), any(), eq(FileParseBusinessAction.READ));
        var service = f.query();
        assertThatThrownBy(() -> service.get(context(), 301L)).hasMessage("target-b read revoked");
        assertThatThrownBy(() -> service.listCandidateItems(context(), 301L)).hasMessage("target-b read revoked");
        assertThatThrownBy(() -> service.createArtifactPreviewUrl(context(), 301L, 801L)).hasMessage("target-b read revoked");
        assertThatThrownBy(() -> service.statuses(new FileParseRequestStatusQuery(context(), "root", null, List.of(301L))))
                .hasMessage("target-b read revoked");
        assertThatThrownBy(() -> service.page(new FileParseRequestPageQuery(context(), "root", null, 1, 20)))
                .hasMessage("target-b read revoked");
        verifyNoInteractions(f.results);
    }

    @Test
    void targetSensitiveRevocationBlocksAnotherGroupsCandidateAndRawNativeSource() {
        Fixture f = new Fixture();
        doThrow(new SecurityException("target-b sensitive revoked")).when(f.secondHandler)
                .requireAccess(any(), any(), eq(FileParseBusinessAction.READ_SENSITIVE));
        assertThatThrownBy(() -> f.query().getCandidateItem(context(), 301L, 901L))
                .hasMessage("target-b sensitive revoked");
        assertThatThrownBy(() -> f.query().authorizeNativeText(context(), 301L, 801L))
                .hasMessage("target-b sensitive revoked");
        verifyNoInteractions(f.results);
    }

    @Test
    void twoHundredGroupsAndCandidatesUseOneProjectionAndReloadAuthorizationOnTheNextQuery() {
        Fixture f = new Fixture();
        var unitRepository = mock(FileParseExecutionUnitRepository.class);
        var groupRows = java.util.stream.IntStream.range(0, 200).mapToObj(index -> group(601L + index, index)).toList();
        var candidateRows = java.util.stream.IntStream.range(0, 200).mapToObj(index -> candidate(9000L + index,
                index % 2 == 0 ? 202L : 203L, 601L + index, index % 2 == 0 ? "a" : "b",
                FileParseCandidateItemState.READY, 4)).toList();
        var snapshots = java.util.stream.IntStream.range(0, 200).mapToObj(index -> {
            var plan = new FileParseUnitPlan("unit-" + index, 601L + index, List.of(801L),
                    index % 2 == 0 ? 202L : 203L, index % 2 == 0 ? "target-a" : "target-b",
                    "native", "1", Map.of(), "digest-" + index, null, FileParseUnitKind.ROOT, null);
            return new FileParseUnitSnapshot(10000L + index, SCOPE, plan, FileParseUnitSnapshot.State.PENDING,
                    1, 0, null, null, null, List.of(), null, false);
        }).toList();
        when(f.groups.findByRequestId(7L, 1L, 301L)).thenReturn(groupRows);
        when(f.candidates.findByRequestId(7L, 1L, 301L)).thenReturn(candidateRows);
        when(unitRepository.findByRequest(SCOPE)).thenReturn(snapshots);
        when(unitRepository.findProfileBindings(SCOPE)).thenReturn(snapshots.stream().map(unit ->
                new FileParseUnitProfileBinding(SCOPE, unit.plan().groupId(), unit.plan().profileVersionId(),
                        unit.plan().businessHandlerCode())).toList());
        when(f.profileRepository.findVersionById(1L, 202L)).thenReturn(Optional.of(profile(202L, 1L, "target-a", "a", 70)));
        when(f.profileRepository.findVersionById(1L, 203L)).thenReturn(Optional.of(profile(203L, 1L, "target-b", "b", 70)));
        var service = f.query(new FileParseGroupProfileService(f.profileRepository, unitRepository));
        assertThat(service.listCandidateItems(context(), 301L)).hasSize(200);
        verify(unitRepository, times(1)).findProfileBindings(SCOPE);
        verify(unitRepository, never()).findByRequest(SCOPE);
        verify(f.profileRepository, times(1)).findVersionById(1L, 202L);
        verify(f.profileRepository, times(1)).findVersionById(1L, 203L);
        verify(f.firstHandler, times(1)).requireAccess(any(), any(), eq(FileParseBusinessAction.READ));
        verify(f.secondHandler, times(1)).requireAccess(any(), any(), eq(FileParseBusinessAction.READ));
        doThrow(new SecurityException("target-b current access revoked")).when(f.secondHandler)
                .requireAccess(any(), any(), eq(FileParseBusinessAction.READ));
        assertThatThrownBy(() -> service.listCandidateItems(context(), 301L))
                .hasMessage("target-b current access revoked");
        verify(unitRepository, times(2)).findProfileBindings(SCOPE);
        verify(f.profileRepository, times(2)).findVersionById(1L, 202L);
        verify(f.profileRepository, times(2)).findVersionById(1L, 203L);
    }

    @Test
    void candidateListUsesOnlyAuthorizationFactsAndReadsCandidatesOnce() {
        Fixture f = new Fixture();
        assertThat(f.query().listCandidateItems(context(), 301L)).hasSize(2);
        verify(f.requests, times(1)).findSnapshotById(7L, 1L, 301L);
        verify(f.candidates, times(1)).findByRequestId(7L, 1L, 301L);
        verify(f.groups, times(1)).findByRequestId(7L, 1L, 301L);
        verify(f.groups, never()).findItemsByRequestId(any(), any(), any());
        verifyNoInteractions(f.inputs, f.artifacts, f.issues, f.checkpoints, f.results);
    }

    @Test
    void listAuthorizationDoesNotLoadGroupsAndCandidatesOncePerRow() {
        Fixture f = new Fixture();
        when(f.requests.pageByScope(eq(7L), eq(1L), eq("root"), eq(null), any(), eq(0), eq(20)))
                .thenReturn(List.of(request(), request(302L, "biz-2")));
        when(f.inputs.findByRequestIds(7L, 1L, List.of(301L, 302L)))
                .thenReturn(List.of(input(501L, 301L, "file-a", 0), input(503L, 302L, "file-a", 0)));
        assertThat(f.query().page(new FileParseRequestPageQuery(context(), "root", null, 1, 20)).items())
                .extracting(item -> item.requestId()).containsExactly(301L, 302L);
        verify(f.firstHandler).requireAccess(any(), any(), eq(FileParseBusinessAction.READ));
        verify(f.secondHandler).requireAccess(any(), any(), eq(FileParseBusinessAction.READ));
        verify(f.groups, never()).findByRequestId(any(), any(), any());
        verify(f.candidates, never()).findByRequestId(any(), any(), any());
        verify(f.groups).findByRequestIds(7L, 1L, List.of(301L, 302L));
        verify(f.candidates).findByRequestIds(7L, 1L, List.of(301L, 302L));
        verify(f.rootHandler, times(2)).requireAccess(any(), any(), eq(FileParseBusinessAction.READ));
    }

    @Test
    void anEmptyPageKeepsItsCountWithoutReadingAnyAuthorizationOrViewCollections() {
        Fixture f = new Fixture();
        when(f.requests.countByScope(eq(7L), eq(1L), eq("root"), eq(null), any())).thenReturn(27L);
        when(f.requests.pageByScope(eq(7L), eq(1L), eq("root"), eq(null), any(), eq(0), eq(20)))
                .thenReturn(List.of());
        var result = f.query().page(new FileParseRequestPageQuery(context(), "root", null, 1, 20));
        assertThat(result.items()).isEmpty();
        assertThat(result.total()).isEqualTo(27);
        verifyNoInteractions(f.groups, f.candidates, f.inputs, f.artifacts, f.results, f.issues, f.checkpoints);
    }

    @Test
    void aSourceDenialStopsThePageBeforeBatchAuthorizationReads() {
        Fixture f = new Fixture();
        doThrow(new SecurityException("source revoked")).when(f.rootHandler).requireAccess(any(), any(), any());
        assertThatThrownBy(() -> f.query().page(new FileParseRequestPageQuery(context(), "root", null, 1, 20)))
                .hasMessage("source revoked");
        verifyNoInteractions(f.groups, f.candidates, f.inputs, f.artifacts, f.results);
    }

    @Test
    void foreignAppTenantOrRequestRowsInEitherBatchFailClosed() {
        for (int dimension = 0; dimension < 3; dimension++) {
            Fixture f = new Fixture();
            var badGroup = mock(FileParseGroup.class);
            when(badGroup.tenantId()).thenReturn(dimension == 0 ? 8L : 7L);
            when(badGroup.sourceAppId()).thenReturn(dimension == 1 ? 2L : 1L);
            when(badGroup.requestId()).thenReturn(dimension == 2 ? 999L : 301L);
            when(f.groups.findByRequestIds(eq(7L), eq(1L), any())).thenReturn(List.of(badGroup));
            assertThatThrownBy(() -> f.query().page(new FileParseRequestPageQuery(context(), "root", null, 1, 20)))
                    .hasMessageContaining("group scope does not match request page");
            verifyNoInteractions(f.results);

            Fixture c = new Fixture();
            var badCandidate = mock(FileParseCandidateItemRepository.ReadBinding.class);
            when(badCandidate.tenantId()).thenReturn(dimension == 0 ? 8L : 7L);
            when(badCandidate.sourceAppId()).thenReturn(dimension == 1 ? 2L : 1L);
            when(badCandidate.requestId()).thenReturn(dimension == 2 ? 999L : 301L);
            when(c.candidates.findByRequestIds(eq(7L), eq(1L), any())).thenReturn(List.of(badCandidate));
            assertThatThrownBy(() -> c.query().page(new FileParseRequestPageQuery(context(), "root", null, 1, 20)))
                    .hasMessageContaining("candidate scope does not match request page");
            verifyNoInteractions(c.results);
        }
    }

    @Test
    void aBatchedCandidateStillRequiresItsOwnFrozenGroupProfileAndCurrentTargetAccess() {
        Fixture f = new Fixture();
        when(f.candidates.findByRequestIds(eq(7L), eq(1L), any()))
                .thenReturn(List.of(FileParseCandidateItemRepository.ReadBinding.from(candidate(901L, 203L, 601L, "b", FileParseCandidateItemState.READY, 4))));
        assertThatThrownBy(() -> f.query().page(new FileParseRequestPageQuery(context(), "root", null, 1, 20)))
                .hasMessageContaining("candidate profile does not match frozen group binding");
        verifyNoInteractions(f.results);

        Fixture revoked = new Fixture();
        when(revoked.inputs.findByRequestIds(7L, 1L, List.of(301L))).thenReturn(List.of(input(501L, "file-a", 0)));
        var service = revoked.query();
        var query = new FileParseRequestPageQuery(context(), "root", null, 1, 20);
        assertThat(service.page(query).items()).hasSize(1);
        doThrow(new SecurityException("target revoked after page")).when(revoked.secondHandler)
                .requireAccess(any(), any(), eq(FileParseBusinessAction.READ));
        assertThatThrownBy(() -> service.page(query)).hasMessage("target revoked after page");
    }

    @Test
    void pageAndStatusAuthorizationDoNotReadExecutionWorkspaceCollections() {
        Fixture page = new Fixture();
        when(page.inputs.findByRequestIds(7L, 1L, List.of(301L))).thenReturn(List.of(input(501L, "file-a", 0)));
        assertThat(page.query().page(new FileParseRequestPageQuery(context(), "root", null, 1, 20)).items()).hasSize(1);
        verify(page.requests, never()).findSnapshotById(any(), any(), any());
        verify(page.inputs, never()).findByRequestId(any(), any(), any());
        verify(page.artifacts, never()).findByRequestId(any(), any(), any());
        verify(page.groups, never()).findItemsByRequestId(any(), any(), any());
        verify(page.issues, never()).findByRequestId(any(), any(), any());
        verify(page.checkpoints, never()).findOpen(any(), any(), any());
        Fixture status = new Fixture();
        assertThat(status.query().statuses(new FileParseRequestStatusQuery(context(), "root", null, List.of(301L))))
                .hasSize(1);
        verifyNoInteractions(status.inputs, status.artifacts, status.issues, status.checkpoints, status.results);
        verify(status.requests, never()).findSnapshotById(any(), any(), any());
        verify(status.groups, never()).findItemsByRequestId(any(), any(), any());
    }

    @Test
    void detailReusesCheckedGroupsWithoutReadingGroupMembershipOrRepeatingCollections() {
        Fixture f = new Fixture();
        var view = f.query().get(context(), 301L);
        assertThat(view.groups()).extracting(group -> group.groupId()).containsExactly(601L, 602L);
        assertThat(view.artifacts()).hasSize(2);
        verify(f.requests, times(1)).findSnapshotById(7L, 1L, 301L);
        verify(f.candidates, times(1)).findByRequestId(7L, 1L, 301L);
        verify(f.groups, times(1)).findByRequestId(7L, 1L, 301L);
        verify(f.inputs, times(1)).findByRequestId(7L, 1L, 301L);
        verify(f.artifacts, times(1)).findByRequestId(7L, 1L, 301L);
        verify(f.issues, times(1)).findByRequestId(7L, 1L, 301L);
        verify(f.groups, never()).findItemsByRequestId(any(), any(), any());
    }

    @Test
    void repeatedBusinessReferencesShareSuccessfulChecksOnlyWithinOneStatusOperation() {
        Fixture f = new Fixture();
        when(f.requests.findStatusSnapshots(eq(7L), eq(1L), eq("root"), eq(null), any(), any()))
                .thenReturn(List.of(request(), request()));
        var service = f.query();
        var query = new FileParseRequestStatusQuery(context(), "root", null, List.of(301L));
        assertThat(service.statuses(query)).hasSize(1);
        verify(f.rootHandler, times(1)).requireAccess(any(), any(), eq(FileParseBusinessAction.READ));
        verify(f.firstHandler, times(1)).requireAccess(any(), any(), eq(FileParseBusinessAction.READ));
        verify(f.secondHandler, times(1)).requireAccess(any(), any(), eq(FileParseBusinessAction.READ));
        doThrow(new SecurityException("target read revoked between operations")).when(f.secondHandler)
                .requireAccess(any(), any(), eq(FileParseBusinessAction.READ));
        assertThatThrownBy(() -> service.statuses(query)).hasMessage("target read revoked between operations");
    }

    @Test
    void foreignAppAndTenantRequestsStillFailBeforeReadingAuthorizationCollections() {
        for (Long app : List.of(1L, 2L)) {
            Fixture f = new Fixture();
            Long tenant = app == 1L ? 8L : 7L;
            var current = new SecurityContext(new TenantContext(tenant, "tenant", "PLATFORM", "Tenant", 1L),
                    new AppContext(app, "app", "App", 1L), Set.of(tenant),
                    new SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"), Set.of(), Set.of(),
                    List.of(), null, Set.of(), Set.of(), "trace-2", AuthenticationMethod.BEARER, 999L);
            when(f.requests.findSnapshotById(tenant, app, 301L)).thenReturn(Optional.of(request()));
            assertThatThrownBy(() -> f.query().listCandidateItems(current, 301L))
                    .hasMessageContaining("scope does not match trusted context");
            verifyNoInteractions(f.candidates, f.groups, f.inputs, f.artifacts, f.issues, f.checkpoints);
            verify(f.rootHandler, never()).requireAccess(any(), any(), any());
        }
    }

    @Test
    void sameHandlerChecksDifferentBusinessReferencesIndependently() {
        Fixture f = new Fixture();
        when(f.requests.findStatusSnapshots(eq(7L), eq(1L), eq("root"), eq(null), any(), any()))
                .thenReturn(List.of(request(), request("biz-2")));
        f.query().statuses(new FileParseRequestStatusQuery(context(), "root", null, List.of(301L)));
        verify(f.rootHandler, times(2)).requireAccess(any(), any(), eq(FileParseBusinessAction.READ));
        verify(f.firstHandler, times(2)).requireAccess(any(), any(), eq(FileParseBusinessAction.READ));
        verify(f.secondHandler, times(2)).requireAccess(any(), any(), eq(FileParseBusinessAction.READ));
    }

    @Test
    void foreignGroupAndCandidateMetadataStillFailClosed() {
        for (boolean foreignApp : List.of(false, true)) {
            Fixture group = new Fixture();
            var invalidGroup = mock(FileParseGroup.class);
            when(invalidGroup.requestId()).thenReturn(301L);
            when(invalidGroup.sourceAppId()).thenReturn(foreignApp ? 2L : 1L);
            when(invalidGroup.tenantId()).thenReturn(foreignApp ? 7L : 8L);
            when(group.groups.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(invalidGroup));
            assertThatThrownBy(() -> group.query().get(context(), 301L))
                    .hasMessageContaining("group scope does not match request");
            verifyNoInteractions(group.results);
            Fixture candidate = new Fixture();
            var invalidCandidate = mock(FileParseCandidateItem.class);
            when(invalidCandidate.requestId()).thenReturn(301L);
            when(invalidCandidate.sourceAppId()).thenReturn(foreignApp ? 2L : 1L);
            when(invalidCandidate.tenantId()).thenReturn(foreignApp ? 7L : 8L);
            when(candidate.candidates.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(invalidCandidate));
            assertThatThrownBy(() -> candidate.query().listCandidateItems(context(), 301L))
                    .hasMessageContaining("candidate scope does not match request");
        }
    }

    private static final class Fixture {
        final FileParseRequestRepository requests = mock(FileParseRequestRepository.class);
        final FileParseCandidateItemRepository candidates = mock(FileParseCandidateItemRepository.class);
        final FileParseProfileRepository profileRepository = mock(FileParseProfileRepository.class);
        final FileParseReviewRepository reviews = mock(FileParseReviewRepository.class);
        final FileParseResultRepository results = mock(FileParseResultRepository.class);
        final FileParseArtifactRepository artifacts = mock(FileParseArtifactRepository.class);
        final FileParseInputItemRepository inputs = mock(FileParseInputItemRepository.class);
        final FileParseGroupRepository groups = mock(FileParseGroupRepository.class);
        final FileParseIssueRepository issues = mock(FileParseIssueRepository.class);
        final FileParseCheckpointRepository checkpoints = mock(FileParseCheckpointRepository.class);
        final FileParseDocumentProfilePort profiles = mock(FileParseDocumentProfilePort.class, CALLS_REAL_METHODS);
        final FileParseCompletionPublisher completion = mock(FileParseCompletionPublisher.class);
        final FileParseBusinessHandler rootHandler = handler("root-handler");
        final FileParseBusinessHandler firstHandler = handler("target-a");
        final FileParseBusinessHandler secondHandler = handler("target-b");
        final AtomicReference<FileParseCandidateItem> first = new AtomicReference<>(candidate(901L, 202L, 601L, "a", FileParseCandidateItemState.READY, 4));
        final FileParseCandidateItem second = candidate(902L, 203L, 602L, "b", FileParseCandidateItemState.READY, 4);
        final AtomicReference<FileParseReviewSnapshot> savedReview = new AtomicReference<>();
        final FileParseBusinessHandlerRegistry registry = new FileParseBusinessHandlerRegistry(List.of(rootHandler, firstHandler, secondHandler));
        final FileParseStageWorkspaceLoader loader = new FileParseStageWorkspaceLoader(requests, inputs, artifacts, groups, candidates, issues, checkpoints);

        Fixture() {
            when(results.findByRequestId(7L, 1L, 301L)).thenReturn(Optional.of(result(7L, 1L, 301L, 201L)));
            when(requests.findSnapshotByIdForUpdate(7L, 1L, 301L)).thenReturn(Optional.of(request()));
            when(requests.findSnapshotById(7L, 1L, 301L)).thenReturn(Optional.of(request()));
            when(candidates.findByIdForUpdate(7L, 1L, 301L, 901L)).thenAnswer(ignored -> Optional.of(first.get()));
            when(candidates.findByRequestId(7L, 1L, 301L)).thenAnswer(ignored -> List.of(first.get(), second));
            when(candidates.countStatesByRequestId(7L, 1L, 301L)).thenAnswer(ignored ->
                    first.get().state() == FileParseCandidateItemState.ACCEPTED
                            ? new FileParseCandidateItemRepository.StateCounts(2, 1, 1, 0, 0)
                            : new FileParseCandidateItemRepository.StateCounts(2, 2, 0, 0, 0));
            when(reviews.findByCandidateItemId(7L, 1L, 301L, 901L)).thenAnswer(ignored -> Optional.ofNullable(savedReview.get()));
            org.mockito.Mockito.doAnswer(invocation -> { savedReview.set(invocation.getArgument(0)); return null; }).when(reviews).save(any());
            when(candidates.compareAndSetReviewState(eq(7L), eq(1L), eq(301L), eq(901L), eq(4L), any(),
                    eq(FileParseCandidateItemState.ACCEPTED), eq("SYS_USER"), eq(501L), eq(null), eq(NOW), any()))
                    .thenAnswer(ignored -> { first.set(candidate(901L, first.get().profileVersionId(), 601L, first.get().profileVersionId().equals(202L) ? "a" : "b", FileParseCandidateItemState.ACCEPTED, 5)); return true; });
            when(inputs.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(input(501L, "file-a", 0), input(502L, "file-b", 1)));
            when(artifacts.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(artifact(801L, 501L, "page-a"), artifact(802L, 502L, "page-b")));
            when(groups.findByRequestId(7L, 1L, 301L)).thenReturn(List.of(group(601L, 0), group(602L, 1)));
            when(groups.findByRequestIds(eq(7L), eq(1L), any())).thenReturn(List.of(group(601L, 0), group(602L, 1)));
            when(candidates.findByRequestIds(eq(7L), eq(1L), any())).thenAnswer(invocation -> List.of(
                    FileParseCandidateItemRepository.ReadBinding.from(first.get()), FileParseCandidateItemRepository.ReadBinding.from(second)));
            when(groups.findItemsByRequestId(7L, 1L, 301L)).thenReturn(List.of(
                    new FileParseGroupItem(611L, 7L, 1L, 301L, 601L, 801L, 0, FileParseGroupItemRole.PAGE, "SYSTEM", null, "job:401", NOW),
                    new FileParseGroupItem(612L, 7L, 1L, 301L, 602L, 802L, 0, FileParseGroupItemRole.PAGE, "SYSTEM", null, "job:401", NOW)));
            when(profiles.resolve(SCOPE, 601L, 201L)).thenReturn(profile(202L, 1L, "target-a", "a", 70));
            when(profiles.resolve(SCOPE, 602L, 201L)).thenReturn(profile(203L, 1L, "target-b", "b", 70));
            when(profileRepository.findVersionById(1L, 201L)).thenReturn(Optional.of(profile(201L, 1L, "root-handler", "rootField", 95)));
            when(profileRepository.findProfile(1L, "root")).thenReturn(Optional.of(new FileParseProfile(101L, 1L, "root", "Root", "root-handler", 201L, FileParseProfile.Status.ACTIVE)));
            when(rootHandler.resolveReadScope(any(), eq(FileParseBusinessAction.READ), any())).thenReturn(FileParseBusinessReadScope.all());
            when(requests.findStatusSnapshots(eq(7L), eq(1L), eq("root"), eq(null), any(), any())).thenReturn(List.of(request()));
            when(requests.pageByScope(eq(7L), eq(1L), eq("root"), eq(null), any(), eq(0), eq(20))).thenReturn(List.of(request()));
        }
        AcceptFileParseCandidateItemCommand command() {
            return new AcceptFileParseCandidateItemCommand(context(), 301L, 901L, 4, first.get().candidateDigest(), JSON.valueToTree(Map.of("a", "value")));
        }
        FileParseReviewApplicationService review() {
            return new FileParseReviewApplicationService(requests, reviews, candidates, profileRepository, registry,
                    new FileParsePayloadJsonCodec(JSON), DIGEST, () -> 1001L, Clock.fixed(NOW, ZoneOffset.UTC), JSON, profiles, loader, completion, results);
        }
        FileParseQueryApplicationService query() {
            return query(profiles);
        }
        FileParseQueryApplicationService query(FileParseDocumentProfilePort documentProfiles) {
            return new FileParseQueryApplicationService(requests, profileRepository, results, mock(FileParseStageReceiptRepository.class), candidates,
                    artifacts, groups, issues, checkpoints, mock(AsyncJobRepository.class), registry, Clock.fixed(NOW, ZoneOffset.UTC), null, inputs, documentProfiles, loader);
        }
    }

    private static FileParseBusinessHandler handler(String code) {
        var handler = mock(FileParseBusinessHandler.class);
        when(handler.handlerCode()).thenReturn(code);
        when(handler.validate(any(), any(), any())).thenReturn(BusinessValidationResult.valid());
        when(handler.adopt(any(), any(), any())).thenReturn(new BusinessAdoptionResult("RESULT", "42", null));
        return handler;
    }
    private static FileParseProfileVersion profile(Long id, Long app, String handler, String field, int minQuality) {
        return new FileParseProfileVersion(id, id - 100, app, "p-" + id, 1, handler, FileParseProfileVersion.Status.PUBLISHED,
                new FileParseProfileDefinition.InputPolicy(Set.of("application/pdf"), 1000, 20, 1000000), List.of(),
                JSON.valueToTree(Map.of("type", "object", "required", List.of(field), "properties", Map.of(field, Map.of("type", "string")), "additionalProperties", false)),
                new FileParseProfileDefinition.QualityPolicy(minQuality), new FileParseProfileDefinition.ReviewPolicy(true), new FileParseProfileDefinition.RetentionPolicy(7), HASH);
    }
    private static FileParseCandidateItem candidate(Long id, Long profile, Long group, String field, FileParseCandidateItemState state, long version) {
        return candidate(id, profile, group, field, state, version, null);
    }
    private static FileParseCandidateItem candidate(Long id, Long profile, Long group, String field,
            FileParseCandidateItemState state, long version, Long resultId) {
        var payload = JSON.valueToTree(Map.of(field, "value"));
        return new FileParseCandidateItem(id, 7L, 1L, 301L, profile, resultId, group, "item-" + id, "v1", payload,
                DIGEST.digest(new FileParseCandidateDigestContext(7L, 1L, 301L, profile, "v1"), payload), 85, 0, 0, state, Map.of(), version,
                "SYSTEM", null, "job:401", NOW, "SYSTEM", null, "job:401", NOW, null);
    }
    private static FileParseResultSnapshot result(Long tenant, Long app, Long request, Long rootProfile) {
        return new FileParseResultSnapshot(701L, tenant, app, request, rootProfile, "aggregate-v1", HASH, 85,
                2, 0, 0, Map.of(), NOW);
    }
    private static FileParseInputItem input(Long id, String file, int order) {
        return input(id, 301L, file, order);
    }
    private static FileParseInputItem input(Long id, Long requestId, String file, int order) {
        return new FileParseInputItem(id, 7L, 1L, requestId, null, FileParseInputSourceKind.BOUND_FILE, file, "client-" + id, "file.pdf", "application/pdf", 100, HASH,
                null, order, FileParseInputItemState.PENDING, Map.of(), "SYS_USER", 501L, NOW);
    }
    private static FileParseArtifact artifact(Long id, Long input, String file) {
        return new FileParseArtifact(id, 7L, 1L, 301L, input, null, FileParseArtifactRole.PREPROCESS_PAGE, file, "image/png", 100, HASH, 0, "1", 100, 100, true, false,
                Map.of(), "SYSTEM", null, "job:401", NOW);
    }
    private static FileParseGroup group(Long id, int order) {
        return new FileParseGroup(id, 7L, 1L, 301L, "g-" + id, "document", order, FileParseGroupState.DRAFT, BigDecimal.ONE, Map.of(), 1,
                "SYSTEM", null, "job:401", NOW, "SYSTEM", null, "job:401", NOW);
    }
    private static FileParseRequestSnapshot request() {
        return request("biz-1");
    }
    private static FileParseRequestSnapshot request(String bizId) {
        return request(301L, bizId);
    }
    private static FileParseRequestSnapshot request(Long id, String bizId) {
        return new FileParseRequestSnapshot(id, 7L, 1L, 101L, 201L, "root", "root-handler", "file-a", HASH, "DOCUMENT", bizId, 401L, "idem-1", FileParseSubmissionMode.SINGLE_FILE,
                null, 2, 2, 2, 0, 0, 0, FileParseRequestStatus.CANDIDATE_READY, "SYS_USER", 501L, NOW, NOW, null, null, 2);
    }
    private static SecurityContext context() {
        return new SecurityContext(new TenantContext(7L, "tenant", "PLATFORM", "Tenant", 1L), new AppContext(1L, "app", "App", 1L), Set.of(7L),
                new SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"), Set.of(), Set.of(), List.of(), null, Set.of(), Set.of(), "trace-1", AuthenticationMethod.BEARER, 999L);
    }
}
