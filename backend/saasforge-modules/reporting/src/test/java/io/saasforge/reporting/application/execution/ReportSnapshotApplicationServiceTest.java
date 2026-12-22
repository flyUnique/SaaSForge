package io.saasforge.reporting.application.execution;

import io.saasforge.reporting.adapter.persistence.InlineReportSnapshotStore;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportSecurityDigests;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportSnapshotStore;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.domain.definition.ReportSlotType;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportParameterEnvelope;
import io.saasforge.reporting.domain.execution.ReportRepeatRegionResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRowResult;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportSlotResult;
import io.saasforge.reporting.domain.execution.ReportSnapshotManifest;
import io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayload;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doReturn;

@ExtendWith(MockitoExtension.class)
class ReportSnapshotApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-21T12:00:00Z");

    @Mock private ReportExecutionRepository executions;
    @Mock private ReportResultSnapshotRepository snapshots;
    @Mock private ReportVersionRepository versions;
    private final ReportCanonicalJson canonicalJson = new ReportCanonicalJson();
    private final ReportSecurityDigests digests = new ReportSecurityDigests(canonicalJson);
    private final SecurityContext context = context(17L, Set.of(100L));
    private ReportSnapshotApplicationService service;
    private ReportResultSnapshot snapshot;

    @BeforeEach
    void setUp() {
        ReportExecution running = ReportExecution.queue(500L, 1L, 10L, 100L, 200L, 17L, 17L,
                600L, "same-key", ReportTriggerType.API,
                new ReportParameterEnvelope(Map.of()), digests.parameters(Map.of()),
                digests.dataScope(context), digests.securityContext(context), "plan-digest",
                NOW.minusSeconds(30), 900L).start(600L, NOW.minusSeconds(20));
        ReportExecution succeeded = running.succeed(NOW.minusSeconds(10));
        ReportTable table = new ReportTable(List.of(new ReportColumn("amount", ReportValueType.NUMBER)),
                List.of(row("1"), row("2"), row("3")));
        ReportSnapshotPayload payload = new ReportSnapshotPayload(Map.of(), Map.of(),
                Map.of("lines", new ReportSlotResult("lines", ReportSlotType.TABLE, table)));
        byte[] encoded = canonicalJson.write(payload).getBytes(StandardCharsets.UTF_8);
        ReportSnapshotManifest manifest = new ReportSnapshotManifest(1, 500L, 100L, 200L, 1L, 10L,
                "definition-digest", "plan-digest", succeeded.parameterDigest(), succeeded.dataScopeDigest(),
                succeeded.securityDigest(), "report-compiler-v1", NOW.minusSeconds(20),
                ZoneId.of("Asia/Hong_Kong"), Locale.ENGLISH, Map.of(),
                Map.of("lines", List.of("amount")), Map.of(), List.of(new ReportSnapshotExternalPayload("lines", io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayloadKind.SLOT, "internal-file-code", "application/json", 3, encoded.length, "checksum", 0L)), encoded.length);
        snapshot = ReportResultSnapshot.inline(700L, succeeded, manifest, payload, encoded, NOW, 5L * 1024 * 1024);
        ReportExecution persisted = succeeded.attachSnapshot(700L);
        lenient().when(snapshots.findById(1L, 10L, 700L)).thenReturn(Optional.of(snapshot));
        lenient().when(executions.findById(1L, 10L, 500L)).thenReturn(Optional.of(persisted));
        service = new ReportSnapshotApplicationService(new ReportAccessPolicy(), executions, snapshots, versions,
                new InlineReportSnapshotStore(canonicalJson), digests);
    }

    @Test
    void authorizedSnapshotIncludesItsPinnedPresentationWithoutDefinitionManagementPermission() {
        ReportVersion version = mock(ReportVersion.class);
        ReportDefinitionPayload definition = new ReportDefinitionPayload(1, "Pinned report", List.of(), List.of(),
                new ReportWorkbook(List.of()), List.of(), ReportPresentation.workbook(), ZoneId.of("UTC"), Locale.ENGLISH);
        when(versions.findForRuntime(1L, 200L)).thenReturn(Optional.of(version));
        when(version.payload()).thenReturn(definition);

        assertThatThrownBy(() -> new ReportAccessPolicy().requireDefinitionManagement(context, "report:definition:read"))
                .isInstanceOf(ReportingRuntimeException.class);
        var result = service.getLightweightForViewer(context, 700L);
        assertThat(result.workbookProjection()).isNotNull();
        var projection = canonicalJson.tree(result.workbookProjection());
        assertThat(projection.path("title").asText()).isEqualTo("Pinned report");
        assertThat(projection.has("parameters")).isFalse();
        assertThat(projection.has("datasets")).isFalse();
        verify(versions).findForRuntime(1L, 200L);
    }

    @Test
    void viewerAndRegionPagesKeepTwoAppsAndTenantsWithIdenticalSnapshotIdsSeparate() {
        for (long appId : List.of(1L, 2L)) {
            long tenantId = appId * 10L;
            SecurityContext scoped = scopedContext(appId, tenantId, 17L, Set.of(100L));
            ReportExecution execution = ReportExecution.queue(501L, appId, tenantId, 100L, 200L, 17L, 17L,
                    601L, "key", ReportTriggerType.API, new ReportParameterEnvelope(Map.of()),
                    digests.parameters(Map.of()), digests.dataScope(scoped), digests.securityContext(scoped),
                    "plan", NOW, 900L).start(601L, NOW).succeed(NOW);
            ReportRepeatRowResult row = new ReportRepeatRowResult(0, ReportScalar.text("row"),
                    Map.of("app", ReportScalar.number(Long.toString(appId))), Map.of());
            ReportSnapshotPayload payload = new ReportSnapshotPayload(Map.of("app", ReportScalar.number(Long.toString(appId))),
                    Map.of("region", new ReportRepeatRegionResult("region", List.of(row), List.of(), Map.of())), Map.of());
            byte[] encoded = canonicalJson.write(payload).getBytes(StandardCharsets.UTF_8);
            ReportSnapshotManifest manifest = new ReportSnapshotManifest(1, 501L, 100L, 200L, appId, tenantId,
                    "definition", "plan", execution.parameterDigest(), execution.dataScopeDigest(), execution.securityDigest(),
                    "compiler", NOW, ZoneId.of("UTC"), Locale.ENGLISH, Map.of(), Map.of(), Map.of("region", 1L), encoded.length);
            ReportResultSnapshot scopedSnapshot = ReportResultSnapshot.inline(701L, execution, manifest, payload, encoded, NOW, 100_000L);
            doReturn(Optional.of(scopedSnapshot)).when(snapshots).findById(appId, tenantId, 701L);
            doReturn(Optional.empty()).when(snapshots).findById(appId, 30L - tenantId, 701L);
            doReturn(Optional.of(execution.attachSnapshot(701L))).when(executions).findById(appId, tenantId, 501L);
            ReportVersion version = mock(ReportVersion.class);
            ReportDefinitionPayload definition = mock(ReportDefinitionPayload.class);
            when(versions.findForRuntime(appId, 200L)).thenReturn(Optional.of(version));
            when(version.payload()).thenReturn(definition);
            when(definition.presentation()).thenReturn(ReportPresentation.workbook());
            when(definition.title()).thenReturn("Pinned report");
            when(definition.workbook()).thenReturn(new ReportWorkbook(List.of()));
            when(definition.resultSlots()).thenReturn(List.of());
        }
        for (long appId : List.of(1L, 2L)) {
            SecurityContext scoped = scopedContext(appId, appId * 10L, 17L, Set.of(100L));
            assertThat(service.getLightweightForViewer(scoped, 701L).snapshotResult().payload().cellValues())
                    .containsEntry("app", ReportScalar.number(Long.toString(appId)));
            assertThat(service.pageRegion(scoped, 701L, "region", 1, 20).items()).singleElement()
                    .satisfies(row -> assertThat(row.sourceValues()).containsEntry("app", ReportScalar.number(Long.toString(appId))));
            assertThatThrownBy(() -> service.getLightweightForViewer(scopedContext(appId, 30L - appId * 10L,
                    17L, Set.of(100L)), 701L)).hasMessage("REPORT_NOT_FOUND");
        }
    }

    @Test
    void lightweightViewerKeepsInlineTableSchemaAndCountWithoutDetails() {
        ReportVersion version = mock(ReportVersion.class);
        ReportDefinitionPayload definition = mock(ReportDefinitionPayload.class);
        when(versions.findForRuntime(1L, 200L)).thenReturn(Optional.of(version));
        when(version.payload()).thenReturn(definition);
        when(definition.presentation()).thenReturn(ReportPresentation.workbook());
        when(definition.title()).thenReturn("Pinned report");
        when(definition.workbook()).thenReturn(new ReportWorkbook(List.of()));
        when(definition.resultSlots()).thenReturn(List.of());

        var result = service.getLightweightForViewer(context, 700L);

        ReportTable table = (ReportTable) result.snapshotResult().payload().slotResults().get("lines").value();
        assertThat(table.rows()).isEmpty();
        assertThat(table.rowCount()).isEqualTo(3);
        assertThat(table.columns()).containsExactly(new ReportColumn("amount", ReportValueType.NUMBER));
        assertThat(result.rendererSnapshot().createdAt()).isEqualTo(NOW);
        assertThat(service.getWithPayload(context, 700L).payload().slotResults().get("lines").value())
                .isEqualTo(snapshot.payload().slotResults().get("lines").value());
    }

    @Test
    void lightweightViewerAndRegionPagesRejectOtherAppTenantPrincipalAndChangedDataScope() {
        SecurityContext otherApp = scopedContext(2L, 10L, 17L, Set.of(100L));
        SecurityContext otherTenant = scopedContext(1L, 20L, 17L, Set.of(100L));
        for (SecurityContext denied : List.of(otherApp, otherTenant, context(18L, Set.of(100L)), context(17L, Set.of(101L)))) {
            assertThatThrownBy(() -> service.getLightweightForViewer(denied, 700L))
                    .isInstanceOf(ReportingRuntimeException.class);
            assertThatThrownBy(() -> service.pageRegion(denied, 700L, "lines", 1, 20))
                    .isInstanceOf(ReportingRuntimeException.class);
        }
    }

    @Test
    void pagesOnlyTheNamedTableSlotFromTheImmutablePayload() {
        ReportSlotPage page = service.pageTableSlot(context, 700L, "lines", 2, 2);

        assertThat(page.total()).isEqualTo(3);
        assertThat(page.items()).isEqualTo(List.of(row("3")));
    }

    @Test
    void anotherPrincipalCannotReadTheSnapshot() {
        assertThatThrownBy(() -> service.get(context(18L, Set.of(100L)), 700L))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessage("REPORT_FORBIDDEN");
    }

    @Test
    void changedDataScopeCannotReadTheSnapshot() {
        assertThatThrownBy(() -> service.get(context(17L, Set.of(101L)), 700L))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessage("REPORT_SECURITY_CONTEXT_CHANGED");
    }

    @Test
    void anExtremePageNumberReturnsAnEmptyPageWithoutIntegerOverflow() {
        ReportSlotPage page = service.pageTableSlot(context, 700L, "lines", Integer.MAX_VALUE, 100);

        assertThat(page.items()).isEmpty();
        assertThat(page.total()).isEqualTo(3);
    }

    @Test
    void inlineSnapshotEncodingRejectsPayloadsBeyondTheConfiguredCeiling() {
        InlineReportSnapshotStore store = new InlineReportSnapshotStore(canonicalJson);
        ReportSnapshotPayload payload = new ReportSnapshotPayload(
                Map.of("value", ReportScalar.text("too-large")), Map.of(), Map.of());

        assertThatThrownBy(() -> store.store(payload,
                new io.saasforge.reporting.application.port.ReportSnapshotStore.SnapshotWriteRequest(
                        1L, 10L, 700L, 1L, "report-snapshot-700")))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessage("REPORT_SNAPSHOT_INLINE_LIMIT_EXCEEDED");
    }

    @Test
    void reconstructsAuthorizedFileBackedPayloadForTheOrdinarySnapshotView() {
        ReportSnapshotAccessAuthorizer authorizer = mock(ReportSnapshotAccessAuthorizer.class);
        ReportSnapshotStore store = mock(ReportSnapshotStore.class);
        ReportResultSnapshot fileBacked = mock(ReportResultSnapshot.class);
        ReportExecution execution = mock(ReportExecution.class);
        ReportSnapshotPayload reconstructed = new ReportSnapshotPayload(
                Map.of("summary", ReportScalar.text("from-file")), Map.of(), Map.of());
        when(authorizer.authorizeView(context, 700L)).thenReturn(
                new ReportSnapshotAccessAuthorizer.AuthorizedSnapshot(fileBacked, execution));
        when(store.readPayload(fileBacked)).thenReturn(reconstructed);
        ReportSnapshotApplicationService fileService = new ReportSnapshotApplicationService(
                authorizer, versions, store);

        ReportSnapshotApplicationService.SnapshotResult result =
                fileService.getWithPayload(context, 700L);

        assertThat(result.snapshot()).isSameAs(fileBacked);
        assertThat(result.payload()).isSameAs(reconstructed);
        verify(authorizer).authorizeView(context, 700L);
        verify(store).readPayload(fileBacked);
    }

    @Test
    void rendererSnapshotViewHidesSecurityDigestsAndRawFileHandles() {
        ReportVersion version = mock(ReportVersion.class);
        ReportDefinitionPayload definition = mock(ReportDefinitionPayload.class);
        when(versions.findForRuntime(1L, 200L)).thenReturn(Optional.of(version));
        when(version.payload()).thenReturn(definition);
        when(definition.presentation()).thenReturn(ReportPresentation.custom(
                "operation_summary", "v1", canonicalJson.tree(Map.of())));

        ReportRendererSnapshotView view = service.getForRenderer(context, 700L);

        assertThat(view.snapshotId()).isEqualTo(700L);
        assertThat(view.presentation().viewType()).isEqualTo(ReportViewType.CUSTOM);
        assertThat(view.manifest().securityContextDigest()).isNull();
        assertThat(view.manifest().dataScopeDigest()).isNull();
        assertThat(view.manifest().externalPayloads()).singleElement().satisfies(payload ->
                assertThat(payload.fileCode()).isNull());
    }

    @Test
    void viewerSnapshotReadsTheAuthorizedPayloadOnceAndRetainsItsCreationTime() {
        ReportSnapshotAccessAuthorizer authorizer = mock(ReportSnapshotAccessAuthorizer.class);
        ReportSnapshotStore store = mock(ReportSnapshotStore.class);
        ReportVersion version = mock(ReportVersion.class);
        ReportDefinitionPayload definition = mock(ReportDefinitionPayload.class);
        ReportExecution execution = mock(ReportExecution.class);
        ReportSnapshotPayload payload = new ReportSnapshotPayload(Map.of(), Map.of(), Map.of());
        when(authorizer.authorizeView(context, 700L)).thenReturn(
                new ReportSnapshotAccessAuthorizer.AuthorizedSnapshot(snapshot, execution));
        when(store.readPayload(snapshot)).thenReturn(payload);
        when(versions.findForRuntime(1L, 200L)).thenReturn(Optional.of(version));
        when(version.payload()).thenReturn(definition);
        when(definition.presentation()).thenReturn(ReportPresentation.workbook());
        when(definition.title()).thenReturn("Pinned report");
        when(definition.workbook()).thenReturn(new ReportWorkbook(List.of()));
        when(definition.resultSlots()).thenReturn(List.of());
        ReportSnapshotApplicationService viewerService = new ReportSnapshotApplicationService(
                authorizer, versions, store);

        ReportSnapshotApplicationService.ViewerResult result = viewerService.getForViewer(context, 700L);

        assertThat(result.rendererSnapshot().createdAt()).isEqualTo(NOW);
        verify(authorizer).authorizeView(context, 700L);
        verify(store).readPayload(snapshot);
    }

    private static ReportRow row(String amount) {
        return new ReportRow(Map.of("amount", ReportScalar.number(amount)));
    }

    private static SecurityContext context(Long principalId, Set<Long> orgIds) {
        return scopedContext(1L, 10L, principalId, orgIds);
    }

    private static SecurityContext scopedContext(Long appId, Long tenantId, Long principalId, Set<Long> orgIds) {
        return new SecurityContext(
                new TenantContext(tenantId, "tenant-" + tenantId, "BUSINESS", "Tenant", 1),
                new AppContext(appId, "app-" + appId, "App", 1), Set.of(tenantId),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, principalId, "User", "INTERNAL"),
                Set.of("REPORT_VIEWER"),
                Set.of("report:snapshot:view", "report:definition:read"), List.of(),
                100L, orgIds, Set.of(), "trace", AuthenticationMethod.BEARER, 99L);
    }
}
