package io.saasforge.fileparsing.application.quality;

import io.saasforge.fileparsing.adapter.capability.BuiltinBuildCandidateProcessor;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.port.FileParseDocumentProfilePort;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParseQualityBuildGuardTest {
    private static FileParseStrategyProofVerifier strategyProofs(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository units, tools.jackson.databind.ObjectMapper mapper) {
        return new FileParseStrategyProofVerifier(() -> units, () -> mock(io.saasforge.fileparsing.port.FileParseArtifactRepository.class), mapper);
    }
    @Test void ordinaryFrozenProfilesKeepTheirExistingCandidatePathEvenWithUnusedQualityMetadata() {
        var f = new FileParseQualityProofVerifierTest.Fixture();
        var ordinary = f.profile(List.of());
        var profiles = mock(FileParseDocumentProfilePort.class);
        when(profiles.resolveForGroups(eq(f.scope), anyList(), eq(31L))).thenReturn(Map.of(21L, ordinary));
        when(profiles.resolve(f.scope, null, 31L)).thenReturn(ordinary);
        when(f.request.bizType()).thenReturn("generic"); when(f.request.bizId()).thenReturn("9"); when(f.request.inputFileCode()).thenReturn("input-9");
        var handler = mock(FileParseBusinessHandler.class); when(handler.handlerCode()).thenReturn("handler");
        when(handler.summaryProjection()).thenReturn(io.saasforge.fileparsing.core.business.FileParseSummaryProjection.empty());
        when(handler.buildCandidates(any())).thenAnswer(invocation -> {
            io.saasforge.fileparsing.core.business.FileParseCandidateContext input = invocation.getArgument(0);
            return List.of(new io.saasforge.fileparsing.core.business.FileParseCandidateDraft("candidate", 21L,
                    input.sourceCandidate(), "/", input.identity().availableSourceReferences()));
        });
        var group = mock(FileParseGroup.class); when(group.groupId()).thenReturn(21L);
        var workspace = mock(FileParseStageWorkspaceView.class); when(workspace.request()).thenReturn(f.request); when(workspace.groups()).thenReturn(List.of(group));
        var writer = mock(FileParseWorkspaceWriter.class);
        var item = mock(io.saasforge.fileparsing.core.workspace.FileParseCandidateItem.class); when(item.candidateItemId()).thenReturn(91L);
        when(writer.addCandidateItem(any())).thenReturn(item);
        var context = new FileParseProcessorContext(7L, 1L, 9L, FileParseStageCode.BUILD_CANDIDATE,
                Map.of("normalizedCandidateGroups", List.of(Map.of("groupId", "21", "candidate", f.candidate)),
                        "_fileParsePendingQuality", List.of()), Map.of(), workspace, writer, 51L);
        var result = new java.util.concurrent.atomic.AtomicReference<io.saasforge.fileparsing.core.stage.FileParseProcessorResult>();
        org.assertj.core.api.Assertions.assertThatCode(() -> result.set(new BuiltinBuildCandidateProcessor(f.mapper,
                new FileParseBusinessHandlerRegistry(List.of(handler)), profiles).execute(context))).doesNotThrowAnyException();
        org.assertj.core.api.Assertions.assertThat(result.get().createdCandidateItemIds()).containsExactly(91L);
    }

    @Test void realVerifierBlocksForgedBuildInputBeforeBusinessBuilderOrWrites() {
        var f = new FileParseQualityProofVerifierTest.Fixture();
        when(f.profiles.resolveForGroups(eq(f.scope), anyList(), eq(31L))).thenReturn(Map.of(21L, f.target));
        var handler = mock(FileParseBusinessHandler.class); when(handler.handlerCode()).thenReturn("handler");
        var group = mock(FileParseGroup.class); when(group.groupId()).thenReturn(21L);
        var workspace = mock(FileParseStageWorkspaceView.class);
        when(workspace.request()).thenReturn(f.request); when(workspace.groups()).thenReturn(List.of(group));
        var writer = mock(FileParseWorkspaceWriter.class);
        var context = new FileParseProcessorContext(7L, 1L, 9L, FileParseStageCode.BUILD_CANDIDATE,
                Map.of("normalizedCandidateGroups", List.of(Map.of("groupId", "21", "candidate", Map.of("amount", 999)))),
                Map.of(), workspace, writer, 51L);
        var verifier = new FileParseQualityProofVerifier(f.receipts, f.units, f.profiles, f.mapper, strategyProofs(f.units, f.mapper));
        assertThatThrownBy(() -> new BuiltinBuildCandidateProcessor(f.mapper, new FileParseBusinessHandlerRegistry(List.of(handler)), f.profiles, null, verifier).execute(context))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("quality proof");
        verify(handler, never()).buildCandidates(any());
        verify(writer, never()).addCandidateItem(any());
    }

    @Test void missingVerifierRejectsRequiredFrozenProfileBeforeBusinessBuilderOrWrites() {
        missingVerifierRejects(false);
    }
    @Test void missingVerifierCannotBypassContentStrategyWhenRepairIsAbsent() {
        missingVerifierRejects(true);
    }
    private void missingVerifierRejects(boolean content) {
        var f = new FileParseQualityProofVerifierTest.Fixture();
        if (content) f.target = f.contentProfile();
        var profilePort = mock(FileParseDocumentProfilePort.class);
        when(profilePort.resolveForGroups(eq(f.scope), anyList(), eq(31L))).thenReturn(Map.of(21L, f.target));
        when(profilePort.resolve(f.scope, null, 31L)).thenReturn(f.target);
        var handler = mock(FileParseBusinessHandler.class); when(handler.handlerCode()).thenReturn("handler");
        var group = mock(FileParseGroup.class); when(group.groupId()).thenReturn(21L);
        var workspace = mock(FileParseStageWorkspaceView.class);
        when(workspace.request()).thenReturn(f.request); when(workspace.groups()).thenReturn(List.of(group));
        var writer = mock(FileParseWorkspaceWriter.class);
        var context = new FileParseProcessorContext(7L, 1L, 9L, FileParseStageCode.BUILD_CANDIDATE,
                Map.of("normalizedCandidateGroups", List.of(Map.of("groupId", "21", "candidate", f.candidate))), Map.of(), workspace, writer, 51L);
        assertThatThrownBy(() -> new BuiltinBuildCandidateProcessor(f.mapper, new FileParseBusinessHandlerRegistry(List.of(handler)), profilePort).execute(context))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("quality proof");
        verify(handler, never()).buildCandidates(any());
        verify(writer, never()).addCandidateItem(any());
    }
}
