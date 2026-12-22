package io.saasforge.fileparsing.application.toolflow.query;

import io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization;
import io.saasforge.fileparsing.application.debug.FileParseDebugOutputService;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.application.query.FileParseQueryApplicationService;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.FlowRunSnapshot;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseFlowCurrentReadAccessTest {
    final FileParseQueryApplicationService queries = mock(FileParseQueryApplicationService.class);
    final FileParseArtifactRepository artifacts = mock(FileParseArtifactRepository.class);
    final FileParseDebugSourceService sources = mock(FileParseDebugSourceService.class);
    final FileParseDebugRepository debug = mock(FileParseDebugRepository.class);
    final FileParseDebugOutputService outputs = mock(FileParseDebugOutputService.class);
    final FileParseDebugAuthorization authorization = mock(FileParseDebugAuthorization.class);
    final FileParseDebugOutputFilePort files = mock(FileParseDebugOutputFilePort.class);
    final FileParseFlowCurrentReadAccess access = new FileParseFlowCurrentReadAccess(queries, artifacts, sources, debug, outputs, authorization, files);
    final SecurityContext context = new FileParseFlowQueryServiceTest().context(1);
    final FileParseDebugRecords.Scope scope = new FileParseDebugRecords.Scope(7L, 1L);

    @Test void productionSummaryOnlyUsesCurrentBusinessReadAndNeverReadsAFileBody() {
        access.production(context, 100L, false);
        verify(queries).authorizeTechnicalRead(context, 100L, false);
        verifyNoInteractions(artifacts, sources, debug, outputs, authorization, files);
    }
    @Test void productionBodyAddsSensitiveBusinessAndCurrentNativeFileChecks() {
        var source = mock(FileParseArtifact.class);
        when(source.artifactId()).thenReturn(77L);
        when(artifacts.findByRequestId(7L, 1L, 100L)).thenReturn(List.of(source));
        var run = mock(FlowRunSnapshot.class);
        when(run.owner()).thenReturn(new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L, 1L), 100L, FileParseStageCode.EXTRACT));
        access.output(context, run, 201L);
        verify(queries).authorizeTechnicalRead(context, 100L, true);
        verify(sources).authorizeHistoricalDiagnosticFactsHttp(context, 100L, List.of(77L), List.of());
        verifyNoInteractions(debug, outputs, authorization, files);
        doThrow(new SecurityException("fixture File unavailable")).when(sources).authorizeHistoricalDiagnosticFactsHttp(any(), any(), any(), any());
        assertThatThrownBy(() -> access.output(context, run, 201L)).isInstanceOf(SecurityException.class);
    }
    @Test void aReceiptProjectionChecksItsActualProfilesAndFilesWithoutAFabricatedFlowOrNode() {
        access.projection(context,100L,List.of(31L,32L),List.of(61L),true);
        verify(queries).authorizeTechnicalRead(context,100L,true);
        verify(sources).authorizeHistoricalDiagnosticFactsHttp(context,100L,List.of(61L),List.of(31L,32L));
        verifyNoInteractions(artifacts,debug,outputs,authorization,files);
    }
    @Test void projectionMetadataAccessChecksCurrentTargetProfilesWithoutGrantingFileBodyAccess() {
        access.projection(context,100L,List.of(31L),List.of(61L),false);
        verify(queries).authorizeTechnicalRead(context,100L,false);
        verify(sources).authorizeHistoricalDiagnosticFactsHttp(context,100L,List.of(),List.of(31L));
        verifyNoInteractions(artifacts,debug,outputs,authorization,files);
    }
    @Test void goldenReadUsesTheActualStoredRunCaseAndOnlyChecksMetadataForAList() {
        var run = mock(FileParseDebugRecords.Run.class);
        var item = mock(FileParseDebugRecords.RunCase.class);
        var revision = mock(FileParseDebugRecords.Revision.class);
        var source = mock(FileParseVerifiedDebugSource.class);
        var target = mock(FileParseDebugTarget.class);
        when(run.scope()).thenReturn(scope); when(run.runId()).thenReturn(700L);
        when(item.scope()).thenReturn(scope); when(item.runId()).thenReturn(700L); when(item.runCaseId()).thenReturn(710L); when(item.revisionId()).thenReturn(720L);
        when(revision.scope()).thenReturn(scope); when(revision.revisionId()).thenReturn(720L); when(revision.sourceRequestId()).thenReturn(100L);
        when(source.scope()).thenReturn(scope);
        when(debug.findRun(scope, 700L)).thenReturn(Optional.of(run));
        when(outputs.material(run, 710L)).thenReturn(new FileParseDebugOutputService.Material(run, item, revision, source, List.of(target)));
        access.debug(context, 700L, 710L, false);
        verify(sources).authorizeCaseLifecycleHttp(context, source);
        verify(authorization).forHttpHistoricalTargets(context, 100L, List.of(target));
        verify(sources, never()).revalidateHttp(any(), any(), any());
        verifyNoInteractions(files);
    }
    @Test void aForeignGoldenRunIsRejectedBeforeMaterialOrFileReads() {
        when(debug.findRun(scope, 700L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> access.debug(context, 700L, 710L, false)).hasMessage("FILE_PARSE_FLOW_NOT_FOUND");
        verifyNoInteractions(outputs, sources, authorization, files);
    }
}
