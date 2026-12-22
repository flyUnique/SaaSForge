package io.saasforge.reporting.application.export;

import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.execution.ReportSnapshotAccessAuthorizer;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.reporting.application.port.ReportExportAsyncJobPort;
import io.saasforge.reporting.application.port.ReportArtifactRenderPort;
import io.saasforge.reporting.application.port.ReportExportRepository;
import io.saasforge.reporting.application.renderer.BuiltInReportRendererContributor;
import io.saasforge.reporting.application.renderer.ReportRendererCatalog;
import io.saasforge.reporting.application.renderer.ReportRendererContributor;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.export.ReportExport;
import io.saasforge.reporting.domain.export.ReportExportFormat;
import io.saasforge.reporting.domain.export.ReportExportStatus;
import io.saasforge.reporting.domain.renderer.ReportRendererCapability;
import io.saasforge.reporting.domain.renderer.ReportRendererDefinition;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

class ReportExportApplicationServiceTest {

    private final RecordingExports exports = new RecordingExports();
    private final RecordingAsyncJobs asyncJobs = new RecordingAsyncJobs();
    private final ReportSnapshotAccessAuthorizer authorizer = mock(ReportSnapshotAccessAuthorizer.class);
    private final TransactionOperations transactions = immediateTransactions();
    private final ReportExportApplicationService service = new ReportExportApplicationService(
            authorizer, exports, asyncJobs, transactions,
            Clock.fixed(Instant.parse("2026-08-22T08:00:00Z"), ZoneOffset.UTC), new AtomicLong(800)::incrementAndGet);

    @Test
    void businessExportPinsReferenceAndNeverFallsBackToPersonalAuthorization() {
        var business = mock(io.saasforge.reporting.application.business.ReportBusinessSnapshotApplicationService.class);
        var context = contextWithPermission("business:export");
        var reference = new io.saasforge.reporting.domain.business.ReportBusinessReference("business-record", 55L);
        var service = new ReportExportApplicationService(authorizer, exports, asyncJobs, null, null, Optional.empty(),
                mock(io.saasforge.reporting.application.quota.ReportRuntimeQuotaPolicy.class), transactions,
                Clock.systemUTC(), new AtomicLong(800)::incrementAndGet, () -> business);
        var command = new ReportExportApplicationService.SubmitReportExportCommand(401L, ReportExportFormat.XLSX, "business-key", reference);
        var queued = service.submit(context, command);
        assertThat(queued.businessReference()).isEqualTo(reference);
        assertThat(service.getBusiness(context, reference, 401L, queued.id())).isEqualTo(queued);
        org.mockito.Mockito.verifyNoInteractions(authorizer);
        assertThatThrownBy(() -> service.get(context, 401L, queued.id())).hasMessage("REPORT_NOT_FOUND");
        assertThatThrownBy(() -> service.submit(context, new ReportExportApplicationService.SubmitReportExportCommand(
                401L, ReportExportFormat.XLSX, "business-key", new io.saasforge.reporting.domain.business.ReportBusinessReference("other", 55L))))
                .hasMessage("REPORT_IDEMPOTENCY_CONFLICT");
        doThrow(new ReportingRuntimeException(ReportingErrorCode.FORBIDDEN, "REPORT_FORBIDDEN"))
                .when(business).authorizeExport(context, reference, 401L);
        assertThatThrownBy(() -> service.getBusiness(context, reference, 401L, queued.id())).hasMessage("REPORT_FORBIDDEN");
    }

    @Test
    void submitXlsxExportChecksSnapshotAccessAndCreatesAsyncJob() {
        ReportExport export = service.submit(contextWithPermission("report:snapshot:export"),
                new ReportExportApplicationService.SubmitReportExportCommand(401L, ReportExportFormat.XLSX, "export-401-xlsx"));

        assertThat(export.status()).isEqualTo(ReportExportStatus.QUEUED);
        assertThat(export.snapshotId()).isEqualTo(401L);
        assertThat(asyncJobs.lastPayload()).contains("\"snapshotId\":401");
        verify(authorizer).authorizeExport(any(), org.mockito.ArgumentMatchers.eq(401L));
    }

