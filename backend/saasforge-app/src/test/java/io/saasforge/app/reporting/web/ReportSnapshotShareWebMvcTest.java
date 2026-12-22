package io.saasforge.app.reporting.web;

import io.saasforge.reporting.application.execution.ReportRendererSnapshotView;
import io.saasforge.reporting.application.execution.ReportRegionPage;
import io.saasforge.reporting.application.execution.ReportSlotPage;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.app.web.security.PublicApi;
import io.saasforge.reporting.application.share.ReportPublicWorkbookProjection;
import io.saasforge.reporting.application.share.CreateReportSnapshotShareCommand;
import io.saasforge.reporting.application.share.ReportSnapshotShareApplicationService;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportResultSlot;
import io.saasforge.reporting.domain.definition.ReportSheetDefinition;
import io.saasforge.reporting.domain.definition.ReportSlotType;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.execution.ReportRepeatRegionResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRowResult;
import io.saasforge.reporting.domain.execution.ReportRepeatGroupResult;
import io.saasforge.reporting.domain.share.ReportSnapshotShareStatus;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReportSnapshotShareWebMvcTest extends AbstractReportingWebMvcTest {

    @Autowired
    private RequestMappingHandlerMapping handlerMapping;

    @Test
    void authenticatedShareRoutesDelegateCurrentContextAndSerializeIdsAsStrings() throws Exception {
        when(shareService.create(any(), any())).thenReturn(shareView("public-token"));
        when(shareService.list(any(), eq(400L), eq(20), eq(0L))).thenReturn(
                new ReportSnapshotShareApplicationService.SharePage(List.of(shareView(null)), 37L));
        when(shareService.revoke(any(), eq(400L), eq(501L), eq(3L))).thenReturn(
                new ReportSnapshotShareApplicationService.ShareView(501L, 400L, "RS-400",
                        ReportSnapshotShareStatus.REVOKED, NOW.plusSeconds(3600), ReportViewType.WORKBOOK,
                        false, 4L, null));

        mockMvc.perform(post("/api/v1/report-snapshots/400/shares")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expiresAt": "2026-08-28T08:00:00Z",
                                  "allowedViewType": "CUSTOM"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("501"))
                .andExpect(jsonPath("$.data.snapshotId").value("400"))
                .andExpect(jsonPath("$.data.versionNo").value("3"))
                .andExpect(jsonPath("$.data.token").value("public-token"));

        mockMvc.perform(get("/api/v1/report-snapshots/400/shares")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value("501"))
                .andExpect(jsonPath("$.data.total").value("37"));

        mockMvc.perform(post("/api/v1/report-snapshots/400/shares/501/revoke")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersionNo\":\"3\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REVOKED"))
                .andExpect(jsonPath("$.data.versionNo").value("4"))
                .andExpect(jsonPath("$.data.token").doesNotExist());

        ArgumentCaptor<CreateReportSnapshotShareCommand> command =
                ArgumentCaptor.forClass(CreateReportSnapshotShareCommand.class);
        ArgumentCaptor<SecurityContext> context = ArgumentCaptor.forClass(SecurityContext.class);
        verify(shareService).create(context.capture(), command.capture());
        assertThat(context.getValue().tenantId()).isEqualTo(1L);
        assertThat(context.getValue().appId()).isEqualTo(1L);
        assertThat(context.getValue().actor().actorId()).isEqualTo(1001L);
        assertThat(command.getValue().snapshotId()).isEqualTo(400L);
        assertThat(command.getValue().expiresAt()).isEqualTo(Instant.parse("2026-08-28T08:00:00Z"));
        assertThat(command.getValue().allowedViewType()).isEqualTo(ReportViewType.CUSTOM);
    }

    @Test
    void loggedInShareRoutesRejectAnonymousUsers() throws Exception {
        mockMvc.perform(post("/api/v1/report-snapshots/400/shares")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(shareService);
    }

    @Test
    void publicShareEndpointAllowsAnonymousReadOnlyAccessAndStripsSecrets() throws Exception {
        when(shareService.resolvePublicViewer("public-token")).thenReturn(
                publicSharedSnapshot());

        mockMvc.perform(get("/api/v1/report-shares/public-token/viewer"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("400"))
                .andExpect(jsonPath("$.data.reportDefinitionId").value("100"))
                .andExpect(jsonPath("$.data.presentation.viewType").value("WORKBOOK"))
                .andExpect(jsonPath("$.data.workbookProjection.title").value("Shared report"))
                .andExpect(jsonPath("$.data.workbookProjection.workbook.sheets[0].sheetKey").value("summary"))
                .andExpect(jsonPath("$.data.workbookProjection.parameters").doesNotExist())
                .andExpect(jsonPath("$.data.workbookProjection.datasets").doesNotExist())
                .andExpect(jsonPath("$.data.regionResults.details").exists())
                .andExpect(jsonPath("$.data.manifest.securityContextDigest").doesNotExist())
                .andExpect(jsonPath("$.data.manifest.dataScopeDigest").doesNotExist())
                .andExpect(jsonPath("$.data.manifest.datasetExecutionStamps").isEmpty())
                .andExpect(jsonPath("$.data.token").doesNotExist());

        clearInvocations(shareService);
        mockMvc.perform(get("/api/v1/report-shares/public-token"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/report-shares/public-token/exports"))
                .andExpect(status().isNotFound());
        verifyNoInteractions(shareService);
    }

    @Test
    void publicSlotEndpointAllowsAnonymousBoundedReadOnlyAccess() throws Exception {
        ReportRow row = new ReportRow(Map.of("amount", ReportScalar.number("12.50")));
        when(shareService.pagePublicSlot("public-token", "details", 2, 100))
                .thenReturn(new ReportSlotPage(List.of(row), 101L, 2, 100));

        mockMvc.perform(get("/api/v1/report-shares/public-token/slots/details?pageNo=2&pageSize=100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].values.amount.type").value("NUMBER"))
                .andExpect(jsonPath("$.data.items[0].values.amount.value").value(12.5))
                .andExpect(jsonPath("$.data.total").value("101"))
                .andExpect(jsonPath("$.data.totalPages").value("2"))
                .andExpect(jsonPath("$.data.hasNext").value(false));

        verify(shareService).pagePublicSlot("public-token", "details", 2, 100);

        clearInvocations(shareService);
        mockMvc.perform(get("/api/v1/report-shares/public-token/slots/details?pageSize=101"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(shareService);
    }

    @Test
    void publicViewerAllowsAnonymousLightweightReadWithTheExistingSafeProjection() throws Exception {
        var complete = publicSharedSnapshot();
        var light = new ReportSnapshotShareApplicationService.SharedReportSnapshotView(complete.snapshot(),
                complete.workbookProjection(), Map.of("details", new ReportRepeatRegionResult("details", List.of(),
                        List.of(new ReportRepeatGroupResult(ReportScalar.text("HK"), List.of(),
                                Map.of("total", ReportScalar.number("101")), 101)),
                        Map.of("total", ReportScalar.number("101")), 101)), null);
        when(shareService.resolvePublicViewer("public-token")).thenReturn(light);

        mockMvc.perform(get("/api/v1/report-shares/public-token/viewer"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("400"))
                .andExpect(jsonPath("$.data.reportVersionId").value("201"))
                .andExpect(jsonPath("$.data.regionResults.details.rows").isEmpty())
                .andExpect(jsonPath("$.data.regionResults.details.rowCount").value("101"))
                .andExpect(jsonPath("$.data.regionResults.details.groups[0].rows").isEmpty())
                .andExpect(jsonPath("$.data.regionResults.details.groups[0].rowCount").value("101"))
                .andExpect(jsonPath("$.data.regionResults.details.groups[0].aggregates.total.value").value(101))
                .andExpect(jsonPath("$.data.workbookProjection.title").value("Shared report"))
                .andExpect(jsonPath("$.data.workbookProjection.parameters").doesNotExist())
                .andExpect(jsonPath("$.data.workbookProjection.datasets").doesNotExist())
                .andExpect(jsonPath("$.data.manifest.datasetExecutionStamps").isEmpty())
                .andExpect(jsonPath("$.data.manifest.securityContextDigest").doesNotExist())
                .andExpect(jsonPath("$.data.manifest.dataScopeDigest").doesNotExist())
                .andExpect(jsonPath("$.data.token").doesNotExist());
        verify(shareService).resolvePublicViewer("public-token");
    }

    @Test
    void publicRegionEndpointPagesRepeatRowsWithStringTotalsAndOneHundredRowLimit() throws Exception {
        var row = new ReportRepeatRowResult(100, ReportScalar.text("SO-1001"),
                Map.of("order_no", ReportScalar.text("SO-1001")), Map.of("amount", ReportScalar.number("12.5")));
        when(shareService.pagePublicRegion("public-token", "details", 2, 100))
                .thenReturn(new ReportRegionPage(List.of(row), 101L, 2, 100));
        when(shareService.pagePublicRegion("public-token", "details", 1, 20))
                .thenReturn(new ReportRegionPage(List.of(row), 101L, 1, 20));

        mockMvc.perform(get("/api/v1/report-shares/public-token/regions/details?pageNo=2&pageSize=100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].rowIndex").value(100))
                .andExpect(jsonPath("$.data.items[0].rowKey.value").value("SO-1001"))
                .andExpect(jsonPath("$.data.items[0].sourceValues.order_no.value").value("SO-1001"))
                .andExpect(jsonPath("$.data.items[0].calculatedCells.amount.value").value(12.5))
                .andExpect(jsonPath("$.data.total").value("101"))
                .andExpect(jsonPath("$.data.totalPages").value("2"))
                .andExpect(jsonPath("$.data.pageSize").value(100));
        mockMvc.perform(get("/api/v1/report-shares/public-token/regions/details"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.pageSize").value(20));
        verify(shareService).pagePublicRegion("public-token", "details", 1, 20);

        clearInvocations(shareService);
        for (String query : List.of("pageSize=101", "pageNo=0", "pageSize=0")) {
            mockMvc.perform(get("/api/v1/report-shares/public-token/regions/details?" + query))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(shareService);
    }

    @Test
    void unavailableShareTokensCannotReadTheNewPublicEndpoints() throws Exception {
        for (String token : List.of("revoked", "expired", "cross-app")) {
            when(shareService.resolvePublicViewer(token)).thenThrow(
                    new ReportingRuntimeException(ReportingErrorCode.NOT_FOUND, "REPORT_NOT_FOUND"));
            when(shareService.pagePublicRegion(token, "details", 1, 20)).thenThrow(
                    new ReportingRuntimeException(ReportingErrorCode.NOT_FOUND, "REPORT_NOT_FOUND"));
            mockMvc.perform(get("/api/v1/report-shares/" + token + "/viewer")).andExpect(status().isNotFound());
            mockMvc.perform(get("/api/v1/report-shares/" + token + "/regions/details"))
                    .andExpect(status().isNotFound());
            verify(shareService).resolvePublicViewer(token);
            verify(shareService).pagePublicRegion(token, "details", 1, 20);
        }
    }

    @Test
    void publicShareWhitelistContainsOnlyThreeExplicitReadEndpoints() {
        assertThat(ReportSharePublicController.class.isAnnotationPresent(PublicApi.class)).isFalse();
        var mappings = handlerMapping.getHandlerMethods().entrySet().stream()
                .filter(entry -> entry.getValue().getBeanType().equals(ReportSharePublicController.class)).toList();
        assertThat(mappings).hasSize(3).allSatisfy(entry -> {
            assertThat(entry.getKey().getMethodsCondition().getMethods()).extracting(Enum::name).containsExactly("GET");
            assertThat(entry.getValue().hasMethodAnnotation(PublicApi.class)).isTrue();
        });
        assertThat(mappings.stream().flatMap(entry -> entry.getKey().getPatternValues().stream()))
                .containsExactlyInAnyOrder("/api/v1/report-shares/{token}/viewer",
                        "/api/v1/report-shares/{token}/slots/{slotKey}", "/api/v1/report-shares/{token}/regions/{regionKey}");
    }

    private static ReportSnapshotShareApplicationService.ShareView shareView(String token) {
        return new ReportSnapshotShareApplicationService.ShareView(501L, 400L, "RS-400",
                ReportSnapshotShareStatus.ACTIVE, NOW.plusSeconds(3600), ReportViewType.WORKBOOK,
                false, 3L, token);
    }

    private static ReportRendererSnapshotView publicSnapshot() {
        return new ReportRendererSnapshotView(
                400L,
                100L,
                201L,
                ReportPresentation.workbook(),
                new ReportRendererSnapshotView.Manifest(
                        1,
                        300L,
                        100L,
                        201L,
                        "definition-digest",
                        "compiled-plan-digest",
                        "report-compiler-v1",
                        NOW,
                        "UTC",
                        "en-US",
                        Map.of("sales", "query-digest"),
                        Map.of("details", List.of("amount")),
                        Map.of("details", 1L),
                        List.of(),
                        null,
                        null,
                        512L),
                Map.of("total", ReportScalar.number("12.50")),
                Map.of(),
                "en-US",
                "UTC",
                NOW);
    }

    private static ReportSnapshotShareApplicationService.SharedReportSnapshotView publicSharedSnapshot() {
        return new ReportSnapshotShareApplicationService.SharedReportSnapshotView(
                publicSnapshot(),
                new ReportPublicWorkbookProjection(
                        "Shared report",
                        new ReportWorkbook(List.of(new ReportSheetDefinition(
                                "summary", "Summary", List.of(), List.of(), List.of()))),
                        List.of(new ReportResultSlot("details", ReportSlotType.TABLE,
                                "sales", null, null, null, null, null, null))),
                Map.of("details", new ReportRepeatRegionResult(
                        "details",
                        List.of(new ReportRepeatRowResult(0, ReportScalar.text("SO-1001"),
                                Map.of("order_no", ReportScalar.text("SO-1001")), Map.of())),
                        List.of(),
                        Map.of())),
                null);
    }
}
