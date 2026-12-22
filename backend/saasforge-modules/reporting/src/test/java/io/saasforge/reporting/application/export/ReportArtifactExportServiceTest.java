package io.saasforge.reporting.application.export;

import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.reporting.application.execution.ReportSnapshotAccessAuthorizer;
import io.saasforge.reporting.application.port.ReportArtifactRenderPort;
import io.saasforge.reporting.application.port.ReportExecutionContextPort;
import io.saasforge.reporting.application.port.ReportExportRepository;
import io.saasforge.reporting.application.port.ReportFilePort;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.export.ReportExport;
import io.saasforge.reporting.domain.export.ReportExportFormat;
import io.saasforge.reporting.domain.export.ReportExportStatus;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReportArtifactExportServiceTest {

    @Test
    void pngExportUsesRenderPortAndStoresExportPngFileRole() {
        ReportExport queued = ReportExport.queued(701L, 1L, 10L, 401L, "png-1", ReportExportFormat.PNG,
                901L, 9L, Instant.EPOCH);
        ReportExportRepository exports = mock(ReportExportRepository.class);
        ReportExecutionContextPort contexts = mock(ReportExecutionContextPort.class);
        ReportSnapshotApplicationService snapshots = mock(ReportSnapshotApplicationService.class);
        ReportSnapshotAccessAuthorizer authorizer = mock(ReportSnapshotAccessAuthorizer.class);
        ReportArtifactRenderPort renderer = mock(ReportArtifactRenderPort.class);
        when(renderer.supports(any(), any())).thenReturn(true);
        ReportFilePort files = mock(ReportFilePort.class);
        SecurityContext context = context();
        ReportResultSnapshot snapshot = mock(ReportResultSnapshot.class);
        when(exports.findById(1L, 10L, 701L)).thenReturn(Optional.of(queued));
        when(contexts.reload(9L, 10L, 1L, "platform")).thenReturn(context);
        ReportSnapshotApplicationService.ViewerResult viewer = new ReportSnapshotApplicationService.ViewerResult(
                new ReportSnapshotApplicationService.SnapshotResult(snapshot, mock(io.saasforge.reporting.domain.execution.ReportSnapshotPayload.class)),
                new io.saasforge.reporting.application.execution.ReportRendererSnapshotView(
                        401L, 101L, 201L, ReportPresentation.workbook(), null, java.util.Map.of(), java.util.Map.of(),
                        "zh-CN", "Asia/Shanghai", Instant.EPOCH));
        when(authorizer.authorizeBackgroundExport(context, 401L)).thenReturn(
                new ReportSnapshotAccessAuthorizer.AuthorizedSnapshot(snapshot, mock(io.saasforge.reporting.domain.execution.ReportExecution.class)));
        when(snapshots.getForExport(any(ReportSnapshotAccessAuthorizer.AuthorizedSnapshot.class), any())).thenReturn(viewer);
        when(renderer.renderAuthorized(any(), any())).thenReturn(new RenderArtifactResult(new byte[] {1, 2}, "image/png", "png-digest"));
        when(files.save(any())).thenReturn(new ReportFilePort.StoredFile("file-701", "image/png", 2L, "png-digest"));

        ReportExportWorkerService worker = new ReportExportWorkerService(exports, mock(ReportVersionRepository.class),
                mock(ReportWorkbookXlsxAssembler.class), renderer, files, contexts, authorizer, snapshots,
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), ReportExportWorkerServiceTest.completion(exports));

        ReportExportWorkerService.WorkerResult result = worker.execute(
                new ReportExportAttempt(1L, 10L, 901L, 701L, 401L, "platform", 9L, 1, Instant.EPOCH, false));

        assertThat(result.status()).isEqualTo(ReportExportStatus.SUCCEEDED);
        org.mockito.Mockito.verify(renderer).renderAuthorized(org.mockito.ArgumentMatchers.argThat(request ->
                request.format() == ReportExportFormat.PNG && request.snapshotId().equals(401L)), any());
        org.mockito.Mockito.verify(files).save(org.mockito.ArgumentMatchers.argThat(request ->
                request.bizRole().equals("EXPORT_PNG") && request.contentType().equals("image/png")));
        org.mockito.Mockito.verify(authorizer).authorizeBackgroundExport(context, 401L);
    }

    private static SecurityContext context() {
        return new SecurityContext(new TenantContext(10L, "tenant", "TCSP", "Tenant", 0L),
                new AppContext(1L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 9L, "User", "INTERNAL"), Set.of(), Set.of(), List.of(), "trace");
    }
}