    @Test
    void submitWithSameSnapshotContextAndIdempotencyKeyReturnsOriginalExport() {
        var command = new ReportExportApplicationService.SubmitReportExportCommand(401L, ReportExportFormat.XLSX, "export-401-xlsx");

        ReportExport first = service.submit(contextWithPermission("report:snapshot:export"), command);
        ReportExport repeated = service.submit(contextWithPermission("report:snapshot:export"), command);

        assertThat(repeated.id()).isEqualTo(first.id());
        assertThat(asyncJobs.submissions()).isEqualTo(1);
        assertThat(asyncJobs.idempotencyKeys()).singleElement().isNotEqualTo("export-401-xlsx");
    }

    @Test
    void reusesCallerKeyAcrossExportScopesWithoutAsyncJobCollision() {
        var command401 = new ReportExportApplicationService.SubmitReportExportCommand(401L, ReportExportFormat.XLSX, "caller-key");
        var command402 = new ReportExportApplicationService.SubmitReportExportCommand(402L, ReportExportFormat.XLSX, "caller-key");

        ReportExport first = service.submit(contextWithPermission("report:snapshot:export"), command401);
        ReportExport otherSnapshot = service.submit(contextWithPermission("report:snapshot:export"), command402);
        exports.transition(first, first.cancel(Instant.parse("2026-08-22T08:00:00Z")));
        assertThat(exports.countActive(1L, 10L)).isEqualTo(1);
        assertThat(exports.countSubmittedSince(1L, 10L, Instant.parse("2026-08-22T00:00:00Z"))).isEqualTo(2);
        assertThat(exports.countActive(2L, 10L)).isZero();
        ReportExport otherRequester = service.submit(contextWithPermission("report:snapshot:export", 1002L), command401);

        assertThat(List.of(first.id(), otherSnapshot.id(), otherRequester.id())).doesNotHaveDuplicates();
        assertThat(asyncJobs.idempotencyKeys()).hasSize(3).doesNotHaveDuplicates().noneMatch("caller-key"::equals);
    }

    @Test
    void insertConflictReturnsConcurrentExportForSameIdempotencyKey() {
        ReportExportRepository repository = mock(ReportExportRepository.class);
        ReportExport existing = ReportExport.queued(801L, 1L, 10L, 401L, "export-401-xlsx", ReportExportFormat.XLSX,
                701L, 1001L, Instant.parse("2026-08-22T08:00:00Z"));
        when(repository.findByIdempotencyKey(1L, 10L, 401L, 1001L, "export-401-xlsx"))
                .thenReturn(Optional.empty(), Optional.of(existing));
        doThrow(new ReportingRuntimeException(ReportingErrorCode.OPTIMISTIC_LOCK, "REPORT_OPTIMISTIC_LOCK"))
                .when(repository).insert(org.mockito.ArgumentMatchers.any());
        ReportExportApplicationService concurrentService = new ReportExportApplicationService(authorizer,
                repository, asyncJobs, transactions,
                Clock.fixed(Instant.parse("2026-08-22T08:00:00Z"), ZoneOffset.UTC), () -> 802L);

        ReportExport result = concurrentService.submit(contextWithPermission("report:snapshot:export"),
                new ReportExportApplicationService.SubmitReportExportCommand(401L, ReportExportFormat.XLSX, "export-401-xlsx"));

        assertThat(result).isSameAs(existing);
    }

    @Test
    void existingJobWithoutOwnerAcceptanceCannotCreateAReportExport() {
        ReportExportAsyncJobPort canonicalJobs = request -> new ReportExportAsyncJobPort.Submission(701L, 900L, false);
        ReportExportApplicationService canonicalService = new ReportExportApplicationService(
                authorizer, exports, canonicalJobs, transactions,
                Clock.fixed(Instant.parse("2026-08-22T08:00:00Z"), ZoneOffset.UTC), () -> 802L);

        assertThatThrownBy(() -> canonicalService.submit(contextWithPermission("report:snapshot:export"),
                new ReportExportApplicationService.SubmitReportExportCommand(401L, ReportExportFormat.XLSX, "canonical-winner")))
                .hasMessage("REPORT_ASYNC_JOB_IDENTITY_MISMATCH");

        assertThat(exports.findById(1L, 10L, 802L)).isEmpty();
        assertThat(exports.findById(1L, 10L, 900L)).isEmpty();
    }

