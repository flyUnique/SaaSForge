package io.saasforge.reporting.application.share;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.event.model.EventContext;
import io.saasforge.reporting.adapter.persistence.FileBackedReportSnapshotStore;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportSecurityDigests;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.execution.ReportRendererSnapshotView;
import io.saasforge.reporting.application.execution.ReportRegionPage;
import io.saasforge.reporting.application.execution.ReportSlotPage;
import io.saasforge.reporting.application.execution.ReportSnapshotAccessAuthorizer;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportFilePort;
import io.saasforge.reporting.application.port.ReportNotificationPort;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportShareLinkPort;
import io.saasforge.reporting.application.port.ReportSnapshotStore;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.port.ReportingNotificationEvent;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportSlotType;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportVersionAudit;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.reporting.domain.definition.ReportValidationResult;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportParameterEnvelope;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportRepeatGroupResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRegionResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRowResult;
import io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayload;
import io.saasforge.reporting.domain.execution.ReportSnapshotManifest;
import io.saasforge.reporting.domain.execution.ReportSnapshotPayload;
import io.saasforge.reporting.domain.execution.ReportSlotResult;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.formula.ReportColumn;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportTable;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.reporting.domain.share.ReportSnapshotShareStatus;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ReportSnapshotShareApplicationServiceTest {

    private static final Long APP_ID = 1L;
    private static final Long TENANT_ID = 10L;
    private static final Long SNAPSHOT_ID = 401L;
    private static final Long REPORT_ID = 100L;
    private static final Long VERSION_ID = 201L;
    private static final Long EXECUTION_ID = 300L;
    private static final Instant NOW = Instant.parse("2026-08-21T08:00:00Z");
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final ReportCanonicalJson CANONICAL_JSON = new ReportCanonicalJson();

    private final ReportResultSnapshotRepository snapshots = mock(ReportResultSnapshotRepository.class);
    private final ReportExecutionRepository executions = mock(ReportExecutionRepository.class);
    private final ReportShareLinkPort links = mock(ReportShareLinkPort.class);
    private final ReportSnapshotStore snapshotStore = mock(ReportSnapshotStore.class);
    private final ReportVersionRepository versions = mock(ReportVersionRepository.class);
    private final ReportSecurityDigests digests = new ReportSecurityDigests(CANONICAL_JSON);
    private final ReportSnapshotAccessAuthorizer authorizer = new ReportSnapshotAccessAuthorizer(
            new ReportAccessPolicy(), executions, snapshots, digests);
    private final ReportSnapshotShareApplicationService service = new ReportSnapshotShareApplicationService(
            new ReportAccessPolicy(),
            authorizer,
            snapshots,
            links,
            snapshotStore,
            versions,
            Clock.fixed(NOW, ZoneId.of("UTC")),
            ReportNotificationPort.noop());

    @BeforeEach
    void stubSnapshot() {
        SecurityContext context = shareContext();
        ReportResultSnapshot value = snapshot(List.of());
        when(snapshots.findById(APP_ID, TENANT_ID, SNAPSHOT_ID)).thenReturn(Optional.of(value));
        when(executions.findById(APP_ID, TENANT_ID, EXECUTION_ID))
                .thenReturn(Optional.of(execution(context, 9001L)));
        ReportVersion defaultVersion = workbookVersion();
        when(versions.findById(APP_ID, VERSION_ID)).thenReturn(Optional.of(defaultVersion));
    }

    @Test
    void createWritesOnlyResourceShareLinkAndPublishesNotificationWithoutToken() {
        RecordingReportNotificationPort notifications = new RecordingReportNotificationPort();
        ReportSnapshotShareApplicationService notifyingService = new ReportSnapshotShareApplicationService(
                new ReportAccessPolicy(),
                authorizer,
                snapshots,
                links,
                snapshotStore,
                versions,
                Clock.fixed(NOW, ZoneId.of("UTC")),
                notifications);
        when(links.create(any(), any())).thenAnswer(invocation -> {
            ReportShareLinkPort.CreateReportShareLinkRequest request = invocation.getArgument(1);
            return new ReportShareLinkPort.CreatedReportShareLink(
                    701L,
                    "raw-token",
                    request.shareCode(),
                    ReportSnapshotShareStatus.ACTIVE,
                    request.expiresAt(),
                    request.allowedViewType(),
                    request.allowExport(),
                    0L);
        });

        ReportSnapshotShareApplicationService.ShareView created = notifyingService.create(
                shareContext(),
                new CreateReportSnapshotShareCommand(SNAPSHOT_ID, null, null));

        assertThat(created.id()).isEqualTo(701L);
        assertThat(created.snapshotId()).isEqualTo(SNAPSHOT_ID);
        assertThat(created.token()).isEqualTo("raw-token");
        assertThat(created.expiresAt()).isEqualTo(NOW.plus(java.time.Duration.ofDays(7)));
        assertThat(created.allowedViewType()).isEqualTo(ReportViewType.WORKBOOK);
        assertThat(created.versionNo()).isZero();

        ArgumentCaptor<ReportShareLinkPort.CreateReportShareLinkRequest> linkRequest =
                ArgumentCaptor.forClass(ReportShareLinkPort.CreateReportShareLinkRequest.class);
        verify(links).create(any(), linkRequest.capture());
        assertThat(linkRequest.getValue().resourceCode()).isEqualTo(SNAPSHOT_ID.toString());
        assertThat(linkRequest.getValue().reportDefinitionId()).isEqualTo(REPORT_ID);
        assertThat(linkRequest.getValue().reportVersionId()).isEqualTo(VERSION_ID);
        assertThat(linkRequest.getValue().shareCode()).isEqualTo("RS-" + SNAPSHOT_ID);
        assertThat(linkRequest.getValue().allowedViewType()).isEqualTo(ReportViewType.WORKBOOK);
        assertThat(linkRequest.getValue().allowExport()).isFalse();

        assertThat(notifications.events).hasSize(1);
        assertThat(notifications.events.getFirst().eventType()).isEqualTo("report.share.created");
        assertThat(notifications.events.getFirst().payload())
                .containsEntry("shareId", 701L)
                .containsEntry("snapshotId", SNAPSHOT_ID)
                .containsEntry("createdBy", 9001L)
                .containsEntry("traceId", "trace-share")
                .doesNotContainKeys("token", "shareToken", "fileCode", "fileUrl", "parameters", "rows", "sql");
    }

    @Test
    void customCreateDerivesPublishedViewTypeAndImmediatelyResolvesItsToken() {
        AtomicReference<ReportShareLinkPort.CreateReportShareLinkRequest> createdRequest = new AtomicReference<>();
        ReportVersion customVersion = version(customPresentation());
        when(versions.findById(APP_ID, VERSION_ID)).thenReturn(Optional.of(customVersion));
        when(links.create(any(), any())).thenAnswer(invocation -> {
            ReportShareLinkPort.CreateReportShareLinkRequest request = invocation.getArgument(1);
            createdRequest.set(request);
            return new ReportShareLinkPort.CreatedReportShareLink(
                    701L,
                    "custom-token",
                    request.shareCode(),
                    ReportSnapshotShareStatus.ACTIVE,
                    request.expiresAt(),
                    request.allowedViewType(),
                    request.allowExport(),
                    0L);
        });
        when(links.resolve("custom-token")).thenAnswer(invocation -> resolvedLink(
                createdRequest.get().allowedViewType(),
                createdRequest.get().reportDefinitionId(),
                createdRequest.get().reportVersionId()));
        when(snapshotStore.readViewerPayload(any())).thenReturn(payload());

        ReportSnapshotShareApplicationService.ShareView created = service.create(
                shareContext(),
                new CreateReportSnapshotShareCommand(SNAPSHOT_ID, null, null));
        ReportSnapshotShareApplicationService.SharedReportSnapshotView resolved =
                service.resolvePublicViewer(created.token());

        assertThat(created.allowedViewType()).isEqualTo(ReportViewType.CUSTOM);
        assertThat(createdRequest.get().allowedViewType()).isEqualTo(ReportViewType.CUSTOM);
        assertThat(resolved.snapshot().presentation().viewType()).isEqualTo(ReportViewType.CUSTOM);
        assertThat(resolved.workbookProjection()).isNull();
    }

    @Test
    void createRejectsAnAllowedViewTypeThatConflictsWithThePublishedSnapshotVersion() {
        ReportVersion customVersion = version(customPresentation());
        when(versions.findById(APP_ID, VERSION_ID)).thenReturn(Optional.of(customVersion));

        assertThatThrownBy(() -> service.create(
                shareContext(),
                new CreateReportSnapshotShareCommand(SNAPSHOT_ID, null, ReportViewType.WORKBOOK)))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessageContaining("REPORT_SHARE_VIEW_TYPE_MISMATCH");

        verify(links, never()).create(any(), any());
    }

    @Test
    void createRejectsASnapshotWhoseTrustedVersionIsNotPublished() {
        ReportVersion draftVersion = version(customPresentation(), ReportVersionStatus.DRAFT);
        when(versions.findById(APP_ID, VERSION_ID)).thenReturn(Optional.of(draftVersion));

        assertThatThrownBy(() -> service.create(
                shareContext(),
                new CreateReportSnapshotShareCommand(SNAPSHOT_ID, null, null)))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessageContaining("REPORT_NOT_FOUND");

        verify(links, never()).create(any(), any());
    }

    @Test
    void listReadsResourceShareLinksInsteadOfLegacyShareRows() {
        when(links.pageByResource(any(), eq(new ReportShareLinkPort.ShareLinkResourceQuery(
                SNAPSHOT_ID.toString(), 20, 0L)))).thenReturn(new ReportShareLinkPort.ShareLinkPage(
                List.of(linkView(702L, ReportSnapshotShareStatus.REVOKED, ReportViewType.CUSTOM, 3L)),
                37L));

        ReportSnapshotShareApplicationService.SharePage page = service.list(shareContext(), SNAPSHOT_ID, 20, 0L);

        assertThat(page.total()).isEqualTo(37L);
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().id()).isEqualTo(702L);
        assertThat(page.items().getFirst().status()).isEqualTo(ReportSnapshotShareStatus.REVOKED);
        assertThat(page.items().getFirst().allowedViewType()).isEqualTo(ReportViewType.CUSTOM);
    }

    @Test
    void revokeRevokesResourceShareLinkWithoutWritingLegacyShareRow() {
        when(links.findByResource(any(), eq(SNAPSHOT_ID.toString()), eq(701L)))
                .thenReturn(Optional.of(linkView(701L, ReportSnapshotShareStatus.ACTIVE, ReportViewType.WORKBOOK, 2L)));

        ReportSnapshotShareApplicationService.ShareView revoked = service.revoke(
                shareContext(),
                SNAPSHOT_ID,
                701L,
                2L);

        assertThat(revoked.id()).isEqualTo(701L);
        assertThat(revoked.status()).isEqualTo(ReportSnapshotShareStatus.REVOKED);
        assertThat(revoked.versionNo()).isEqualTo(3L);
        verify(links).revoke(any(), eq(701L), eq(2L));
    }

    @Test
    void publicResolveUsesShareLinkPayloadAndDoesNotReadLegacyShareRows() {
        ReportSnapshotExternalPayload externalPayload = new ReportSnapshotExternalPayload("details", io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayloadKind.SLOT, "private-file-code", "application/json", 12L, 512L, "checksum", 0L);
        when(links.resolve("public-token")).thenReturn(resolvedLink(ReportViewType.CUSTOM, REPORT_ID, VERSION_ID));
        ReportResultSnapshot value = snapshot(List.of(externalPayload));
        ReportVersion publishedVersion = version(customPresentation());
        when(snapshots.findById(APP_ID, TENANT_ID, SNAPSHOT_ID)).thenReturn(Optional.of(value));
        when(snapshotStore.readViewerPayload(any())).thenReturn(payload());
        when(versions.findById(APP_ID, VERSION_ID)).thenReturn(Optional.of(publishedVersion));

        ReportSnapshotShareApplicationService.SharedReportSnapshotView view =
                service.resolvePublicViewer("public-token");

        assertThat(view.token()).isNull();
        assertThat(view.snapshot().manifest().securityContextDigest()).isNull();
        assertThat(view.snapshot().manifest().dataScopeDigest()).isNull();
        assertThat(view.snapshot().manifest().datasetExecutionStamps()).isEmpty();
        assertThat(view.snapshot().manifest().externalPayloads()).hasSize(1);
        assertThat(view.snapshot().manifest().externalPayloads().getFirst().fileCode()).isNull();
        assertThat(view.snapshot().presentation().viewType()).isEqualTo(ReportViewType.CUSTOM);
    }

    @Test
    void publicWorkbookResolveExposesOnlyWorkbookProjectionAndRealRegionResults() {
        when(links.resolve("public-token")).thenReturn(resolvedLink(ReportViewType.WORKBOOK, REPORT_ID, VERSION_ID));
        ReportResultSnapshot publicSnapshot = snapshot(List.of(
                new ReportSnapshotExternalPayload("details", io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayloadKind.SLOT, "private-file-code", "application/json", 12L, 512L, "checksum", 0L)));
        ReportVersion publishedVersion = workbookVersion();
        when(snapshots.findById(APP_ID, TENANT_ID, SNAPSHOT_ID)).thenReturn(Optional.of(publicSnapshot));
        when(snapshotStore.readViewerPayload(any())).thenReturn(payloadWithRegion());
        when(versions.findById(APP_ID, VERSION_ID)).thenReturn(Optional.of(publishedVersion));

        ReportSnapshotShareApplicationService.SharedReportSnapshotView view =
                service.resolvePublicViewer("public-token");

        assertThat(view.workbookProjection()).isNotNull();
        assertThat(view.workbookProjection().title()).isEqualTo("Shared report");
        assertThat(view.workbookProjection().workbook().sheets()).extracting("sheetKey")
                .containsExactly("summary");
        assertThat(view.workbookProjection().resultSlots()).extracting("slotKey")
                .containsExactly("total");
        assertThat(view.regionResults()).containsKey("details");
        assertThat(view.snapshot().manifest().securityContextDigest()).isNull();
        assertThat(view.snapshot().manifest().dataScopeDigest()).isNull();
        assertThat(view.snapshot().manifest().externalPayloads().getFirst().fileCode()).isNull();
    }

    @Test
    void publicCustomResolveDoesNotExposeWorkbookProjection() {
        ReportVersion publishedVersion = version(customPresentation());
        when(links.resolve("public-token")).thenReturn(resolvedLink(ReportViewType.CUSTOM, REPORT_ID, VERSION_ID));
        when(snapshotStore.readViewerPayload(any())).thenReturn(payloadWithRegion());
        when(versions.findById(APP_ID, VERSION_ID)).thenReturn(Optional.of(publishedVersion));

        ReportSnapshotShareApplicationService.SharedReportSnapshotView view =
                service.resolvePublicViewer("public-token");

        assertThat(view.workbookProjection()).isNull();
        assertThat(view.regionResults()).containsKey("details");
    }

    @Test
    void publicResolveRejectsSharePayloadSnapshotMismatchBeforeReadingPayload() {
        when(links.resolve("public-token")).thenReturn(resolvedLink(ReportViewType.WORKBOOK, 999L, VERSION_ID));

        assertThatThrownBy(() -> service.resolvePublicViewer("public-token"))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessageContaining("REPORT_NOT_FOUND");

        when(links.resolve("public-token")).thenReturn(resolvedLink(ReportViewType.WORKBOOK, REPORT_ID, 999L));

        assertThatThrownBy(() -> service.resolvePublicViewer("public-token"))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessageContaining("REPORT_NOT_FOUND");

        verify(snapshotStore, never()).readPayload(any());
    }

    @Test
    void publicResolveRejectsDraftVersionsBeforeReadingSnapshotPayload() {
        when(links.resolve("public-token")).thenReturn(resolvedLink(ReportViewType.CUSTOM, REPORT_ID, VERSION_ID));
        when(versions.findById(APP_ID, VERSION_ID)).thenReturn(Optional.of(
                version(customPresentation(), ReportVersionStatus.DRAFT)));

        assertThatThrownBy(() -> service.resolvePublicViewer("public-token"))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessageContaining("REPORT_NOT_FOUND");

        verify(snapshotStore, never()).readPayload(any());
    }

    @Test
    void publicSlotRejectsArchivedVersionsBeforePagingSnapshotPayload() {
        when(links.resolve("public-token")).thenReturn(resolvedLink(ReportViewType.WORKBOOK, REPORT_ID, VERSION_ID));
        when(versions.findById(APP_ID, VERSION_ID)).thenReturn(Optional.of(
                version(ReportPresentation.workbook(), ReportVersionStatus.ARCHIVED)));

        assertThatThrownBy(() -> service.pagePublicSlot("public-token", "details", 1, 50))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessageContaining("REPORT_NOT_FOUND");

        verify(snapshotStore, never()).pageTable(any(), any(), anyInt(), anyInt());
    }

    @Test
    void publicSlotCapsPageSizeAndReturnsRowsForMatchingGrant() {
        assertThatThrownBy(() -> service.pagePublicSlot("public-token", "details", 1, 101))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessageContaining("REPORT_INVALID_REQUEST");
        verifyNoInteractions(links);

        ReportRow row = new ReportRow(Map.of("amount", ReportScalar.number("12.50")));
        ReportVersion publishedVersion = version(ReportPresentation.workbook());
        when(links.resolve("public-token")).thenReturn(resolvedLink(ReportViewType.WORKBOOK, REPORT_ID, VERSION_ID));
        when(versions.findById(APP_ID, VERSION_ID)).thenReturn(Optional.of(publishedVersion));
        when(snapshotStore.pageTable(any(), eq("details"), eq(2), eq(100)))
                .thenReturn(new ReportSlotPage(List.of(row), 101L, 2, 100));

        ReportSlotPage page = service.pagePublicSlot("public-token", "details", 2, 100);

        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst()).isSameAs(row);
        assertThat(page.total()).isEqualTo(101L);
    }

    @Test
    void publicViewerReadsNoDetailFilesAndPagesReadOnlyTheirChunks() {
        ScopedFiles files = new ScopedFiles();
        FileBackedReportSnapshotStore store = new FileBackedReportSnapshotStore(CANONICAL_JSON, files);
        ReportSnapshotPayload payload = groupedPayload(20_005, "App one");
        ReportResultSnapshot snapshot = chunkedSnapshot(store, APP_ID, TENANT_ID, payload);
        when(snapshots.findById(APP_ID, TENANT_ID, SNAPSHOT_ID)).thenReturn(Optional.of(snapshot));
        when(links.resolve("public-token")).thenReturn(resolvedLink(ReportViewType.WORKBOOK, REPORT_ID, VERSION_ID));
        ReportSnapshotShareApplicationService publicService = publicService(store);

        var viewer = publicService.resolvePublicViewer("public-token");

        assertThat(files.reads).isEmpty();
        assertThat(viewer.snapshot().cellValues()).containsEntry("title", ReportScalar.text("App one"));
        ReportTable table = (ReportTable) viewer.snapshot().inlineSlots().get("table").value();
        assertThat(table.rows()).isEmpty();
        assertThat(table.columns()).containsExactly(new ReportColumn("amount", ReportValueType.NUMBER));
        assertThat(table.rowCount()).isEqualTo(20_005);
        ReportRepeatRegionResult region = viewer.regionResults().get("details");
        assertThat(region.rows()).isEmpty();
        assertThat(region.totalRows()).isEqualTo(20_005);
        assertThat(region.groups()).singleElement().satisfies(group -> {
            assertThat(group.rows()).isEmpty();
            assertThat(group.rowCount()).isEqualTo(20_005);
            assertThat(group.groupValue()).isEqualTo(ReportScalar.text("App one"));
            assertThat(group.aggregates()).containsEntry("total", ReportScalar.number("20005"));
        });
        assertThat(viewer.workbookProjection()).isNotNull();
        assertThat(viewer.snapshot().manifest().datasetExecutionStamps()).isEmpty();
        assertThat(viewer.snapshot().manifest().securityContextDigest()).isNull();
        assertThat(viewer.snapshot().manifest().externalPayloads()).allSatisfy(file -> assertThat(file.fileCode()).isNull());

        var page = publicService.pagePublicSlot("public-token", "table", 101, 100);
        assertThat(page.total()).isEqualTo(20_005);
        assertThat(page.items()).hasSize(100);
        assertThat(files.reads).hasSize(1);

    }

    @Test
    void publicRegionPageReadsOnlyOverlappingChunksAndRejectsKeysOutsideTheSharedManifest() {
        ScopedFiles files = new ScopedFiles();
        FileBackedReportSnapshotStore store = new FileBackedReportSnapshotStore(CANONICAL_JSON, files);
        ReportResultSnapshot snapshot = chunkedSnapshot(store, APP_ID, TENANT_ID, groupedPayload(20_005, "one"));
        when(snapshots.findById(APP_ID, TENANT_ID, SNAPSHOT_ID)).thenReturn(Optional.of(snapshot));
        when(links.resolve("public-token")).thenReturn(resolvedLink(ReportViewType.WORKBOOK, REPORT_ID, VERSION_ID));
        ReportSnapshotShareApplicationService publicService = publicService(store);

        ReportRegionPage page = publicService.pagePublicRegion("public-token", "details", 3334, 3);

        assertThat(page.total()).isEqualTo(20_005);
        assertThat(page.items()).extracting(ReportRepeatRowResult::rowIndex).containsExactly(9999, 10000, 10001);
        List<String> expectedFiles = snapshot.manifest().externalPayloads().stream()
                .filter(file -> file.slotKey().equals("details") && file.rowOffset() < 20_000)
                .map(ReportSnapshotExternalPayload::fileCode).toList();
        assertThat(files.reads).extracting(ReportFilePort.ReadRequest::fileCode).containsExactlyElementsOf(expectedFiles);
        files.reads.clear();
        assertThatThrownBy(() -> publicService.pagePublicRegion("public-token", "unshared-region", 1, 20))
                .hasMessage("REPORT_NOT_FOUND");
        assertThat(files.reads).isEmpty();
    }

    @Test
    void publicViewerAndRegionPagingKeepSameSnapshotIdsIsolatedAcrossTwoAppsAndTenants() {
        ScopedFiles files = new ScopedFiles();
        FileBackedReportSnapshotStore store = new FileBackedReportSnapshotStore(CANONICAL_JSON, files);
        ReportResultSnapshot first = chunkedSnapshot(store, APP_ID, TENANT_ID, groupedPayload(2, "first"));
        ReportResultSnapshot second = chunkedSnapshot(store, 2L, 20L, groupedPayload(2, "second"));
        when(snapshots.findById(APP_ID, TENANT_ID, SNAPSHOT_ID)).thenReturn(Optional.of(first));
        when(snapshots.findById(2L, 20L, SNAPSHOT_ID)).thenReturn(Optional.of(second));
        ReportVersion workbook = workbookVersion();
        ReportVersion otherAppVersion = new ReportVersion(VERSION_ID, 2L, REPORT_ID, workbook.revisionNo(),
                workbook.status(), workbook.payload(), workbook.currentDefinitionContentDigest(), workbook.validation(),
                workbook.audit(), workbook.versionNo());
        when(versions.findById(2L, VERSION_ID)).thenReturn(Optional.of(otherAppVersion));
        when(links.resolve("first-token")).thenReturn(scopedLink(APP_ID, TENANT_ID, NOW.plusSeconds(60)));
        when(links.resolve("second-token")).thenReturn(scopedLink(2L, 20L, NOW.plusSeconds(60)));
        ReportSnapshotShareApplicationService publicService = publicService(store);

        assertThat(publicService.resolvePublicViewer("first-token").snapshot().cellValues())
                .containsEntry("title", ReportScalar.text("first"));
        assertThat(publicService.resolvePublicViewer("second-token").snapshot().cellValues())
                .containsEntry("title", ReportScalar.text("second"));
        assertThat(files.reads).isEmpty();
        assertThat(publicService.pagePublicRegion("first-token", "details", 1, 20).items().getFirst().sourceValues())
                .containsEntry("owner", ReportScalar.text("first"));
        assertThat(publicService.pagePublicRegion("second-token", "details", 1, 20).items().getFirst().sourceValues())
                .containsEntry("owner", ReportScalar.text("second"));
        assertThat(files.reads).extracting(ReportFilePort.ReadRequest::tenantId).containsExactly(10L, 20L);
        verify(versions, times(2)).findById(2L, VERSION_ID);
    }

    @Test
    void publicViewerForCustomSharesDoesNotExposeAWorkbookDefinition() {
        ScopedFiles files = new ScopedFiles();
        FileBackedReportSnapshotStore store = new FileBackedReportSnapshotStore(CANONICAL_JSON, files);
        ReportResultSnapshot snapshot = chunkedSnapshot(store, APP_ID, TENANT_ID, groupedPayload(2, "custom"));
        ReportVersion customVersion = version(customPresentation());
        when(snapshots.findById(APP_ID, TENANT_ID, SNAPSHOT_ID)).thenReturn(Optional.of(snapshot));
        when(versions.findById(APP_ID, VERSION_ID)).thenReturn(Optional.of(customVersion));
        when(links.resolve("public-token")).thenReturn(resolvedLink(ReportViewType.CUSTOM, REPORT_ID, VERSION_ID));

        var viewer = publicService(store).resolvePublicViewer("public-token");

        assertThat(viewer.workbookProjection()).isNull();
        assertThat(viewer.regionResults().get("details").rows()).isEmpty();
        assertThat(viewer.regionResults().get("details").rowCount()).isEqualTo(2);
        assertThat(files.reads).isEmpty();
    }

    @Test
    void publicViewerAndRegionPageRejectRevokedExpiredAndCrossScopeGrantsBeforeReadingData() {
        when(links.resolve("revoked")).thenThrow(new IllegalStateException("share link is unavailable"));
        when(links.resolve("expired")).thenReturn(scopedLink(APP_ID, TENANT_ID, NOW));
        when(links.resolve("cross-app")).thenReturn(scopedLink(2L, TENANT_ID, NOW.plusSeconds(60)));
        when(links.resolve("cross-tenant")).thenReturn(scopedLink(APP_ID, 20L, NOW.plusSeconds(60)));
        ReportResultSnapshot wrongScope = snapshot(List.of());
        when(snapshots.findById(2L, TENANT_ID, SNAPSHOT_ID)).thenReturn(Optional.of(wrongScope));
        when(snapshots.findById(APP_ID, 20L, SNAPSHOT_ID)).thenReturn(Optional.of(wrongScope));
        when(links.resolve("wrong-version")).thenReturn(resolvedLink(ReportViewType.WORKBOOK, REPORT_ID, 999L));
        when(links.resolve("wrong-view")).thenReturn(resolvedLink(ReportViewType.CUSTOM, REPORT_ID, VERSION_ID));

        for (String token : List.of("revoked", "expired", "cross-app", "cross-tenant", "wrong-version", "wrong-view")) {
            assertThatThrownBy(() -> service.resolvePublicViewer(token)).as(token).hasMessage("REPORT_NOT_FOUND");
            assertThatThrownBy(() -> service.pagePublicRegion(token, "details", 1, 20)).as(token)
                    .hasMessage("REPORT_NOT_FOUND");
        }
        verifyNoInteractions(snapshotStore);
    }

    @Test
    void publicRegionPageRejectsInvalidBoundsBeforeResolvingTheToken() {
        for (int[] bounds : List.of(new int[]{0, 20}, new int[]{1, 0}, new int[]{1, 101})) {
            assertThatThrownBy(() -> service.pagePublicRegion("public-token", "details", bounds[0], bounds[1]))
                    .hasMessage("REPORT_INVALID_REQUEST");
        }
        verifyNoInteractions(links, snapshotStore);
    }

    private ReportSnapshotShareApplicationService publicService(ReportSnapshotStore store) {
        return new ReportSnapshotShareApplicationService(new ReportAccessPolicy(), authorizer, snapshots, links,
                store, versions, Clock.fixed(NOW, ZoneId.of("UTC")), ReportNotificationPort.noop());
    }

    private static ReportSnapshotPayload groupedPayload(int count, String owner) {
        List<ReportRepeatRowResult> rows = IntStream.range(0, count).mapToObj(index -> new ReportRepeatRowResult(
                index, ReportScalar.number(Integer.toString(index)),
                Map.of("owner", ReportScalar.text(owner), "amount", ReportScalar.number("1")), Map.of())).toList();
        Map<String, ReportScalar> aggregates = Map.of("total", ReportScalar.number(Integer.toString(count)));
        return new ReportSnapshotPayload(Map.of("title", ReportScalar.text(owner)),
                Map.of("details", new ReportRepeatRegionResult("details", rows,
                        List.of(new ReportRepeatGroupResult(ReportScalar.text(owner), rows, aggregates)), aggregates)),
                Map.of("table", new ReportSlotResult("table", ReportSlotType.TABLE,
                        new ReportTable(List.of(new ReportColumn("amount", ReportValueType.NUMBER)), rows.stream()
                                .map(row -> new ReportRow(Map.of("amount", row.sourceValues().get("amount")))).toList()))));
    }

    private static ReportResultSnapshot chunkedSnapshot(FileBackedReportSnapshotStore store, Long appId, Long tenantId,
                                                        ReportSnapshotPayload payload) {
        var stored = store.store(payload, new ReportSnapshotStore.SnapshotWriteRequest(appId, tenantId, SNAPSHOT_ID,
                1L, "snapshot"));
        var retained = CANONICAL_JSON.read(CANONICAL_JSON.readTree(
                new String(stored.encodedManifestPayload(), StandardCharsets.UTF_8)), ReportSnapshotPayload.class);
        ReportExecution execution = ReportExecution.queue(EXECUTION_ID, appId, tenantId, REPORT_ID, VERSION_ID,
                9001L, 9001L, 7001L, "snapshot-share-test", ReportTriggerType.API,
                new ReportParameterEnvelope(Map.of()), "parameters", "scope", "security",
                "plan", NOW, 900L).start(7001L, NOW).succeed(NOW);
        ReportSnapshotManifest manifest = new ReportSnapshotManifest(1, EXECUTION_ID, REPORT_ID, VERSION_ID, appId,
                tenantId, "definition", "plan", "parameters", "scope", "security", "compiler", NOW,
                ZoneId.of("UTC"), Locale.US, Map.of("sensitive", "query-digest"),
                Map.of("table", List.of("amount")), Map.of("details", (long) payload.regionResults().get("details").totalRows()),
                stored.externalPayloads(), retained, stored.encodedPayloadBytes());
        return ReportResultSnapshot.fileBacked(SNAPSHOT_ID, execution, manifest, stored.payloadDigest(), NOW);
    }

    private static ReportShareLinkPort.ResolvedReportShareLink scopedLink(Long appId, Long tenantId, Instant expiresAt) {
        return new ReportShareLinkPort.ResolvedReportShareLink(701L, appId, tenantId, SNAPSHOT_ID.toString(), REPORT_ID,
                VERSION_ID, "RS-" + SNAPSHOT_ID, expiresAt, ReportViewType.WORKBOOK, false, 9001L);
    }

    private static final class ScopedFiles implements ReportFilePort {
        private final Map<String, byte[]> bytes = new LinkedHashMap<>();
        private final List<ReadRequest> reads = new ArrayList<>();

        @Override
        public StoredFile save(WriteRequest request) {
            String fileCode = "FILE-" + bytes.size();
            bytes.put(request.tenantId() + ":" + fileCode, request.bytes());
            return new StoredFile(fileCode, request.contentType(), request.bytes().length, request.checksumSha256());
        }

        @Override
        public void deleteSnapshotPayload(DeleteRequest request) {
            throw new UnsupportedOperationException("retention is outside this file fixture");
        }

        @Override
        public byte[] read(ReadRequest request) {
            reads.add(request);
            return bytes.get(request.tenantId() + ":" + request.fileCode()).clone();
        }
    }

    private static ReportShareLinkPort.ResolvedReportShareLink resolvedLink(
            ReportViewType allowedViewType,
            Long reportDefinitionId,
            Long reportVersionId
    ) {
        return new ReportShareLinkPort.ResolvedReportShareLink(
                701L,
                APP_ID,
                TENANT_ID,
                SNAPSHOT_ID.toString(),
                reportDefinitionId,
                reportVersionId,
                "RS-" + SNAPSHOT_ID,
                NOW.plusSeconds(3600),
                allowedViewType,
                false,
                9001L);
    }

    private static ReportShareLinkPort.ReportShareLinkView linkView(
            Long shareLinkId,
            ReportSnapshotShareStatus status,
            ReportViewType allowedViewType,
            Long versionNo
    ) {
        return new ReportShareLinkPort.ReportShareLinkView(
                shareLinkId,
                SNAPSHOT_ID.toString(),
                REPORT_ID,
                VERSION_ID,
                "RS-" + SNAPSHOT_ID,
                status,
                NOW.plusSeconds(3600),
                allowedViewType,
                false,
                9001L,
                status == ReportSnapshotShareStatus.REVOKED ? 9002L : null,
                NOW,
                NOW,
                status == ReportSnapshotShareStatus.REVOKED ? NOW.plusSeconds(1) : null,
                versionNo);
    }

    private static SecurityContext context(String... permissions) {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant-10", "PLATFORM", "Tenant 10", 1L),
                new AppContext(APP_ID, "platform", "Platform Console", 0L),
                Set.of(TENANT_ID),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 9001L, "User", "INTERNAL"),
                Set.of(),
                Set.of(permissions),
                List.of(new SecurityDataScope("reporting", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-share",
                AuthenticationMethod.BEARER,
                9901L
        );
    }

    private static SecurityContext shareContext() {
        return context(
                ReportingPermissionCodes.SNAPSHOT_VIEW,
                ReportingPermissionCodes.SNAPSHOT_SHARE,
                ReportingPermissionCodes.DEFINITION_READ);
    }

    private static ReportResultSnapshot snapshot(List<ReportSnapshotExternalPayload> externalPayloads) {
        ReportResultSnapshot snapshot = mock(ReportResultSnapshot.class);
        when(snapshot.id()).thenReturn(SNAPSHOT_ID);
        when(snapshot.sourceAppId()).thenReturn(APP_ID);
        when(snapshot.tenantId()).thenReturn(TENANT_ID);
        when(snapshot.executionId()).thenReturn(EXECUTION_ID);
        when(snapshot.reportDefinitionId()).thenReturn(REPORT_ID);
        when(snapshot.reportVersionId()).thenReturn(VERSION_ID);
        when(snapshot.createdAt()).thenReturn(NOW);
        when(snapshot.manifest()).thenReturn(new ReportSnapshotManifest(
                1,
                EXECUTION_ID,
                REPORT_ID,
                VERSION_ID,
                APP_ID,
                TENANT_ID,
                "definition-digest",
                "compiled-plan-digest",
                "parameter-digest",
                "data-scope-digest",
                "security-digest",
                "report-compiler-v1",
                NOW,
                ZoneId.of("UTC"),
                Locale.US,
                Map.of("sales", "query-digest"),
                Map.of("details", List.of("amount")),
                Map.of(),
                externalPayloads,
                512L
        ));
        return snapshot;
    }

    private ReportExecution execution(SecurityContext context, Long executionPrincipalId) {
        return ReportExecution.queue(
                EXECUTION_ID,
                APP_ID,
                TENANT_ID,
                REPORT_ID,
                VERSION_ID,
                9001L,
                executionPrincipalId,
                7001L,
                "execution-key",
                ReportTriggerType.API,
                new ReportParameterEnvelope(Map.of()),
                digests.parameters(Map.of()),
                digests.dataScope(context),
                digests.securityContext(context),
                "compiled-plan-digest",
                NOW
        , 900L).start(7001L, NOW).succeed(NOW).attachSnapshot(SNAPSHOT_ID);
    }

    private static ReportSnapshotPayload payload() {
        ReportTable table = new ReportTable(
                List.of(new ReportColumn("amount", ReportValueType.NUMBER)),
                List.of(new ReportRow(Map.of("amount", ReportScalar.number("12.50")))));
        return new ReportSnapshotPayload(
                Map.of("total", ReportScalar.number("12.50")),
                Map.of(),
                Map.of("details", new ReportSlotResult("details", ReportSlotType.TABLE, table))
        );
    }

    private static ReportSnapshotPayload payloadWithRegion() {
        return new ReportSnapshotPayload(
                Map.of("total", ReportScalar.number("12.50")),
                Map.of("details", new io.saasforge.reporting.domain.execution.ReportRepeatRegionResult(
                        "details",
                        List.of(new io.saasforge.reporting.domain.execution.ReportRepeatRowResult(
                                0,
                                ReportScalar.text("SO-1001"),
                                Map.of("order_no", ReportScalar.text("SO-1001")),
                                Map.of())),
                        List.of(),
                        Map.of())),
                Map.of("details", new ReportSlotResult("details", ReportSlotType.TABLE,
                        new ReportTable(List.of(new ReportColumn("order_no", ReportValueType.TEXT)), List.of())))
        );
    }

    private static ReportVersion version(ReportPresentation presentation) {
        return version(presentation, ReportVersionStatus.PUBLISHED);
    }

    private static ReportVersion version(ReportPresentation presentation, ReportVersionStatus status) {
        return new ReportVersion(
                VERSION_ID,
                APP_ID,
                REPORT_ID,
                1,
                status,
                new ReportDefinitionPayload(
                        1,
                        "Shared Report",
                        List.of(),
                        List.of(),
                        new ReportWorkbook(List.of()),
                        List.of(),
                        presentation,
                        ZoneId.of("UTC"),
                        Locale.US
                ),
                "definition-digest",
                status == ReportVersionStatus.PUBLISHED ? successfulValidation() : null,
                ReportVersionAudit.created(9001L, NOW),
                0L
        );
    }

    private static ReportVersion workbookVersion() {
        return new ReportVersion(
                VERSION_ID,
                APP_ID,
                REPORT_ID,
                1,
                ReportVersionStatus.PUBLISHED,
                new ReportDefinitionPayload(
                        1,
                        "Shared report",
                        List.of(new io.saasforge.reporting.domain.definition.ReportParameterDefinition(
                                "secret", ReportValueType.TEXT, false, ReportScalar.text("do-not-share"))),
                        List.of(),
                        new ReportWorkbook(List.of(new io.saasforge.reporting.domain.definition.ReportSheetDefinition(
                                "summary", "Summary", List.of(new io.saasforge.reporting.domain.definition.ReportCellDefinition(
                                        "total", new io.saasforge.reporting.domain.definition.ReportCellPosition("summary", 0, 0),
                                        io.saasforge.reporting.domain.definition.ReportCellKind.VALUE,
                                        ReportValueType.NUMBER, null, ReportScalar.number("12.50"), null,
                                        new io.saasforge.reporting.domain.definition.ReportCellStyle(
                                                null, null, false, false, null, null, null, null, true))),
                                List.of(), List.of()))),
                        List.of(new io.saasforge.reporting.domain.definition.ReportResultSlot(
                                "total", ReportSlotType.SCALAR, null, null, "total", null, null, null, null)),
                        ReportPresentation.workbook(),
                        ZoneId.of("UTC"),
                        Locale.US
                ),
                "definition-digest",
                successfulValidation(),
                ReportVersionAudit.created(9001L, NOW),
                0L
        );
    }

    private static ReportPresentation customPresentation() {
        return ReportPresentation.custom("operation_summary", "v1", OBJECT_MAPPER.createObjectNode());
    }

    private static ReportValidationResult successfulValidation() {
        ReportValidationResult validation = mock(ReportValidationResult.class);
        when(validation.successful()).thenReturn(true);
        when(validation.definitionContentDigest()).thenReturn("definition-digest");
        return validation;
    }

    private static final class RecordingReportNotificationPort implements ReportNotificationPort {
        private final List<EventContext> contexts = new ArrayList<>();
        private final List<ReportingNotificationEvent> events = new ArrayList<>();

        @Override
        public void publish(EventContext context, ReportingNotificationEvent event) {
            contexts.add(context);
            events.add(event);
        }
    }
}
