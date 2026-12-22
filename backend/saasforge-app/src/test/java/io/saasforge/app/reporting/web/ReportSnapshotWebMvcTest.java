package io.saasforge.app.reporting.web;

import io.saasforge.reporting.application.execution.ReportSlotPage;
import io.saasforge.reporting.application.execution.ReportRegionPage;
import io.saasforge.reporting.application.execution.ReportRendererSnapshotView;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.reporting.application.export.ReportExportApplicationService;
import io.saasforge.reporting.application.management.ReportSnapshotPage;
import io.saasforge.reporting.application.management.ReportExportPage;
import io.saasforge.reporting.application.share.ReportPublicWorkbookProjection;
import io.saasforge.reporting.domain.definition.ReportChartSpec;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportSlotType;
import io.saasforge.reporting.domain.execution.ReportCellRangeSlotValue;
import io.saasforge.reporting.domain.execution.ReportChartSlotValue;
import io.saasforge.reporting.domain.execution.ReportRepeatGroupResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRegionResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRowResult;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportSnapshotManifest;
import io.saasforge.reporting.domain.execution.ReportSnapshotPayload;
import io.saasforge.reporting.domain.execution.ReportSlotResult;
import io.saasforge.reporting.domain.export.ReportExport;
import io.saasforge.reporting.domain.export.ReportExportFormat;
import io.saasforge.reporting.domain.export.ReportExportStatus;
import io.saasforge.reporting.domain.formula.ReportColumn;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportTable;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReportSnapshotWebMvcTest extends AbstractReportingWebMvcTest {

    @Test
    void lightweightViewerIncludesOnlyThePinnedWorkbookPresentation() throws Exception {
        var snapshot = snapshot(new ReportSnapshotPayload(Map.of(), Map.of(), Map.of()));
        var view = viewerResult(snapshot, ReportPresentation.workbook());
        var projection = new ReportPublicWorkbookProjection(
                "Pinned report", payload().workbook(), List.of());
        when(snapshotService.getLightweightForViewer(any(), eq(400L))).thenReturn(
                new ReportSnapshotApplicationService.ViewerResult(view.snapshotResult(), view.rendererSnapshot(), projection));

        mockMvc.perform(get("/api/v1/report-snapshots/400/viewer").header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reportVersionId").value("201"))
                .andExpect(jsonPath("$.data.workbookProjection.title").value("Pinned report"))
                .andExpect(jsonPath("$.data.workbookProjection.workbook.sheets").isArray())
                .andExpect(jsonPath("$.data.workbookProjection.datasets").doesNotExist())
                .andExpect(jsonPath("$.data.workbookProjection.parameters").doesNotExist());
        verifyNoInteractions(definitionService);
    }

    @Test
    void lightweightViewerReturnsStringIdsCountsAndGroupedMetadataForCustomPresentation() throws Exception {
        ReportRepeatGroupResult group = new ReportRepeatGroupResult(ReportScalar.text("group-a"), List.of(),
                Map.of("total", ReportScalar.number("12.50")), 4);
        ReportRepeatRegionResult region = new ReportRepeatRegionResult("lines", List.of(), List.of(group),
                Map.of("total", ReportScalar.number("12.50")), 4);
        ReportSnapshotPayload payload = new ReportSnapshotPayload(Map.of("total", ReportScalar.number("12.50")),
                Map.of("lines", region), Map.of("sales", new ReportSlotResult("sales", ReportSlotType.TABLE,
                new ReportTable(table().columns(), List.of(), 21))));
        ReportResultSnapshot snapshot = snapshot(payload);
        var viewer = viewerResult(snapshot, ReportPresentation.custom("operation_summary", "v1",
                new tools.jackson.databind.json.JsonMapper().createObjectNode()));
        when(snapshotService.getLightweightForViewer(any(), eq(400L))).thenReturn(viewer);

        mockMvc.perform(get("/api/v1/report-snapshots/400/viewer").header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("400"))
                .andExpect(jsonPath("$.data.reportVersionId").value("201"))
                .andExpect(jsonPath("$.data.presentation.viewType").value("CUSTOM"))
                .andExpect(jsonPath("$.data.workbookProjection").doesNotExist())
                .andExpect(jsonPath("$.data.slotResults.sales.value.rows").isEmpty())
                .andExpect(jsonPath("$.data.slotResults.sales.value.rowCount").value("21"))
                .andExpect(jsonPath("$.data.slotResults.sales.value.columns[0].columnKey").value("amount"))
                .andExpect(jsonPath("$.data.regionResults.lines.rows").isEmpty())
                .andExpect(jsonPath("$.data.regionResults.lines.rowCount").value("4"))
                .andExpect(jsonPath("$.data.regionResults.lines.groups[0].rows").isEmpty())
                .andExpect(jsonPath("$.data.regionResults.lines.groups[0].rowCount").value("4"))
                .andExpect(jsonPath("$.data.regionResults.lines.groups[0].aggregates.total.value").value(12.5))
                .andExpect(jsonPath("$.data.manifest.securityDigest").doesNotExist())
                .andExpect(jsonPath("$.data.manifest.externalPayloads").doesNotExist());
    }

    @Test
    void regionRouteReturnsStandardPageOfRepeatRowsAndRejectsUnboundedRequests() throws Exception {
        when(snapshotService.pageRegion(any(), eq(400L), eq("lines"), eq(2), eq(20)))
                .thenReturn(new ReportRegionPage(List.of(repeatRow()), 21L, 2, 20));

        mockMvc.perform(get("/api/v1/report-snapshots/400/regions/lines?pageNo=2&pageSize=20")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].rowIndex").value(0))
                .andExpect(jsonPath("$.data.items[0].rowKey.type").value("TEXT"))
                .andExpect(jsonPath("$.data.items[0].calculatedCells.total.type").value("NUMBER"))
                .andExpect(jsonPath("$.data.total").value("21"))
                .andExpect(jsonPath("$.data.pageNo").value(2))
                .andExpect(jsonPath("$.data.pageSize").value(20))
                .andExpect(jsonPath("$.data.totalPages").value("2"))
                .andExpect(jsonPath("$.data.hasNext").value(false));
        for (String query : List.of("pageSize=101", "pageNo=0", "pageSize=0")) {
            mockMvc.perform(get("/api/v1/report-snapshots/400/regions/lines?" + query).header("Authorization", bearer()))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("REPORT_INVALID_REQUEST"));
        }
    }

    @Test
    void exportListUsesSnapshotExportPermissionAndSerializesIdsAsStrings() throws Exception {
        when(managementQueryService.pageSnapshotExports(any(SecurityContext.class), eq(401L), any())).thenReturn(
                new ReportExportPage(List.of(new ReportExportPage.Item(
                        801L, 401L, ReportExportFormat.XLSX, ReportExportStatus.SUCCEEDED,
                        7001L, NOW, NOW, 2L)), 1L));

        mockMvc.perform(get("/api/v1/report-snapshots/401/exports?status=SUCCEEDED&pageNo=1&pageSize=20")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value("801"))
                .andExpect(jsonPath("$.data.items[0].snapshotId").value("401"))
                .andExpect(jsonPath("$.data.items[0].versionNo").value("2"))
                .andExpect(jsonPath("$.data.items[0].fileCode").doesNotExist());
    }

    @Test
    void snapshotListReturnsPagedIdsAndLowSensitivityExportMetadata() throws Exception {
        when(managementQueryService.pageSnapshots(any(), any())).thenReturn(new ReportSnapshotPage(
                List.of(new ReportSnapshotPage.Item(
                        401L, 300L, 100L, "monthly-sales", "月度销售报表",
                        201L, 2, "PUBLISHED", false, NOW,
                        List.of(new ReportSnapshotPage.ExportItem(801L, "XLSX", "SUCCEEDED", NOW, NOW)))),
                1L));

        mockMvc.perform(get("/api/v1/report-snapshots?pageNo=1&pageSize=20")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value("401"))
                .andExpect(jsonPath("$.data.items[0].reportCode").value("monthly-sales"))
                .andExpect(jsonPath("$.data.items[0].reportName").value("月度销售报表"))
                .andExpect(jsonPath("$.data.items[0].reportRevisionNo").value(2))
                .andExpect(jsonPath("$.data.items[0].reportVersionStatus").value("PUBLISHED"))
                .andExpect(jsonPath("$.data.items[0].exports[0].id").value("801"))
                .andExpect(jsonPath("$.data.items[0].exports[0].fileCode").doesNotExist());
    }

    @Test
    void snapshotEndpointDelegatesExactCurrentContextAndReturnsViewerProjection() throws Exception {
        ReportResultSnapshot snapshot = snapshot();
        doAnswer(invocation -> {
            SecurityContext delegatedContext = invocation.getArgument(0);
            assertThat(delegatedContext)
                    .isSameAs(io.saasforge.security.SecurityContextHolder.requireContext());
            return viewerResult(snapshot, ReportPresentation.workbook());
        }).when(snapshotService).getForViewer(any(), eq(400L));

        mockMvc.perform(get("/api/v1/report-snapshots/400")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("400"))
                .andExpect(jsonPath("$.data.executionId").value("300"))
                .andExpect(jsonPath("$.data.reportDefinitionId").value("100"))
                .andExpect(jsonPath("$.data.reportVersionId").value("201"))
                .andExpect(jsonPath("$.data.manifest.encodedPayloadBytes").value("512"))
                .andExpect(jsonPath("$.data.manifest.repeatRegionRowCounts.lines").value("4"))
                .andExpect(jsonPath("$.data.manifest.tenantId").doesNotExist())
                .andExpect(jsonPath("$.data.manifest.securityDigest").doesNotExist())
                .andExpect(jsonPath("$.data.storageType").doesNotExist())
                .andExpect(jsonPath("$.data.payloadDigest").doesNotExist())
                .andExpect(jsonPath("$.data.cellValues.total.type").value("NUMBER"))
                .andExpect(jsonPath("$.data.regionResults.lines.rows[0].rowKey.type").value("TEXT"))
                .andExpect(jsonPath("$.data.regionResults.lines.rows[0].sourceValues.amount.type")
                        .value("NUMBER"))
                .andExpect(jsonPath("$.data.regionResults.lines.groups[0].aggregates.total.type")
                        .value("NUMBER"))
                .andExpect(jsonPath("$.data.slotResults.total.value.type").value("NUMBER"))
                .andExpect(jsonPath("$.data.slotResults.sales.value.columns[0].columnKey").value("amount"))
                .andExpect(jsonPath("$.data.slotResults.sales.value.rows[0].values.amount.type")
                        .value("NUMBER"))
                .andExpect(jsonPath("$.data.slotResults.range.value.startCellKey").value("cell_a"))
                .andExpect(jsonPath("$.data.slotResults.chart.value.chartSpec.tableSlotKey")
                        .value("sales"))
                .andExpect(jsonPath("$.data.slotResults.chart.value.tableValue.rows[0].values.amount.type")
                        .value("NUMBER"));

        verify(snapshotService).getForViewer(any(), eq(400L));
        verifyNoMoreInteractions(snapshotService);
    }

    @Test
    void ordinaryGetMapsTheAuthorizedReconstructedPayload() throws Exception {
        ReportSnapshotPayload payload = new ReportSnapshotPayload(
                Map.of("summary", ReportScalar.text("from-file")), Map.of(), Map.of());
        ReportResultSnapshot snapshot = mock(ReportResultSnapshot.class);
        when(snapshot.id()).thenReturn(700L);
        when(snapshot.executionId()).thenReturn(500L);
        when(snapshot.reportDefinitionId()).thenReturn(100L);
        when(snapshot.reportVersionId()).thenReturn(200L);
        when(snapshot.createdAt()).thenReturn(NOW);
        when(snapshot.payload()).thenReturn(payload);
        when(snapshot.manifest()).thenReturn(new ReportSnapshotManifest(
                1, 500L, 100L, 200L, 1L, 10L,
                "definition", "plan", "parameters", "scope", "security",
                "report-compiler-v1", NOW, ZoneId.of("UTC"), Locale.US,
                Map.of(), Map.of(), Map.of(), List.of(),
                new ReportSnapshotPayload(Map.of(), Map.of(), Map.of()), 128L));
        ReportSnapshotApplicationService.ViewerResult viewer = viewerResult(snapshot, ReportPresentation.workbook());
        when(snapshotService.getForViewer(any(), eq(700L))).thenReturn(viewer);

        mockMvc.perform(get("/api/v1/report-snapshots/700")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("700"))
                .andExpect(jsonPath("$.data.cellValues.summary.type").value("TEXT"))
                .andExpect(jsonPath("$.data.cellValues.summary.value").value("from-file"));
    }

    @Test
    void snapshotEndpointDecodesPersistedMapSlotValues() throws Exception {
        ReportSnapshotPayload payload = new ReportSnapshotPayload(
                Map.of(),
                Map.of(),
                Map.of(
                        "total", new ReportSlotResult(
                                "total", ReportSlotType.SCALAR,
                                Map.of("value", new BigDecimal("12.50"))),
                        "range", new ReportSlotResult(
                                "range", ReportSlotType.CELL_RANGE,
                                Map.of(
                                        "startCellKey", "cell_a",
                                        "endCellKey", "cell_b",
                                        "values", Map.of("cell_a", scalar("NUMBER", new BigDecimal("12.50"))))),
                        "chart", new ReportSlotResult(
                                "chart", ReportSlotType.CHART,
                                Map.of(
                                        "chartSpec", Map.of(
                                                "tableSlotKey", "sales",
                                                "dimensionColumnKey", "region",
                                                "measureColumnKeys", List.of("amount")),
                                        "tableValue", encodedTable()))
                ));
        ReportResultSnapshot snapshot = snapshot(payload);
        ReportSnapshotApplicationService.ViewerResult viewer =
                viewerResult(snapshot, ReportPresentation.workbook());
        when(snapshotService.getForViewer(any(), eq(400L)))
                .thenReturn(viewer);

        mockMvc.perform(get("/api/v1/report-snapshots/400")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.slotResults.total.value.type").value("NUMBER"))
                .andExpect(jsonPath("$.data.slotResults.total.value.value").value(12.5))
                .andExpect(jsonPath("$.data.slotResults.range.value.startCellKey").value("cell_a"))
                .andExpect(jsonPath("$.data.slotResults.range.value.values.cell_a.type").value("NUMBER"))
                .andExpect(jsonPath("$.data.slotResults.chart.value.chartSpec.tableSlotKey").value("sales"))
                .andExpect(jsonPath("$.data.slotResults.chart.value.tableValue.rows[0].values.amount.type").value("NUMBER"));
    }

    @Test
    void namedSlotRouteReturnsBoundedPage() throws Exception {
        ReportRow row = new ReportRow(Map.of("amount", ReportScalar.number("12.50")));
        when(snapshotService.pageTableSlot(any(), eq(400L), eq("sales"), eq(2), eq(20)))
                .thenReturn(new ReportSlotPage(List.of(row), 21L, 2, 20));

        mockMvc.perform(get("/api/v1/report-snapshots/400/slots/sales?pageNo=2&pageSize=20")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].values.amount.type").value("NUMBER"))
                .andExpect(jsonPath("$.data.items[0].values.amount.value").value(12.5))
                .andExpect(jsonPath("$.data.total").value("21"))
                .andExpect(jsonPath("$.data.totalPages").value("2"))
                .andExpect(jsonPath("$.data.hasNext").value(false));
    }

    @Test
    void namedSlotRouteProjectsRepeatRows() throws Exception {
        when(snapshotService.pageTableSlot(any(), eq(400L), eq("lines"), eq(1), eq(20)))
                .thenReturn(new ReportSlotPage(List.of(repeatRow()), 1L, 1, 20));

        mockMvc.perform(get("/api/v1/report-snapshots/400/slots/lines")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].rowIndex").value(0))
                .andExpect(jsonPath("$.data.items[0].rowKey.type").value("TEXT"))
                .andExpect(jsonPath("$.data.items[0].calculatedCells.total.type").value("NUMBER"));
    }

    @Test
    void unexpectedSlotPageRowsReturnSanitizedReportingError() throws Exception {
        when(snapshotService.pageTableSlot(any(), eq(400L), eq("sales"), eq(1), eq(20)))
                .thenReturn(new ReportSlotPage(
                        List.of(Map.of("parameterEnvelope", "must-not-leak")), 1L, 1, 20));

        mockMvc.perform(get("/api/v1/report-snapshots/400/slots/sales")
                        .header("Authorization", bearer()))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("REPORT_INTERNAL_FAILURE"))
                .andExpect(jsonPath("$.message").value("REPORT_INTERNAL_FAILURE"))
                .andExpect(content().string(not(containsString("must-not-leak"))));
    }

    @Test
    void unexpectedSnapshotSlotValuesReturnSanitizedReportingError() throws Exception {
        ReportSnapshotPayload payload = new ReportSnapshotPayload(
                Map.of(),
                Map.of(),
                Map.of("unsafe", new ReportSlotResult(
                        "unsafe", ReportSlotType.SCALAR,
                        Map.of("parameterEnvelope", "must-not-leak")))
        );
        ReportResultSnapshot snapshot = snapshot(payload);
        ReportSnapshotApplicationService.ViewerResult viewer = viewerResult(snapshot, ReportPresentation.workbook());
        when(snapshotService.getForViewer(any(), eq(400L))).thenReturn(viewer);

        mockMvc.perform(get("/api/v1/report-snapshots/400")
                        .header("Authorization", bearer()))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("REPORT_INTERNAL_FAILURE"))
                .andExpect(jsonPath("$.message").value("REPORT_INTERNAL_FAILURE"))
                .andExpect(content().string(not(containsString("must-not-leak"))));
    }

    @Test
    void slotPageRejectsInvalidBoundsBeforeServiceCall() throws Exception {
        mockMvc.perform(get("/api/v1/report-snapshots/400/slots/sales?pageSize=101")
                        .header("Authorization", bearer()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_INVALID_REQUEST"));

        verifyNoInteractions(snapshotService);
    }

    @Test
    void exportSubmissionCoexistsWithCurrentShareAndScheduleRoutes() throws Exception {
        when(exportService.submit(any(), any())).thenReturn(new ReportExport(
                900L, 1L, 10L, 400L, "snapshot-400-xlsx", ReportExportFormat.XLSX, ReportExportStatus.QUEUED,
                901L, null, null, null, null, 1001L, NOW, null, null, NOW, 0L));
        mockMvc.perform(post("/api/v1/report-snapshots/400/exports")
                        .header("Authorization", bearer())
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"format\":\"XLSX\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").isString())
                .andExpect(jsonPath("$.data.format").value("XLSX"))
                .andExpect(jsonPath("$.data.status").value("QUEUED"));
        mockMvc.perform(post("/api/v1/report-snapshots/400/shares")
                        .header("Authorization", bearer()))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/report-snapshots/400/file")
                        .header("Authorization", bearer()))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/reports/100/schedules")
                        .header("Authorization", bearer()))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/report-snapshots/400/render")
                        .header("Authorization", bearer()))
                .andExpect(status().isNotFound());
    }

    @Test
    void repeatedExportPostUsesClientIdempotencyKey() throws Exception {
        when(exportService.submit(any(), any())).thenReturn(new ReportExport(
                900L, 1L, 10L, 400L, "retry-400", ReportExportFormat.XLSX, ReportExportStatus.QUEUED,
                901L, null, null, null, null, 1001L, NOW, null, null, NOW, 0L));

        mockMvc.perform(post("/api/v1/report-snapshots/400/exports")
                        .header("Authorization", bearer())
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"format\":\"XLSX\",\"idempotencyKey\":\"retry-400\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("900"));
        mockMvc.perform(post("/api/v1/report-snapshots/400/exports")
                        .header("Authorization", bearer())
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"format\":\"XLSX\",\"idempotencyKey\":\"retry-400\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("900"));

        ArgumentCaptor<ReportExportApplicationService.SubmitReportExportCommand> commands =
                ArgumentCaptor.forClass(ReportExportApplicationService.SubmitReportExportCommand.class);
        verify(exportService, times(2)).submit(any(), commands.capture());
        assertThat(commands.getAllValues()).allSatisfy(command ->
                assertThat(command.idempotencyKey()).isEqualTo("retry-400"));
    }

    @Test
    void keylessExportPostsReceiveDistinctGeneratedIdempotencyKeys() throws Exception {
        when(exportService.submit(any(), any())).thenReturn(new ReportExport(
                900L, 1L, 10L, 400L, "generated", ReportExportFormat.XLSX, ReportExportStatus.QUEUED,
                901L, null, null, null, null, 1001L, NOW, null, null, NOW, 0L));

        mockMvc.perform(post("/api/v1/report-snapshots/400/exports")
                        .header("Authorization", bearer())
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"format\":\"XLSX\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/report-snapshots/400/exports")
                        .header("Authorization", bearer())
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"format\":\"XLSX\"}"))
                .andExpect(status().isOk());

        ArgumentCaptor<ReportExportApplicationService.SubmitReportExportCommand> commands =
                ArgumentCaptor.forClass(ReportExportApplicationService.SubmitReportExportCommand.class);
        verify(exportService, times(2)).submit(any(), commands.capture());
        assertThat(commands.getAllValues())
                .extracting(ReportExportApplicationService.SubmitReportExportCommand::idempotencyKey)
                .doesNotHaveDuplicates();
    }

    private static ReportResultSnapshot snapshot() {
        ReportTable table = table();
        ReportRepeatRowResult row = repeatRow();
        ReportRepeatGroupResult group = new ReportRepeatGroupResult(
                ReportScalar.text("group-a"), List.of(row),
                Map.of("total", ReportScalar.number("12.50")));
        ReportRepeatRegionResult region = new ReportRepeatRegionResult(
                "lines", List.of(row), List.of(group),
                Map.of("total", ReportScalar.number("12.50")));
        return snapshot(new ReportSnapshotPayload(
                Map.of("total", ReportScalar.number("12.50")),
                Map.of("lines", region),
                Map.of(
                        "total", new ReportSlotResult(
                                "total", ReportSlotType.SCALAR, ReportScalar.number("12.50")),
                        "sales", new ReportSlotResult("sales", ReportSlotType.TABLE, table),
                        "range", new ReportSlotResult(
                                "range", ReportSlotType.CELL_RANGE,
                                new ReportCellRangeSlotValue(
                                        "cell_a", "cell_b",
                                        Map.of("cell_a", ReportScalar.number("12.50")))),
                        "chart", new ReportSlotResult(
                                "chart", ReportSlotType.CHART,
                                new ReportChartSlotValue(
                                        new ReportChartSpec("sales", "amount", List.of("amount")),
                                        table))
                )
        ));
    }

    private static ReportResultSnapshot snapshot(ReportSnapshotPayload payload) {
        ReportResultSnapshot snapshot = mock(ReportResultSnapshot.class);
        when(snapshot.id()).thenReturn(400L);
        when(snapshot.executionId()).thenReturn(300L);
        when(snapshot.reportDefinitionId()).thenReturn(100L);
        when(snapshot.reportVersionId()).thenReturn(201L);
        when(snapshot.createdAt()).thenReturn(NOW);
        when(snapshot.manifest()).thenReturn(new ReportSnapshotManifest(
                1,
                300L,
                100L,
                201L,
                1L,
                1L,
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
                Map.of("sales", List.of("amount")),
                Map.of("lines", 4L),
                512L
        ));
        when(snapshot.payload()).thenReturn(payload);
        return snapshot;
    }

    private static ReportRendererSnapshotView rendererSnapshot(
            ReportResultSnapshot snapshot,
            ReportPresentation presentation
    ) {
        ReportSnapshotManifest manifest = snapshot.manifest();
        ReportSnapshotPayload payload = snapshot.payload();
        return new ReportRendererSnapshotView(
                snapshot.id(), snapshot.reportDefinitionId(), snapshot.reportVersionId(), presentation,
                new ReportRendererSnapshotView.Manifest(
                        manifest.schemaVersion(), manifest.executionId(), manifest.reportDefinitionId(), manifest.reportVersionId(),
                        manifest.definitionContentDigest(), manifest.compiledPlanDigest(), manifest.compilerVersion(),
                        manifest.executedAt(), manifest.zoneId().getId(), manifest.locale().toLanguageTag(),
                        manifest.datasetExecutionStamps(), manifest.slotSchemas(), manifest.repeatRegionRowCounts(),
                        List.of(), null, null, manifest.encodedPayloadBytes()),
                payload.cellValues(), payload.slotResults(), manifest.locale().toLanguageTag(), manifest.zoneId().getId(),
                snapshot.createdAt());
    }

    private static ReportSnapshotApplicationService.ViewerResult viewerResult(
            ReportResultSnapshot snapshot,
            ReportPresentation presentation
    ) {
        return new ReportSnapshotApplicationService.ViewerResult(
                new ReportSnapshotApplicationService.SnapshotResult(snapshot, snapshot.payload()),
                rendererSnapshot(snapshot, presentation));
    }

    private static ReportTable table() {
        return new ReportTable(
                List.of(new ReportColumn("amount", ReportValueType.NUMBER)),
                List.of(new ReportRow(Map.of("amount", ReportScalar.number("12.50"))))
        );
    }

    private static ReportRepeatRowResult repeatRow() {
        return new ReportRepeatRowResult(
                0,
                ReportScalar.text("row-1"),
                Map.of("amount", ReportScalar.number("12.50")),
                Map.of("total", ReportScalar.number("12.50"))
        );
    }

    private static Map<String, Object> encodedTable() {
        return Map.of(
                "columns", List.of(Map.of("columnKey", "amount", "valueType", "NUMBER")),
                "rows", List.of(Map.of("values", Map.of("amount", scalar("NUMBER", new BigDecimal("12.50")))))
        );
    }

    private static Map<String, Object> scalar(String type, Object value) {
        return Map.of("type", type, "value", value);
    }
}