    @Test
    void getReauthorizesTheSnapshotBeforeReturningTheExport() {
        ReportExport value = ReportExport.queued(801L, 1L, 10L, 401L, "get-export",
                ReportExportFormat.XLSX, 701L, 1001L, Instant.parse("2026-08-22T08:00:00Z"));
        exports.insert(value);

        assertThat(service.get(contextWithPermission("report:snapshot:export"), 401L, 801L)).isSameAs(value);
        verify(authorizer).authorizeExport(any(), org.mockito.ArgumentMatchers.eq(401L));
    }

    @Test
    void rejectsPdfExportWhenCustomRendererDoesNotDeclarePdfCapability() {
        ReportSnapshotApplicationService snapshots = mock(ReportSnapshotApplicationService.class);
        ReportSnapshotApplicationService.ViewerResult viewer = mock(ReportSnapshotApplicationService.ViewerResult.class);
        when(snapshots.getLightweightForViewer(org.mockito.ArgumentMatchers.<ReportSnapshotAccessAuthorizer.AuthorizedSnapshot>any())).thenReturn(viewer);
        when(viewer.rendererSnapshot()).thenReturn(new io.saasforge.reporting.application.execution.ReportRendererSnapshotView(
                401L, 101L, 201L, ReportPresentation.custom("test_renderer", "v1", tools.jackson.databind.node.JsonNodeFactory.instance.objectNode()),
                null, Map.of(), Map.of(), "zh-CN", "Asia/Shanghai", Instant.EPOCH));
        ReportRendererCatalog catalog = new ReportRendererCatalog(List.of((ReportRendererContributor) () -> List.of(
                renderer("test_renderer", Set.of(ReportRendererCapability.SCREEN)))));
        ReportExportApplicationService capabilityService = new ReportExportApplicationService(
                authorizer, exports, asyncJobs, snapshots, catalog, Optional.of(mock(ReportArtifactRenderPort.class)), transactions,
                Clock.fixed(Instant.parse("2026-08-22T08:00:00Z"), ZoneOffset.UTC), new AtomicLong(900)::incrementAndGet);

        assertThatThrownBy(() -> capabilityService.submit(contextWithPermission("report:snapshot:export"),
                new ReportExportApplicationService.SubmitReportExportCommand(401L, ReportExportFormat.PDF, "pdf-1")))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessageContaining("REPORT_RENDERER_CAPABILITY_UNSUPPORTED");
    }

    @Test
    void rejectsPngExportWhenCustomRendererDoesNotDeclareImageCapability() {
        ReportSnapshotApplicationService snapshots = rendererSnapshots();
        ReportRendererCatalog catalog = new ReportRendererCatalog(List.of((ReportRendererContributor) () -> List.of(
                renderer("test_renderer", Set.of(ReportRendererCapability.SCREEN)))));
        ReportExportApplicationService capabilityService = new ReportExportApplicationService(
                authorizer, exports, asyncJobs, snapshots, catalog, Optional.of(mock(ReportArtifactRenderPort.class)), transactions,
                Clock.fixed(Instant.parse("2026-08-22T08:00:00Z"), ZoneOffset.UTC), new AtomicLong(900)::incrementAndGet);

        assertThatThrownBy(() -> capabilityService.submit(contextWithPermission("report:snapshot:export"),
                new ReportExportApplicationService.SubmitReportExportCommand(401L, ReportExportFormat.PNG, "png-1")))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessageContaining("REPORT_RENDERER_CAPABILITY_UNSUPPORTED");
    }

