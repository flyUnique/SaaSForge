package io.saasforge.app.reporting.web;

import io.saasforge.reporting.application.operations.ReportOperationsOverview;
import io.saasforge.reporting.application.operations.ReportOperationsQuotaView;
import io.saasforge.reporting.application.operations.ReportOperationsTrends;
import io.saasforge.reporting.application.quota.ReportRuntimeOperation;
import io.saasforge.reporting.application.quota.ReportRuntimeQuotaScope;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReportOperationsWebMvcTest extends AbstractReportingWebMvcTest {

    @Test
    void exposesOverviewQuotasTrendsAndStringifiesIds() throws Exception {
        when(operationsService.overview(any())).thenReturn(new ReportOperationsOverview(
                2,
                1,
                3,
                new ReportOperationsOverview.Cache(12, 3, 4, 5, 1, 6, 0.8d),
                List.of(new ReportOperationsOverview.Storage("FILE_BACKED", 7, 2048, 1024)),
                List.of(new ReportOperationsOverview.Failure(
                        300L,
                        100L,
                        "monthly-sales",
                        "月度销售报表",
                        200L,
                        2,
                        "PUBLISHED",
                        "REPORT_DATASET_FAILED",
                        Instant.parse("2026-08-23T10:00:00Z"),
                        Instant.parse("2026-08-23T10:01:00Z")
                ))
        ));
        when(operationsService.quotas(any())).thenReturn(List.of(
                new ReportOperationsQuotaView(
                        ReportRuntimeOperation.EXECUTION,
                        ReportRuntimeQuotaScope.TENANT,
                        200,
                        12,
                        true,
                        null
                ),
                new ReportOperationsQuotaView(
                        ReportRuntimeOperation.EXPORT,
                        ReportRuntimeQuotaScope.TENANT,
                        100,
                        100,
                        false,
                        "REPORT_EXPORT_DAILY_LIMIT_EXCEEDED"
                )
        ));
        when(operationsService.trends(any())).thenReturn(new ReportOperationsTrends(List.of(
                new ReportOperationsTrends.Bucket(
                        Instant.parse("2026-08-23T09:00:00Z"),
                        8,
                        1,
                        2,
                        6,
                        4096
                )
        )));

        mockMvc.perform(get("/api/v1/reports/operations/overview")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.activeExecutions").value(2))
                .andExpect(jsonPath("$.data.cache.hitRate").value(0.8d))
                .andExpect(jsonPath("$.data.storage[0].storageType").value("FILE_BACKED"))
                .andExpect(jsonPath("$.data.failures[0].executionId").value("300"))
                .andExpect(jsonPath("$.data.failures[0].reportDefinitionId").value("100"))
                .andExpect(jsonPath("$.data.failures[0].reportCode").value("monthly-sales"))
                .andExpect(jsonPath("$.data.failures[0].reportName").value("月度销售报表"))
                .andExpect(jsonPath("$.data.failures[0].reportVersionId").value("200"))
                .andExpect(jsonPath("$.data.failures[0].reportRevisionNo").value(2))
                .andExpect(jsonPath("$.data.failures[0].reportVersionStatus").value("PUBLISHED"));

        mockMvc.perform(get("/api/v1/reports/operations/quotas")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].operation").value("EXECUTION"))
                .andExpect(jsonPath("$.data[0].allowed").value(true))
                .andExpect(jsonPath("$.data[1].reasonCode").value("REPORT_EXPORT_DAILY_LIMIT_EXCEEDED"));

        mockMvc.perform(get("/api/v1/reports/operations/trends")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.buckets[0].bucketStart").value("2026-08-23 17:00:00"))
                .andExpect(jsonPath("$.data.buckets[0].snapshotBytes").value(4096));
    }

    @Test
    void cacheInvalidateDelegatesVersionScopedCommand() throws Exception {
        when(operationsService.invalidateCache(any(), any())).thenReturn(
                new ReportOperationsOverview.Cache(1, 2, 3, 4, 0, 5, 0.333d));

        mockMvc.perform(post("/api/v1/reports/operations/cache/invalidate")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reportVersionId\":\"200\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.invalidations").value(4))
                .andExpect(jsonPath("$.data.estimatedSize").value(5));

        ArgumentCaptor<io.saasforge.reporting.application.operations.InvalidateReportPlanCacheCommand> command =
                ArgumentCaptor.forClass(
                        io.saasforge.reporting.application.operations.InvalidateReportPlanCacheCommand.class);
        verify(operationsService).invalidateCache(any(), command.capture());
        assertThat(command.getValue().reportVersionId()).isEqualTo(200L);
    }

    @Test
    void operationsRoutesRejectAnonymousCustomerAndApiKeyCallers() throws Exception {
        mockMvc.perform(get("/api/v1/reports/operations/overview"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/reports/operations/overview")
                        .header("Authorization", bearer(customerContext())))
                .andExpect(status().isForbidden());
        stubApiKey();
        mockMvc.perform(get("/api/v1/reports/operations/overview")
                        .header("X-Api-Key", "test-key"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(operationsService);
    }
}
