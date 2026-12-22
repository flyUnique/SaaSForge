package io.saasforge.app.reporting.web;

import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.MetricAggregation;
import io.saasforge.bi.domain.semantic.MetricEmptyValuePolicy;
import io.saasforge.reporting.application.catalog.ReportCatalogApplicationService;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.renderer.BuiltInReportRendererContributor;
import io.saasforge.reporting.application.renderer.ReportRendererCatalog;
import io.saasforge.reporting.application.port.ReportCatalogPage;
import io.saasforge.reporting.application.port.ReportDatasetContract;
import io.saasforge.reporting.application.port.ReportDatasetFieldContract;
import io.saasforge.reporting.application.port.ReportDatasetParameterContract;
import io.saasforge.reporting.application.port.ReportMetricContract;
import io.saasforge.reporting.domain.formula.ReportFunctionScope;
import io.saasforge.reporting.domain.formula.ReportFunctionSignature;
import io.saasforge.reporting.domain.formula.ReportValueType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReportCatalogWebMvcTest extends AbstractReportingWebMvcTest {

    @Autowired
    private ReportCatalogController controller;

    @MockitoBean
    private ReportRendererCatalog rendererCatalog;

    @MockitoBean
    private ReportAccessPolicy accessPolicy;

    @Test
    void rendererCatalogReturnsRegisteredDefinitions() throws Exception {
        when(rendererCatalog.definitions()).thenReturn(new BuiltInReportRendererContributor().definitions());

        mockMvc.perform(get("/api/v1/reports/catalog/renderers")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].rendererKey").value("operation_summary"))
                .andExpect(jsonPath("$.data[0].contractVersion").value("v1"))
                .andExpect(jsonPath("$.data[0].capabilities[0]").value("SCREEN"))
                .andExpect(jsonPath("$.data[1].rendererKey").value("operation_summary"))
                .andExpect(jsonPath("$.data[1].contractVersion").value("v2"))
                .andExpect(jsonPath("$.data[1].capabilities.length()").value(2))
                .andExpect(jsonPath("$.data[1].capabilities[0]").value("PRINT"))
                .andExpect(jsonPath("$.data[1].capabilities[1]").value("SCREEN"))
                .andExpect(jsonPath("$.data[1].configSchema.type").value("object"))
                .andExpect(jsonPath("$.data[1].configSchema.required[0]").value("density"))
                .andExpect(jsonPath("$.data[1].configSchema.required[1]").value("showSlotTitles"))
                .andExpect(jsonPath("$.data[1].configSchema.required[2]").value("emptyText"))
                .andExpect(jsonPath("$.data[1].configSchema.required[3]").value("tablePageSize"))
                .andExpect(jsonPath("$.data[1].configSchema.length()").value(4))
                .andExpect(jsonPath("$.data[1].configSchema.additionalProperties").value(false))
                .andExpect(jsonPath("$.data[1].configSchema.properties.length()").value(5))
                .andExpect(jsonPath("$.data[1].configSchema.properties.title.type").value("string"))
                .andExpect(jsonPath("$.data[1].configSchema.properties.density.type").value("string"))
                .andExpect(jsonPath("$.data[1].configSchema.properties.density.enum[0]").value("COMPACT"))
                .andExpect(jsonPath("$.data[1].configSchema.properties.density.enum[1]").value("COMFORTABLE"))
                .andExpect(jsonPath("$.data[1].configSchema.properties.showSlotTitles.type").value("boolean"))
                .andExpect(jsonPath("$.data[1].configSchema.properties.emptyText.type").value("string"))
                .andExpect(jsonPath("$.data[1].configSchema.properties.tablePageSize.type").value("integer"))
                .andExpect(jsonPath("$.data[1].defaultConfig.density").value("COMFORTABLE"))
                .andExpect(jsonPath("$.data[1].defaultConfig.showSlotTitles").value(true))
                .andExpect(jsonPath("$.data[1].defaultConfig.emptyText").value("暂无数据"))
                .andExpect(jsonPath("$.data[1].defaultConfig.tablePageSize").value(20))
                .andExpect(jsonPath("$.data[1].defaultConfig.length()").value(4));

        verify(accessPolicy).requireDefinitionManagement(any(), eq(ReportingPermissionCodes.RENDERER_READ));
    }

    @Test
    void exposesStaticCatalogRoutesWithoutFallingThroughToReportId() throws Exception {
        when(catalogService.pageDatasets(any(), any())).thenReturn(new ReportCatalogPage<>(
                List.of(dataset()), 1L, 0, 20));
        when(catalogService.pageMetrics(any(), any())).thenReturn(new ReportCatalogPage<>(
                List.of(metric()), 1L, 0, 20));
        when(catalogService.functions(any())).thenReturn(List.of(function()));
        when(catalogService.limits(any())).thenReturn(limits());

        mockMvc.perform(get("/api/v1/reports/catalog/datasets?keyword=sales")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].datasetId").value("11"))
                .andExpect(jsonPath("$.data.items[0].datasetVersionId").value("12"))
                .andExpect(jsonPath("$.data.items[0].inputParameters[0].parameterKey")
                        .value("report_region"))
                .andExpect(jsonPath("$.data.items[0].inputParameters[0].valueType")
                        .value("TEXT"))
                .andExpect(jsonPath("$.data.items[0].inputParameters[0].required")
                        .value(true));
        mockMvc.perform(get("/api/v1/reports/catalog/metrics?datasetId=11&keyword=revenue")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].metricId").value("21"))
                .andExpect(jsonPath("$.data.items[0].datasetId").value("11"));
        mockMvc.perform(get("/api/v1/reports/catalog/functions")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].name").value("SUM"));
        mockMvc.perform(get("/api/v1/reports/catalog/limits")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.inlineSnapshotBytes").value("1024"))
                .andExpect(jsonPath("$.data.hardInlineSnapshotBytes").value("2048"));

        verifyNoInteractions(definitionService);
    }

    @Test
    void readsAnExactDatasetVersionWithoutFallingBackToCatalogPageOne() throws Exception {
        when(catalogService.dataset(any(), eq(12L))).thenReturn(dataset());
        mockMvc.perform(get("/api/v1/reports/catalog/datasets/12")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.datasetVersionId").value("12"))
                .andExpect(jsonPath("$.data.datasetId").value("11"));
        mockMvc.perform(get("/api/v1/reports/catalog/datasets/0")
                        .header("Authorization", bearer()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unavailableDatasetIsAConflictAndRetainsTheCodeForPinnedVersionInspection() throws Exception {
        when(catalogService.dataset(any(), eq(12L))).thenThrow(
                new BiRuntimeException("BI_DEPENDENCY_UNAVAILABLE", "BI Dataset dependency is unavailable"));
        mockMvc.perform(get("/api/v1/reports/catalog/datasets/12")
                        .header("Authorization", bearer()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BI_DEPENDENCY_UNAVAILABLE"));
    }

    @Test
    void historicalMetadataRequiresBothReportAndVersionIdentifiers() throws Exception {
        when(catalogService.boundDataset(any(), eq(2L), eq(3L), eq(12L))).thenReturn(dataset());
        mockMvc.perform(get("/api/v1/reports/catalog/datasets/12/binding?reportId=2&reportVersionId=3")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.datasetVersionId").value("12"));
        mockMvc.perform(get("/api/v1/reports/catalog/datasets/12/binding?reportId=2&reportVersionId=0")
                        .header("Authorization", bearer()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void catalogPagesConvertWebBoundsToOffsets() throws Exception {
        when(catalogService.pageDatasets(any(), any())).thenReturn(new ReportCatalogPage<>(
                List.of(), 0L, 40, 20));

        mockMvc.perform(get("/api/v1/reports/catalog/datasets?pageNo=3&pageSize=20")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk());

        ArgumentCaptor<ReportCatalogApplicationService.DatasetCatalogQuery> query =
                ArgumentCaptor.forClass(ReportCatalogApplicationService.DatasetCatalogQuery.class);
        verify(catalogService).pageDatasets(any(), query.capture());
        assertThat(query.getValue().offset()).isEqualTo(40);
        assertThat(query.getValue().limit()).isEqualTo(20);
    }

    @Test
    void metricCatalogAllowsOmittedDatasetFilter() throws Exception {
        when(catalogService.pageMetrics(any(), any())).thenReturn(new ReportCatalogPage<>(
                List.of(), 0L, 0, 20));

        mockMvc.perform(get("/api/v1/reports/catalog/metrics?keyword=revenue")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk());

        ArgumentCaptor<ReportCatalogApplicationService.MetricCatalogQuery> query =
                ArgumentCaptor.forClass(ReportCatalogApplicationService.MetricCatalogQuery.class);
        verify(catalogService).pageMetrics(any(), query.capture());
        assertThat(query.getValue().datasetId()).isNull();
    }

    @Test
    void catalogRejectsInvalidPageBounds() throws Exception {
        mockMvc.perform(get("/api/v1/reports/catalog/datasets?pageSize=101")
                        .header("Authorization", bearer()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_INVALID_REQUEST"));

        verifyNoInteractions(catalogService);
    }

    @Test
    void reportingQueryTypeErrorsUseSanitizedInvalidRequest() throws Exception {
        mockMvc.perform(get("/api/v1/reports/catalog/datasets?pageNo=not-a-number")
                        .header("Authorization", bearer()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_INVALID_REQUEST"))
                .andExpect(jsonPath("$.message").value("REPORT_INVALID_REQUEST"));

        verifyNoInteractions(catalogService);
    }



    private static ReportDatasetContract dataset() {
        return new ReportDatasetContract(
                11L, "sales", "Sales", 12L, 3, "dataset-digest", 1000,
                List.of(new ReportDatasetParameterContract(
                        "report_region", ReportValueType.TEXT, true)),
                List.of(new ReportDatasetFieldContract("amount", ReportValueType.NUMBER))
        );
    }

    private static ReportMetricContract metric() {
        return new ReportMetricContract(
                21L, "revenue", "Revenue", 22L, 4, 11L, 12L, "amount",
                MetricAggregation.SUM, DimensionValueType.DECIMAL,
                MetricEmptyValuePolicy.ZERO, "metric-digest"
        );
    }

    private static ReportCatalogApplicationService.FunctionCatalogEntry function() {
        return new ReportCatalogApplicationService.FunctionCatalogEntry(
                "SUM",
                "1",
                List.of(new ReportCatalogApplicationService.FunctionParameterContract(
                        1, 1, List.of(Set.of(ReportValueType.NUMBER)), Set.of())),
                ReportValueType.NUMBER,
                ReportFunctionSignature.ReturnInference.FIXED,
                Set.of(ReportFunctionScope.DATASET),
                true
        );
    }

    private static ReportCatalogApplicationService.ReportLimitsCatalog limits() {
        return new ReportCatalogApplicationService.ReportLimitsCatalog(
                8, 8, 20, 20, 100, 10000, 100, 5000, 1000, 100000,
                1024L, 2048L, 100, 200, 100, 200, 100, 200, 100, 200,
                100, 200, 10, 200, Duration.ofSeconds(5), Duration.ofSeconds(10)
        );
    }

}