    @Test
    void operationSummaryV2AllowsXlsxButRejectsPdfAndPngArtifacts() {
        ReportRendererCatalog catalog = new ReportRendererCatalog(List.of(new BuiltInReportRendererContributor()));
        assertThat(catalog.find("operation_summary", "v2")).hasValueSatisfying(renderer ->
                assertThat(renderer.capabilities()).containsExactlyInAnyOrder(
                        ReportRendererCapability.SCREEN, ReportRendererCapability.PRINT));
        ReportExportApplicationService capabilityService = new ReportExportApplicationService(
                authorizer, exports, asyncJobs, operationSummaryV2Snapshots(), catalog,
                Optional.of(mock(ReportArtifactRenderPort.class)), transactions,
                Clock.fixed(Instant.parse("2026-08-22T08:00:00Z"), ZoneOffset.UTC),
                new AtomicLong(900)::incrementAndGet);

        assertThat(capabilityService.submit(contextWithPermission("report:snapshot:export"),
                new ReportExportApplicationService.SubmitReportExportCommand(
                        401L, ReportExportFormat.XLSX, "v2-xlsx")))
                .extracting(ReportExport::format)
                .isEqualTo(ReportExportFormat.XLSX);
        assertThatThrownBy(() -> capabilityService.submit(contextWithPermission("report:snapshot:export"),
                new ReportExportApplicationService.SubmitReportExportCommand(
                        401L, ReportExportFormat.PDF, "v2-pdf")))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessageContaining("REPORT_RENDERER_CAPABILITY_UNSUPPORTED");
        assertThatThrownBy(() -> capabilityService.submit(contextWithPermission("report:snapshot:export"),
                new ReportExportApplicationService.SubmitReportExportCommand(
                        401L, ReportExportFormat.PNG, "v2-png")))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessageContaining("REPORT_RENDERER_CAPABILITY_UNSUPPORTED");
    }

    @Test
    void rejectsArtifactExportAtSubmissionWhenRenderPortIsUnavailable() {
        ReportSnapshotApplicationService snapshots = rendererSnapshots();
        ReportRendererCatalog catalog = new ReportRendererCatalog(List.of());
        ReportExportApplicationService unavailableService = new ReportExportApplicationService(
                authorizer, exports, asyncJobs, snapshots, catalog, Optional.empty(), transactions,
                Clock.fixed(Instant.parse("2026-08-22T08:00:00Z"), ZoneOffset.UTC), new AtomicLong(900)::incrementAndGet);

        assertThatThrownBy(() -> unavailableService.submit(contextWithPermission("report:snapshot:export"),
                new ReportExportApplicationService.SubmitReportExportCommand(401L, ReportExportFormat.PDF, "pdf-unavailable")))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessageContaining("REPORT_EXPORT_UNSUPPORTED");
        assertThat(asyncJobs.submissions()).isZero();
    }

    private static ReportSnapshotApplicationService rendererSnapshots() {
        ReportSnapshotApplicationService snapshots = mock(ReportSnapshotApplicationService.class);
        ReportSnapshotApplicationService.ViewerResult viewer = mock(ReportSnapshotApplicationService.ViewerResult.class);
        when(snapshots.getLightweightForViewer(org.mockito.ArgumentMatchers.<ReportSnapshotAccessAuthorizer.AuthorizedSnapshot>any())).thenReturn(viewer);
        when(viewer.rendererSnapshot()).thenReturn(new io.saasforge.reporting.application.execution.ReportRendererSnapshotView(
                401L, 101L, 201L, ReportPresentation.custom("test_renderer", "v1", tools.jackson.databind.node.JsonNodeFactory.instance.objectNode()),
                null, Map.of(), Map.of(), "zh-CN", "Asia/Shanghai", Instant.EPOCH));
        return snapshots;
    }

    private static ReportSnapshotApplicationService operationSummaryV2Snapshots() {
        ReportSnapshotApplicationService snapshots = mock(ReportSnapshotApplicationService.class);
        ReportSnapshotApplicationService.ViewerResult viewer = mock(ReportSnapshotApplicationService.ViewerResult.class);
        when(snapshots.getLightweightForViewer(org.mockito.ArgumentMatchers.<ReportSnapshotAccessAuthorizer.AuthorizedSnapshot>any())).thenReturn(viewer);
        when(viewer.rendererSnapshot()).thenReturn(new io.saasforge.reporting.application.execution.ReportRendererSnapshotView(
                401L, 101L, 201L, ReportPresentation.custom("operation_summary", "v2",
                tools.jackson.databind.node.JsonNodeFactory.instance.objectNode()
                        .put("density", "COMFORTABLE")
                        .put("showSlotTitles", true)
                        .put("emptyText", "暂无数据")
                        .put("tablePageSize", 20)),
                null, Map.of(), Map.of(), "zh-CN", "Asia/Shanghai", Instant.EPOCH));
        return snapshots;
    }

