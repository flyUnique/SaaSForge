package io.saasforge.fileparsing.application.quality;

import io.saasforge.fileparsing.adapter.crypto.Sha256FileParseCandidateDigest;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspaceLoader;
import io.saasforge.fileparsing.application.review.AcceptFileParseCandidateItemCommand;
import io.saasforge.fileparsing.application.review.FileParseReviewApplicationService;
import io.saasforge.fileparsing.core.business.BusinessAdoptionResult;
import io.saasforge.fileparsing.core.business.BusinessValidationResult;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseReviewedCandidate;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository;
import io.saasforge.fileparsing.port.FileParseCompletionPublisher;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseResultRepository;
import io.saasforge.fileparsing.port.FileParseResultSnapshot;
import io.saasforge.fileparsing.port.FileParseReviewRepository;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParseQualityReviewGuardTest {
    @Test void verifiedSourceProofAllowsAuthorizedHumanEditThroughCurrentBusinessValidation() {
        var f = new Fixture();
        var result = f.service.acceptItem(f.command());
        assertThat(result.changedFieldNames()).containsExactly("/amount");
        var adopted = ArgumentCaptor.forClass(FileParseReviewedCandidate.class);
        verify(f.handler).adopt(any(), any(), adopted.capture());
        assertThat(adopted.getValue().candidate()).containsEntry("amount", 25);
    }

    @Test void missingPersistedProofBlocksBeforeValidationAdoptionOrReviewWrite() {
        var f = new Fixture();
        f.source.payload.remove("_fileParseQualityProof"); f.source.persist();
        assertThatThrownBy(() -> f.service.acceptItem(f.command())).isInstanceOf(IllegalStateException.class).hasMessageContaining("quality proof");
        verify(f.handler, never()).validate(any(), any(), any());
        verify(f.handler, never()).adopt(any(), any(), any());
        verify(f.reviews, never()).save(any());
    }

    @Test void missingVerifierCannotBypassContentStrategyWhenRepairIsAbsent() {
        var f = new Fixture(false);
        f.source.target = f.source.contentProfile();
        when(f.source.profiles.resolve(f.source.scope, null, 31L)).thenReturn(f.source.target);
        when(f.source.profiles.resolve(f.source.scope, 21L, 31L)).thenReturn(f.source.target);
        assertThatThrownBy(() -> f.service.acceptItem(f.command())).isInstanceOf(IllegalStateException.class).hasMessageContaining("quality proof");
        verify(f.handler, never()).validate(any(), any(), any());
        verify(f.handler, never()).adopt(any(), any(), any());
        verify(f.reviews, never()).save(any());
    }

    private static final class Fixture {
        final FileParseQualityProofVerifierTest.Fixture source = new FileParseQualityProofVerifierTest.Fixture();
        final FileParseBusinessHandler handler = mock(FileParseBusinessHandler.class);
        final FileParseReviewRepository reviews = mock(FileParseReviewRepository.class);
        final SecurityContext security = mock(SecurityContext.class);
        final FileParseReviewApplicationService service;
        final String digest = CanonicalJson.sha256Hex(source.candidate);
        Fixture() { this(true); }
        Fixture(boolean withVerifier) {
            when(source.request.status()).thenReturn(FileParseRequestStatus.CANDIDATE_READY);
            when(source.request.bizType()).thenReturn("generic"); when(source.request.bizId()).thenReturn("source-9");
            when(source.request.inputFileCode()).thenReturn("input-9");
            when(security.tenantId()).thenReturn(7L); when(security.appId()).thenReturn(1L); when(security.sessionId()).thenReturn(501L);
            when(security.actor()).thenReturn(new SecurityActor(PrincipalType.SYS_USER, 501L, "Reviewer", "INTERNAL"));
            when(security.traceId()).thenReturn("review-proof");
            var requests = mock(FileParseRequestRepository.class);
            when(requests.findSnapshotByIdForUpdate(7L, 1L, 9L)).thenReturn(Optional.of(source.request));
            var items = mock(FileParseCandidateItemRepository.class);
            var item = new FileParseCandidateItem(91L, 7L, 1L, 9L, 31L, 81L, 21L, "item-1", "v1", source.candidate, digest,
                    100, 0, 0, FileParseCandidateItemState.READY, Map.of(), 1, "SYSTEM", null, "test", source.now,
                    "SYSTEM", null, "test", source.now, null);
            when(items.findByIdForUpdate(7L, 1L, 9L, 91L)).thenReturn(Optional.of(item));
            when(items.findByRequestId(7L, 1L, 9L)).thenReturn(List.of(item));
            when(items.countStatesByRequestId(7L, 1L, 9L))
                    .thenReturn(new FileParseCandidateItemRepository.StateCounts(1, 1, 0, 0, 0));
            when(items.compareAndSetReviewState(any(), any(), any(), any(), anyLong(), any(), any(), any(), any(), any(), any(), anyMap())).thenReturn(true);
            when(handler.handlerCode()).thenReturn("handler");
            when(handler.validate(any(), any(), any())).thenReturn(BusinessValidationResult.valid());
            when(handler.adopt(any(), any(), any())).thenReturn(new BusinessAdoptionResult("generic", "accepted-9", "accepted"));
            var results = mock(FileParseResultRepository.class);
            when(results.findByRequestId(7L, 1L, 9L)).thenReturn(Optional.of(new FileParseResultSnapshot(81L, 7L, 1L, 9L, 31L,
                    "v1", digest, 100, 1, 0, 0, Map.of(), source.now)));
            var loader = mock(FileParseStageWorkspaceLoader.class);
            var group = mock(FileParseGroup.class); when(group.groupId()).thenReturn(21L);
            when(loader.load(any())).thenReturn(new FileParseStageWorkspace(source.request, List.of(), List.of(), List.of(group), List.of(), List.of(item), List.of(), Optional.empty()));
            service = new FileParseReviewApplicationService(requests, reviews, items, mock(FileParseProfileRepository.class),
                    new FileParseBusinessHandlerRegistry(List.of(handler)), new FileParsePayloadJsonCodec(source.mapper),
                    new Sha256FileParseCandidateDigest(), () -> 101L, Clock.fixed(source.now, ZoneOffset.UTC), source.mapper,
                    source.profiles, loader, mock(FileParseCompletionPublisher.class), results,
                    withVerifier ? new FileParseQualityProofVerifier(source.receipts, source.units, source.profiles, source.mapper, new FileParseStrategyProofVerifier(() -> source.units, () -> mock(io.saasforge.fileparsing.port.FileParseArtifactRepository.class), source.mapper)) : null);
        }
        AcceptFileParseCandidateItemCommand command() { return new AcceptFileParseCandidateItemCommand(security, 9L, 91L, 1, digest, source.mapper.valueToTree(Map.of("amount", 25))); }
    }
}
