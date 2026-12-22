package io.saasforge.app.bi.web;

import io.saasforge.bi.application.chart.BiChartData;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.dashboard.BiDashboardDefinitionView;
import io.saasforge.bi.application.dashboard.BiDashboardQueryCommand;
import io.saasforge.bi.application.dashboard.BiDashboardQueryResult;
import io.saasforge.bi.application.dashboard.BiWidgetResult;
import io.saasforge.bi.application.export.BiCsvExportService;
import io.saasforge.bi.application.export.BiExportFileReference;
import io.saasforge.bi.application.export.BiPngAuthorizationService;
import io.saasforge.bi.domain.dashboard.BiDashboard;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionAudit;
import io.saasforge.bi.domain.version.BiVersionStatus;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class BiViewerWebMvcTest extends AbstractBiWebMvcTest {

    private static final Instant NOW = Instant.parse("2026-08-18T08:00:00Z");
    private static final String DIGEST = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @Test
    void datasetScopeFailureIsWidgetErrorAndDoesNotChangeHttpStatus() throws Exception {
        when(publishedDashboardQueryService.query(any(), any())).thenReturn(new BiDashboardQueryResult(
                91L,
                3,
                List.of(
                        BiWidgetResult.error("restricted", "BI_DATA_SCOPE_DENIED", "denied", NOW),
                        BiWidgetResult.success("public", BiChartData.empty(), false, NOW)
                ),
                NOW,
                NOW,
                "trace-bi"
        ));

        mockMvc.perform(post("/api/v1/bi/dashboards/TEST_DASHBOARD/query")
                        .header("Authorization", channelBearer("bi:dashboard:view"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"filters\":{},\"widgetKeys\":[\"restricted\",\"public\"],\"forceRefresh\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.widgets[0].status").value("ERROR"))
                .andExpect(jsonPath("$.data.widgets[0].errorCode").value("BI_DATA_SCOPE_DENIED"))
                .andExpect(jsonPath("$.data.widgets[1].status").value("EMPTY"));
    }

    @Test
    void dashboardBaseOrExtraPermissionFailureIsRequestLevelForbidden() throws Exception {
        when(publishedDashboardQueryService.getPublished(any(), eq("TEST_DASHBOARD")))
                .thenThrow(new BiRuntimeException("BI_PERMISSION_DENIED", "forbidden"));

        mockMvc.perform(get("/api/v1/bi/dashboards/TEST_DASHBOARD/published")
                        .header("Authorization", channelBearer("bi:dashboard:view")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("BI_PERMISSION_DENIED"));

        mockMvc.perform(get("/api/v1/bi/dashboards/TEST_DASHBOARD/published")
                        .header("Authorization", channelBearer()))
                .andExpect(status().isForbidden());
    }

    @Test
    void listReturnsStringIdsAndBearerOnlyViewerSecurity() throws Exception {
        when(publishedDashboardQueryService.listPublished(any()))
                .thenReturn(List.of(definition("TEST_DASHBOARD", true, 10)));

        mockMvc.perform(get("/api/v1/bi/dashboards/published")
                        .header("Authorization", channelBearer("bi:dashboard:view")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].dashboardId").value("31"))
                .andExpect(jsonPath("$.data[0].dashboardVersionId").value("91"))
                .andExpect(jsonPath("$.data[0].revisionNo").value(3));

        stubApiKey("bi:dashboard:view");
        mockMvc.perform(get("/api/v1/bi/dashboards/published")
                        .header("X-Api-Key", "bi-viewer-api-key"))
                .andExpect(status().isForbidden());
    }

    @Test
    void queryRejectsUnknownKeysAndTooManyWidgetKeysBeforeService() throws Exception {
        mockMvc.perform(post("/api/v1/bi/dashboards/TEST_DASHBOARD/query")
                        .header("Authorization", channelBearer("bi:dashboard:view"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"filters\":{},\"tenantId\":\"9\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BI_INVALID_REQUEST"));

        mockMvc.perform(post("/api/v1/bi/dashboards/TEST_DASHBOARD/query")
                        .header("Authorization", channelBearer("bi:dashboard:view"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"filters\":{},\"widgetKeys\":" + widgetKeys(51) + "}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(publishedDashboardQueryService);
    }

    @Test
    void revisionMismatchIsConflictForCsvAndPngExports() throws Exception {
        when(csvExportService.export(any(), any()))
                .thenThrow(new BiRuntimeException(
                        "BI_DASHBOARD_REVISION_CHANGED", "Dashboard revision changed"));
        when(pngAuthorizationService.authorize(any(), eq("TEST_DASHBOARD"), eq(2)))
                .thenThrow(new BiRuntimeException(
                        "BI_DASHBOARD_REVISION_CHANGED", "Dashboard revision changed"));

        mockMvc.perform(post("/api/v1/bi/dashboards/TEST_DASHBOARD/exports/csv")
                        .header("Authorization", channelBearer(
                                "bi:dashboard:view", "bi:dashboard:export"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":2,\"filters\":{},\"widgetKeys\":[\"w1\"]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BI_DASHBOARD_REVISION_CHANGED"));

        mockMvc.perform(post("/api/v1/bi/dashboards/TEST_DASHBOARD/exports/png-authorizations")
                        .header("Authorization", channelBearer(
                                "bi:dashboard:view", "bi:dashboard:export"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":2}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BI_DASHBOARD_REVISION_CHANGED"));
    }

    @Test
    void exportsRequireViewAndExportAndReturnStableShapes() throws Exception {
        when(csvExportService.export(any(), any()))
                .thenReturn(new BiExportFileReference(
                        "file_csv_1", BiCsvExportService.BIZ_TYPE, "encoded-ref"));
        when(pngAuthorizationService.authorize(any(), eq("TEST_DASHBOARD"), eq(3)))
                .thenReturn(new BiPngAuthorizationService.Authorization(
                        "auth-1", Instant.parse("2026-08-18T08:05:00Z")));

        mockMvc.perform(post("/api/v1/bi/dashboards/TEST_DASHBOARD/exports/csv")
                        .header("Authorization", channelBearer("bi:dashboard:view"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":3,\"filters\":{},\"widgetKeys\":[\"w1\"]}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/bi/dashboards/TEST_DASHBOARD/exports/csv")
                        .header("Authorization", channelBearer(
                                "bi:dashboard:view", "bi:dashboard:export"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":3,\"filters\":{},\"widgetKeys\":[\"w1\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fileCode").value("file_csv_1"))
                .andExpect(jsonPath("$.data.bizType").value(BiCsvExportService.BIZ_TYPE))
                .andExpect(jsonPath("$.data.bizId").value("encoded-ref"))
                .andExpect(jsonPath("$.data.objectKey").doesNotExist());

        mockMvc.perform(post("/api/v1/bi/dashboards/TEST_DASHBOARD/exports/png-authorizations")
                        .header("Authorization", channelBearer(
                                "bi:dashboard:view", "bi:dashboard:export"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.authorizationId").value("auth-1"))
                .andExpect(jsonPath("$.data.expiresAt").value("2026-08-18 16:05:00"));
    }

    @Test
    void csvRequestRequiresExactRevision() throws Exception {
        mockMvc.perform(post("/api/v1/bi/dashboards/TEST_DASHBOARD/exports/csv")
                        .header("Authorization", channelBearer(
                                "bi:dashboard:view", "bi:dashboard:export"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"filters\":{},\"widgetKeys\":[\"w1\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BI_INVALID_REQUEST"));
    }

    @Test
    void queryCommandDoesNotCarryTrustedContextOverrides() throws Exception {
        when(publishedDashboardQueryService.query(any(), any()))
                .thenReturn(new BiDashboardQueryResult(
                        91L, 3, List.of(), NOW, NOW, "trace-bi"));

        mockMvc.perform(post("/api/v1/bi/dashboards/TEST_DASHBOARD/query")
                        .header("Authorization", channelBearer("bi:dashboard:view"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"filters\":{},\"widgetKeys\":[\"w1\"],\"forceRefresh\":true}"))
                .andExpect(status().isOk());

        ArgumentCaptor<BiDashboardQueryCommand> captor =
                ArgumentCaptor.forClass(BiDashboardQueryCommand.class);
        verify(publishedDashboardQueryService).query(any(), captor.capture());
        assertThat(captor.getValue().dashboardCode()).isEqualTo("TEST_DASHBOARD");
        assertThat(captor.getValue().widgetKeys()).containsExactly("w1");
        assertThat(captor.getValue().forceRefresh()).isTrue();
    }

    private static BiDashboardDefinitionView definition(
            String code,
            boolean isDefault,
            int displayOrder
    ) {
        BiDashboard dashboard = new BiDashboard(
                31L, 1L, code, "Dashboard", "desc", 91L, true,
                isDefault, displayOrder, 1001L, 1001L, NOW, NOW, 5L);
        BiDashboardVersion version = new BiDashboardVersion(
                91L,
                1L,
                31L,
                3,
                BiVersionStatus.PUBLISHED,
                "Dashboard",
                null,
                "desc",
                null,
                12,
                24,
                8,
                List.of(),
                List.of(),
                List.of(),
                DIGEST,
                new BiValidationResult(true, DIGEST, List.of(), NOW),
                new BiVersionAudit(1001L, 1001L, NOW, NOW, NOW, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 1001L),
                0L
        );
        return BiDashboardDefinitionView.of(dashboard, version, Map.of());
    }

    private static String widgetKeys(int count) {
        StringBuilder builder = new StringBuilder("[");
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append('"').append("w").append(i).append('"');
        }
        return builder.append(']').toString();
    }
}