    private static ReportRendererDefinition renderer(String key, Set<ReportRendererCapability> capabilities) {
        return new ReportRendererDefinition(key, "v1", "Test renderer", "Test renderer", List.of(), List.of(),
                capabilities, tools.jackson.databind.node.JsonNodeFactory.instance.objectNode(),
                tools.jackson.databind.node.JsonNodeFactory.instance.objectNode());
    }

    private static SecurityContext contextWithPermission(String permission) {
        return contextWithPermission(permission, 1001L);
    }

    private static SecurityContext contextWithPermission(String permission, Long principalId) {
        SecurityContext context = mock(SecurityContext.class);
        when(context.appId()).thenReturn(1L);
        when(context.appContext()).thenReturn(new AppContext(1L, "platform", "Platform Console", 0L));
        when(context.tenantId()).thenReturn(10L);
        when(context.actor()).thenReturn(new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, principalId, "user", "INTERNAL"));
        when(context.hasPermission(permission)).thenReturn(true);
        return context;
    }

    private static final class RecordingExports implements ReportExportRepository {
        private final Map<Long, ReportExport> values = new LinkedHashMap<>();
        @Override
        public Optional<ReportExport> findByIdForUpdate(Long sourceAppId, Long tenantId, Long exportId) {
            return findById(sourceAppId, tenantId, exportId);
        }

        @Override public void insert(ReportExport export) { values.put(export.id(), export); }
        @Override public Optional<ReportExport> findById(Long sourceAppId, Long tenantId, Long exportId) {
            return Optional.ofNullable(values.get(exportId))
                    .filter(export -> export.sourceAppId().equals(sourceAppId))
                    .filter(export -> export.tenantId().equals(tenantId));
        }
        @Override public Optional<ReportExport> findByIdempotencyKey(Long sourceAppId, Long tenantId, Long snapshotId, Long requestedBy, String idempotencyKey) {
            return values.values().stream().filter(export -> export.sourceAppId().equals(sourceAppId)
                    && export.tenantId().equals(tenantId) && export.snapshotId().equals(snapshotId)
                    && export.requestedBy().equals(requestedBy) && export.idempotencyKey().equals(idempotencyKey)).findFirst();
        }
        @Override public void transition(ReportExport current, ReportExport next) { values.put(next.id(), next); }

        @Override
        public long countActive(Long sourceAppId, Long tenantId) {
            return values.values().stream()
                    .filter(export -> export.sourceAppId().equals(sourceAppId))
                    .filter(export -> export.tenantId().equals(tenantId))
                    .filter(export -> export.status() == io.saasforge.reporting.domain.export.ReportExportStatus.QUEUED
                            || export.status() == io.saasforge.reporting.domain.export.ReportExportStatus.RUNNING)
                    .count();
        }

        @Override
        public long countSubmittedSince(Long sourceAppId, Long tenantId, java.time.Instant since) {
            return values.values().stream()
                    .filter(export -> export.sourceAppId().equals(sourceAppId))
                    .filter(export -> export.tenantId().equals(tenantId))
                    .filter(export -> !export.createdAt().isBefore(since))
                    .count();
        }
}

    private static final class RecordingAsyncJobs implements ReportExportAsyncJobPort {
        private String payload;
        private int submissions;
        private final List<String> idempotencyKeys = new java.util.ArrayList<>();
        @Override public Submission submit(SubmitRequest request) {
            submissions++;
            idempotencyKeys.add(request.idempotencyKey());
            payload = "{\"snapshotId\":" + request.snapshotId() + "}";
            return new Submission(701L, request.exportId(), true);
        }
        String lastPayload() { return payload; }
        int submissions() { return submissions; }
        List<String> idempotencyKeys() { return List.copyOf(idempotencyKeys); }
    }

    private static TransactionOperations immediateTransactions() {
        return new TransactionOperations() {
            @Override
            public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
                return action.doInTransaction(mock(TransactionStatus.class));
            }
        };
    }
}
