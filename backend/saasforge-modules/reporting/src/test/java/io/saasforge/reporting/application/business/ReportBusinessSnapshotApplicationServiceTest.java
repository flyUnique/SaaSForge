package io.saasforge.reporting.application.business;

import io.saasforge.reporting.domain.business.ReportBusinessReference;

import io.saasforge.reporting.adapter.persistence.InlineReportSnapshotStore;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportSecurityDigests;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.reporting.application.port.ReportBusinessSnapshotAccessPort;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportSlotType;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportParameterEnvelope;
import io.saasforge.reporting.domain.execution.ReportRepeatRegionResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRowResult;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportSlotResult;
import io.saasforge.reporting.domain.execution.ReportSnapshotManifest;
import io.saasforge.reporting.domain.execution.ReportSnapshotPayload;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.formula.ReportColumn;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportTable;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ReportBusinessSnapshotApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-05T00:00:00Z");
    private static final ReportBusinessReference REFERENCE = new ReportBusinessReference("test_record", 42L);
    private final ReportCanonicalJson json = new ReportCanonicalJson();
    private final ReportSecurityDigests digests = new ReportSecurityDigests(json);
    private final ReportExecutionRepository executions = mock(ReportExecutionRepository.class);
    private final ReportResultSnapshotRepository snapshots = mock(ReportResultSnapshotRepository.class);
    private final ReportVersionRepository versions = mock(ReportVersionRepository.class);
    private final InlineReportSnapshotStore store = new InlineReportSnapshotStore(json);
    private final ReportSnapshotApplicationService personal = new ReportSnapshotApplicationService(
            new ReportAccessPolicy(), executions, snapshots, versions, store, digests);

    @Test
    void exportRequiresExplicitBusinessPermissionAndWorkerReloadCannotBypassIt() {
        register(fixture(1L, 10L, 500L, 700L));
        var viewer = context(1L, 10L, 18L);
        var access = mock(ReportBusinessSnapshotAccessPort.class);
        when(access.authorizeView(viewer, REFERENCE)).thenReturn(Optional.of(binding(1L, 10L, 700L)));
        var service = service(access);
        assertThatThrownBy(() -> service.authorizeExport(viewer, REFERENCE, 700L)).hasMessage("REPORT_FORBIDDEN");
        when(access.authorizeExport(viewer, REFERENCE)).thenReturn(Optional.of(binding(1L, 10L, 700L)));
        assertThat(service.authorizeExport(viewer, REFERENCE, 700L).snapshot().id()).isEqualTo(700L);
        assertThatThrownBy(() -> service.authorizeExport(viewer, REFERENCE, 701L)).hasMessage("REPORT_FORBIDDEN");
        var worker = viewer.withSessionId(null);
        when(access.authorizeExport(worker, REFERENCE)).thenReturn(Optional.of(binding(1L, 10L, 700L)));
        assertThatThrownBy(() -> service.authorizeExport(worker, REFERENCE, 700L)).hasMessage("REPORT_FORBIDDEN");
        assertThat(service.authorizeBackgroundExport(worker, REFERENCE, 700L).snapshot().id()).isEqualTo(700L);
        when(access.authorizeExport(worker, REFERENCE)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.authorizeBackgroundExport(worker, REFERENCE, 700L)).hasMessage("REPORT_FORBIDDEN");
    }

    @Test
    void absentBusinessAuthorizationDeniesBeforeReadingAnySnapshot() {
        assertThatThrownBy(() -> service(ReportBusinessSnapshotAccessPort.denyAll())
                .getForViewer(context(1L, 10L, 18L), REFERENCE)).hasMessage("REPORT_FORBIDDEN");
        verifyNoInteractions(snapshots, executions, versions);
    }

    @Test
    void explicitBindingAllowsDifferentExecutionUserWhilePersonalEndpointStillDenies() {
        Fixture fixture = fixture(1L, 10L, 500L, 700L);
        register(fixture);
        SecurityContext viewer = context(1L, 10L, 18L);
        AtomicBoolean allowed = new AtomicBoolean(true);
        ReportBusinessSnapshotApplicationService service = service((context, reference) -> {
            assertThat(context).isEqualTo(viewer);
            assertThat(reference).isEqualTo(REFERENCE);
            return allowed.get() ? Optional.of(binding(1L, 10L, 700L)) : Optional.empty();
        });

        var view = service.getForViewer(viewer, REFERENCE);
        assertThat(view.snapshot().snapshotId()).isEqualTo(700L);
        assertThat(((ReportTable) view.snapshot().inlineSlots().get("lines").value()).rows()).isEmpty();
        assertThat(service.pageTableSlot(viewer, REFERENCE, 700L, "lines", 2, 2).items())
                .singleElement().satisfies(row -> assertThat(((ReportRow) row).values()).containsEntry("amount", ReportScalar.number("3")));
        assertThat(service.pageRegion(viewer, REFERENCE, 700L, "details", 2, 2).items())
                .singleElement().satisfies(row -> assertThat(row.sourceValues()).containsEntry("amount", ReportScalar.number("3")));
        assertThatThrownBy(() -> personal.get(viewer, 700L)).hasMessage("REPORT_FORBIDDEN");
        allowed.set(false);
        assertThatThrownBy(() -> service.pageTableSlot(viewer, REFERENCE, 700L, "lines", 1, 2))
                .hasMessage("REPORT_FORBIDDEN");
    }

    @Test
    void rejectsBindingWithDifferentReferenceAppTenantOrRequestedSnapshotPin() {
        SecurityContext viewer = context(1L, 10L, 18L);
        for (ReportBusinessSnapshotBinding binding : List.of(
                new ReportBusinessSnapshotBinding(new ReportBusinessReference("test_record", 43L), 1L, 10L, 700L),
                new ReportBusinessSnapshotBinding(new ReportBusinessReference("other_record", 42L), 1L, 10L, 700L),
                binding(2L, 10L, 700L), binding(1L, 20L, 700L))) {
            assertThatThrownBy(() -> service((context, reference) -> Optional.of(binding))
                    .getForViewer(viewer, REFERENCE)).hasMessage("REPORT_FORBIDDEN");
        }
        assertThatThrownBy(() -> service((context, reference) -> Optional.of(binding(1L, 10L, 701L)))
                .pageRegion(viewer, REFERENCE, 700L, "details", 1, 2)).hasMessage("REPORT_FORBIDDEN");
        verifyNoInteractions(snapshots, executions, versions);
    }

    @Test
    void twoAppsAndTenantsWithEqualIdsRemainIsolated() {
        register(fixture(1L, 10L, 500L, 700L));
        register(fixture(2L, 20L, 500L, 700L));
        ReportBusinessSnapshotApplicationService service = service((context, reference) ->
                Optional.of(binding(context.appId(), context.tenantId(), 700L)));
        for (long appId : List.of(1L, 2L)) {
            assertThat(service.getForViewer(context(appId, appId * 10, 18L), REFERENCE)
                    .snapshot().cellValues()).containsEntry("app", ReportScalar.number(Long.toString(appId)));
            assertThatThrownBy(() -> service.getForViewer(context(appId, 30L - appId * 10, 18L), REFERENCE))
                    .hasMessage("REPORT_NOT_FOUND");
        }
    }

    @Test
    void verifiesRepositoryResultScopeAndSnapshotExecutionBidirectionalIdentityAndSuccess() {
        Fixture valid = fixture(1L, 10L, 500L, 700L);
        register(valid);
        ReportBusinessSnapshotApplicationService service = service((context, reference) ->
                Optional.of(binding(1L, 10L, 700L)));
        SecurityContext viewer = context(1L, 10L, 18L);
        for (Fixture invalid : List.of(fixture(2L, 10L, 500L, 700L),
                fixture(1L, 20L, 500L, 700L), fixture(1L, 10L, 500L, 701L))) {
            when(snapshots.findById(1L, 10L, 700L)).thenReturn(Optional.of(invalid.snapshot()));
            assertThatThrownBy(() -> service.getForViewer(viewer, REFERENCE)).hasMessage("REPORT_FORBIDDEN");
        }
        when(snapshots.findById(1L, 10L, 700L)).thenReturn(Optional.of(valid.snapshot()));
        for (ReportExecution invalid : List.of(valid.running(),
                fixture(1L, 10L, 501L, 700L).completed(), fixture(1L, 10L, 500L, 701L).completed(),
                fixture(2L, 10L, 500L, 700L).completed(), fixture(1L, 20L, 500L, 700L).completed())) {
            when(executions.findById(1L, 10L, 500L)).thenReturn(Optional.of(invalid));
            assertThatThrownBy(() -> service.getForViewer(viewer, REFERENCE)).hasMessage("REPORT_FORBIDDEN");
        }
    }

    @Test
    void untrustedContextCannotReachTheBusinessAuthorizer() {
        ReportBusinessSnapshotAccessPort access = mock(ReportBusinessSnapshotAccessPort.class);
        assertThatThrownBy(() -> service(access).getForViewer(null, REFERENCE)).hasMessage("REPORT_FORBIDDEN");
        verifyNoInteractions(access, snapshots, executions);
    }

    @Test
    void businessViewContainsOnlySafePinnedWorkbookProjectionAndPresentationData() {
        register(fixture(1L, 10L, 500L, 700L));
        ReportVersion version = mock(ReportVersion.class);
        ReportDefinitionPayload definition = new ReportDefinitionPayload(1, "Approved title",
                List.of(new io.saasforge.reporting.domain.definition.ReportParameterDefinition(
                        "private_parameter", ReportValueType.TEXT, false, ReportScalar.text("SECRET_DEFAULT"))),
                List.of(new io.saasforge.reporting.domain.definition.ReportDatasetBinding(
                        "private_query", 999L, Map.of(), List.of(), List.of(), Set.of(), 100)),
                new io.saasforge.reporting.domain.definition.ReportWorkbook(List.of(
                        new io.saasforge.reporting.domain.definition.ReportSheetDefinition(
                                "sheet", "Sheet", List.of(), List.of(), List.of()))),
                List.of(), ReportPresentation.workbook(), ZoneOffset.UTC, Locale.ROOT);
        when(versions.findForRuntime(1L, 200L)).thenReturn(Optional.of(version));
        when(version.payload()).thenReturn(definition);

        Object view = service((context, reference) -> Optional.of(binding(1L, 10L, 700L)))
                .getForViewer(context(1L, 10L, 18L), REFERENCE);
        String encoded = json.write(view);
        assertThat(encoded).contains("workbookProjection", "Approved title", "workbook", "resultSlots")
                .doesNotContain("snapshotResult", "parameterEnvelope", "executionPrincipalId", "SECRET_DEFAULT",
                        "private_parameter", "private_query", "private_execution_stamp", "\"parameters\"", "\"datasets\"");
    }

    @Test
    void customBusinessViewDoesNotExposeUnusedWorkbookProjection() {
        register(fixture(1L, 10L, 500L, 700L));
        ReportVersion version = mock(ReportVersion.class);
        ReportDefinitionPayload definition = new ReportDefinitionPayload(1, "Unused workbook title", List.of(), List.of(),
                new io.saasforge.reporting.domain.definition.ReportWorkbook(List.of()), List.of(),
                ReportPresentation.custom("test_renderer", "v1",
                        tools.jackson.databind.node.JsonNodeFactory.instance.objectNode()),
                ZoneOffset.UTC, Locale.ROOT);
        when(versions.findForRuntime(1L, 200L)).thenReturn(Optional.of(version));
        when(version.payload()).thenReturn(definition);

        var view = service((context, reference) -> Optional.of(binding(1L, 10L, 700L)))
                .getForViewer(context(1L, 10L, 18L), REFERENCE);

        assertThat(view.workbookProjection()).isNull();
        assertThat(view.snapshot().manifest().datasetExecutionStamps()).isEmpty();
        assertThat(json.write(view)).doesNotContain("Unused workbook title", "private_execution_stamp");
    }

    @Test
    void businessViewAndEachPageRequireTrustedViewerAndBusinessReference() {
        register(fixture(1L, 10L, 500L, 700L));
        SecurityContext viewer = context(1L, 10L, 18L);
        ReportBusinessSnapshotApplicationService service = service((context, reference) -> Optional.of(binding(1L, 10L, 700L)));
        service.getForViewer(viewer, REFERENCE);
        service.pageTableSlot(viewer, REFERENCE, 700L, "lines", 1, 2);
        service.pageRegion(viewer, REFERENCE, 700L, "details", 1, 2);
        assertThatThrownBy(() -> service(ReportBusinessSnapshotAccessPort.denyAll()).getForViewer(viewer, REFERENCE))
                .hasMessage("REPORT_FORBIDDEN");

    }

    @Test
    void authorizedReadAndCrossAppDenialDoNotRequireCentralAudit() {
        register(fixture(1L, 10L, 500L, 700L));
        ReportBusinessSnapshotApplicationService service = new ReportBusinessSnapshotApplicationService(
                (context, reference) -> Optional.of(binding(1L, 10L, 700L)), snapshots, executions, personal, store,
                versions);
        assertThat(service.getForViewer(context(1L, 10L, 18L), REFERENCE).snapshot().snapshotId()).isEqualTo(700L);
        assertThatThrownBy(() -> service.getForViewer(context(2L, 10L, 18L), REFERENCE)).hasMessage("REPORT_FORBIDDEN");
    }

    private ReportBusinessSnapshotApplicationService service(ReportBusinessSnapshotAccessPort access) {
        return new ReportBusinessSnapshotApplicationService(access, snapshots, executions, personal, store, versions);
    }

    private static ReportBusinessSnapshotBinding binding(Long appId, Long tenantId, Long snapshotId) {
        return new ReportBusinessSnapshotBinding(REFERENCE, appId, tenantId, snapshotId);
    }

    private Fixture fixture(Long appId, Long tenantId, Long executionId, Long snapshotId) {
        SecurityContext owner = context(appId, tenantId, 17L);
        ReportExecution running = ReportExecution.queue(executionId, appId, tenantId, 100L, 200L, 17L, 17L,
                600L, "key", ReportTriggerType.API, new ReportParameterEnvelope(Map.of()),
                digests.parameters(Map.of()), digests.dataScope(owner), digests.securityContext(owner), "plan", NOW, 900L)
                .start(600L, NOW);
        ReportExecution succeeded = running.succeed(NOW);
        List<ReportRow> rows = List.of("1", "2", "3").stream()
                .map(value -> new ReportRow(Map.of("amount", ReportScalar.number(value)))).toList();
        List<ReportRepeatRowResult> details = java.util.stream.IntStream.range(0, rows.size())
                .mapToObj(index -> new ReportRepeatRowResult(index, ReportScalar.number(Integer.toString(index)),
                        rows.get(index).values(), Map.of())).toList();
        ReportSnapshotPayload payload = new ReportSnapshotPayload(
                Map.of("app", ReportScalar.number(appId.toString())),
                Map.of("details", new ReportRepeatRegionResult("details", details, List.of(), Map.of())),
                Map.of("lines", new ReportSlotResult("lines", ReportSlotType.TABLE,
                        new ReportTable(List.of(new ReportColumn("amount", ReportValueType.NUMBER)), rows))));
        byte[] encoded = json.write(payload).getBytes(StandardCharsets.UTF_8);
        ReportSnapshotManifest manifest = new ReportSnapshotManifest(1, executionId, 100L, 200L, appId, tenantId,
                "definition", "plan", succeeded.parameterDigest(), succeeded.dataScopeDigest(),
                succeeded.securityDigest(), "compiler", NOW, ZoneOffset.UTC, Locale.ROOT,
                Map.of("source", "private_execution_stamp"),
                Map.of("lines", List.of("amount")), Map.of("details", 3L), encoded.length);
        return new Fixture(ReportResultSnapshot.inline(snapshotId, succeeded, manifest, payload, encoded, NOW, 100_000L),
                running, succeeded.attachSnapshot(snapshotId));
    }

    private void register(Fixture fixture) {
        ReportResultSnapshot snapshot = fixture.snapshot();
        when(snapshots.findById(snapshot.sourceAppId(), snapshot.tenantId(), snapshot.id())).thenReturn(Optional.of(snapshot));
        when(executions.findById(snapshot.sourceAppId(), snapshot.tenantId(), snapshot.executionId()))
                .thenReturn(Optional.of(fixture.completed()));
        ReportVersion version = mock(ReportVersion.class);
        ReportDefinitionPayload definition = new ReportDefinitionPayload(1, "Fixture title", List.of(), List.of(),
                new io.saasforge.reporting.domain.definition.ReportWorkbook(List.of()), List.of(),
                ReportPresentation.workbook(), ZoneOffset.UTC, Locale.ROOT);
        when(versions.findForRuntime(snapshot.sourceAppId(), 200L)).thenReturn(Optional.of(version));
        when(version.payload()).thenReturn(definition);
    }

    private static SecurityContext context(Long appId, Long tenantId, Long principalId) {
        return new SecurityContext(new TenantContext(tenantId, "tenant", "BUSINESS", "Tenant", 1),
                new AppContext(appId, "app-" + appId, "App", 1), Set.of(tenantId),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, principalId, "User", "INTERNAL"), Set.of(),
                Set.of("report:snapshot:view", "report:definition:read"), List.of(),
                100L, Set.of(), Set.of(), "trace", AuthenticationMethod.BEARER, 99L);
    }

    private record Fixture(ReportResultSnapshot snapshot, ReportExecution running, ReportExecution completed) { }
}
