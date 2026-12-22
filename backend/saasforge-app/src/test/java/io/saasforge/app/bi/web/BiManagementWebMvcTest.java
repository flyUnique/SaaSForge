package io.saasforge.app.bi.web;

import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.dashboard.BiDashboardApplicationService;
import io.saasforge.bi.application.dataset.BiDatasetApplicationService;
import io.saasforge.bi.application.dataset.PublishedBiDatasetReadResult;
import io.saasforge.bi.application.port.BiDatasetExecutionStamp;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetRow;
import io.saasforge.bi.application.chart.BiChartData;
import io.saasforge.bi.application.chart.BiChartApplicationService;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.chart.BiChartDimensionBinding;
import io.saasforge.bi.domain.chart.BiChartDimensionRole;
import io.saasforge.bi.domain.chart.BiChartMetricBinding;
import io.saasforge.bi.domain.chart.BiChartMetricRole;
import io.saasforge.bi.domain.chart.BiChartSort;
import io.saasforge.bi.domain.chart.BiChartSortTarget;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiNullOrder;
import io.saasforge.bi.domain.chart.BiSortDirection;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardFilter;
import io.saasforge.bi.domain.dashboard.BiDashboardFilterBinding;
import io.saasforge.bi.domain.dashboard.BiDashboardRendererSpec;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.dashboard.DashboardLayout;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.dataset.DatasetParameterBinding;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.TimeGranularity;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionAudit;
import io.saasforge.bi.domain.version.BiVersionStatus;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class BiManagementWebMvcTest extends AbstractBiWebMvcTest {

    private static final Instant NOW = Instant.parse("2026-08-18T08:00:00Z");
    private static final String DIGEST = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @Test
    void viewerCannotReadDashboardDraftOrDependencyMetadata() throws Exception {
        mockMvc.perform(get("/api/v1/bi/dashboard-versions/91")
                        .header("Authorization", channelBearer("bi:dashboard:view")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("BI_CONTROL_PLANE_DENIED"));

        verifyNoInteractions(dashboardService);
    }

    @Test
    void publisherCanInspectAndPublishButCannotEdit() throws Exception {
        when(dashboardService.getVersion(any(), eq(91L))).thenReturn(dashboardVersion());
        when(dashboardService.publish(any(), any())).thenReturn(dashboardVersion());

        mockMvc.perform(get("/api/v1/bi/dashboard-versions/91")
                        .header("Authorization", adminBearer("bi:dashboard:read", "bi:dashboard:publish")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value("91"))
                .andExpect(jsonPath("$.data.versionNo").value("0"));

        mockMvc.perform(post("/api/v1/bi/dashboard-versions/91/publish")
                        .header("Authorization", adminBearer("bi:dashboard:read", "bi:dashboard:publish"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersionNo\":\"0\",\"expectedDashboardVersionNo\":\"3\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/v1/bi/dashboard-versions/91")
                        .header("Authorization", adminBearer("bi:dashboard:read", "bi:dashboard:publish"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validDashboardDraftJson()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("BI_PERMISSION_DENIED"));
    }

    @Test
    void chartVersionDetailIncludesEditableBindingsStyleSortTopNAndValidation() throws Exception {
        when(chartService.getVersion(any(), eq(51L))).thenReturn(chartVersion());

        mockMvc.perform(get("/api/v1/bi/chart-versions/51")
                        .header("Authorization", adminBearer("bi:chart:read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value("51"))
                .andExpect(jsonPath("$.data.dimensions[0].dimensionVersionId").value("301"))
                .andExpect(jsonPath("$.data.dimensions[0].role").value("CATEGORY"))
                .andExpect(jsonPath("$.data.dimensions[0].orderNo").value(0))
                .andExpect(jsonPath("$.data.dimensions[0].timeGranularity").value("DAY"))
                .andExpect(jsonPath("$.data.metrics[0].metricVersionId").value("401"))
                .andExpect(jsonPath("$.data.metrics[0].role").value("VALUE"))
                .andExpect(jsonPath("$.data.metrics[0].orderNo").value(0))
                .andExpect(jsonPath("$.data.sort.target").value("DIMENSION"))
                .andExpect(jsonPath("$.data.sort.bindingOrder").value(0))
                .andExpect(jsonPath("$.data.sort.direction").value("ASC"))
                .andExpect(jsonPath("$.data.sort.nullOrder").value("LAST"))
                .andExpect(jsonPath("$.data.style.legend").value(true))
                .andExpect(jsonPath("$.data.style.presentation").value("metric-card-grid"))
                .andExpect(jsonPath("$.data.topN").value(5))
                .andExpect(jsonPath("$.data.validation.contentDigest").value(DIGEST));
    }

    @Test
    void dashboardVersionDetailIncludesEditableDefinitionAndValidation() throws Exception {
        when(dashboardService.getVersion(any(), eq(91L))).thenReturn(dashboardVersion());

        mockMvc.perform(get("/api/v1/bi/dashboard-versions/91")
                        .header("Authorization", adminBearer("bi:dashboard:read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.widgets[0].widgetKey").value("overview"))
                .andExpect(jsonPath("$.data.widgets[0].chartVersionId").value("51"))
                .andExpect(jsonPath("$.data.widgets[0].titleOverride").value("经营总览"))
                .andExpect(jsonPath("$.data.filters[0].filterKey").value("region"))
                .andExpect(jsonPath("$.data.filters[0].defaultValue").value("HK"))
                .andExpect(jsonPath("$.data.filterBindings[0].filterKey").value("region"))
                .andExpect(jsonPath("$.data.filterBindings[0].dimensionVersionId").value("301"))
                .andExpect(jsonPath("$.data.rendererType").value("CUSTOM"))
                .andExpect(jsonPath("$.data.rendererKey").value("SUMMARY_PANEL"))
                .andExpect(jsonPath("$.data.rendererConfig.slots.overview").value("overview"))
                .andExpect(jsonPath("$.data.rendererConfig.options.subtitle").value("日报经营指标"))
                .andExpect(jsonPath("$.data.validation.contentDigest").value(DIGEST));
    }

    @Test
    void dashboardFilterDefaultsKeepExactDecimalAndNanosecondInstantThroughReadAndTypedWrite() throws Exception {
        String exact = "9007199254740993.123456789012345678901234567890";
        Instant fractional = Instant.parse("2026-08-18T08:00:00.123456789Z");
        var filters = List.of(
                new BiDashboardFilter("amount", "Amount", DimensionValueType.DECIMAL, DimensionFilterOperator.EQ,
                        false, new BiScalar(BiScalarType.DECIMAL, new BigDecimal(exact))),
                new BiDashboardFilter("seen", "Seen", DimensionValueType.DATETIME, DimensionFilterOperator.EQ,
                        false, new BiScalar(BiScalarType.INSTANT, fractional)));
        var version = BiDashboardVersion.draft(91L, 1L, 31L, 1, "Precise filters", null, null, null,
                DashboardLayout.standard(), List.of(), filters, List.of(), 1001L, NOW);
        when(dashboardService.getVersion(any(), eq(91L))).thenReturn(version);
        String response = mockMvc.perform(get("/api/v1/bi/dashboard-versions/91")
                        .header("Authorization", adminBearer("bi:dashboard:read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.filters[0].defaultValue").isString())
                .andExpect(jsonPath("$.data.filters[0].defaultValue").value(exact))
                .andExpect(jsonPath("$.data.filters[1].defaultValue").value(fractional.toString()))
                .andReturn().getResponse().getContentAsString();
        var returned = objectMapper.readTree(response).path("data").path("filters");
        Map<String, Object> request = Map.of("expectedVersionNo", "0", "title", "Precise filters",
                "rendererType", "GRID", "rendererConfig", Map.of(),
                "layout", Map.of("columns", 12, "rowHeight", 24, "gap", 8),
                "widgets", List.of(), "filterBindings", List.of(), "filters", List.of(
                        Map.of("filterKey", "amount", "label", "Amount", "valueType", "DECIMAL", "operator", "EQ", "required", false,
                                "defaultValue", Map.of("type", "DECIMAL", "value", returned.get(0).path("defaultValue").textValue())),
                        Map.of("filterKey", "seen", "label", "Seen", "valueType", "DATETIME", "operator", "EQ", "required", false,
                                "defaultValue", Map.of("type", "INSTANT", "value", returned.get(1).path("defaultValue").textValue()))));
        when(dashboardService.updateDraft(any(), any())).thenReturn(version);
        mockMvc.perform(put("/api/v1/bi/dashboard-versions/91")
                        .header("Authorization", adminBearer("bi:dashboard:write"))
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.filters[0].defaultValue").value(exact))
                .andExpect(jsonPath("$.data.filters[1].defaultValue").value(fractional.toString()));
        var command = ArgumentCaptor.forClass(BiDashboardApplicationService.UpdateDraftCommand.class);
        verify(dashboardService).updateDraft(any(), command.capture());
        assertThat(command.getValue().filters()).isEqualTo(filters);
    }

    @Test
    void dashboardDraftEndpointsRoundTripRendererMetadata() throws Exception {
        when(dashboardService.create(any(), any())).thenReturn(
                new BiDashboardApplicationService.DashboardCreation(
                        org.mockito.Mockito.mock(
                                io.saasforge.bi.domain.dashboard.BiDashboard.class),
                        dashboardVersion()));

        mockMvc.perform(post("/api/v1/bi/dashboards")
                        .header("Authorization", adminBearer("bi:dashboard:write"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "DASH_CUSTOM",
                                  "name": "Custom",
                                  "description": "desc",
                                  "title": "Custom Dashboard",
                                  "subtitle": "sub",
                                  "versionDescription": "v1",
                                  "viewPermissionCode": null,
                                  "rendererType": "CUSTOM",
                                  "rendererKey": "SUMMARY_PANEL",
                                  "rendererConfig": {
                                    "slots": {"overview": "overview"},
                                    "options": {"subtitle": "日报经营指标"}
                                  },
                                  "layout": {"columns": 12, "rowHeight": 24, "gap": 8},
                                  "widgets": [],
                                  "filters": [],
                                  "filterBindings": []
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rendererType").value("CUSTOM"))
                .andExpect(jsonPath("$.data.rendererKey").value("SUMMARY_PANEL"))
                .andExpect(jsonPath("$.data.rendererConfig.slots.overview")
                        .value("overview"));

        ArgumentCaptor<BiDashboardApplicationService.CreateCommand> create =
                ArgumentCaptor.forClass(BiDashboardApplicationService.CreateCommand.class);
        verify(dashboardService).create(any(), create.capture());
        assertThat(create.getValue().rendererSpec()).isEqualTo(BiDashboardRendererSpec.custom(
                "SUMMARY_PANEL",
                "{\"options\":{\"subtitle\":\"日报经营指标\"},\"slots\":{\"overview\":\"overview\"}}"));

        when(dashboardService.updateDraft(any(), any())).thenReturn(dashboardVersion());

        mockMvc.perform(put("/api/v1/bi/dashboard-versions/91")
                        .header("Authorization", adminBearer("bi:dashboard:write"))
                        .contentType(MediaType.APPLICATION_JSON)
                .content(validDashboardDraftJson()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rendererType").value("CUSTOM"))
                .andExpect(jsonPath("$.data.rendererConfig.slots.overview")
                        .value("overview"));

        ArgumentCaptor<BiDashboardApplicationService.UpdateDraftCommand> update =
                ArgumentCaptor.forClass(BiDashboardApplicationService.UpdateDraftCommand.class);
        verify(dashboardService).updateDraft(any(), update.capture());
        assertThat(update.getValue().rendererSpec()).isEqualTo(BiDashboardRendererSpec.custom(
                "SUMMARY_PANEL",
                "{\"options\":{\"subtitle\":\"日报经营指标\"},\"slots\":{\"overview\":\"overview\"}}"));
    }

    @Test
    void metadataPutRejectsOnlineStateFields() throws Exception {
        mockMvc.perform(put("/api/v1/bi/datasets/31")
                        .header("Authorization", adminBearer("bi:dataset:write"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Test\",\"description\":\"desc\",\"enabled\":true,\"expectedVersionNo\":\"0\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BI_INVALID_REQUEST"));

        verifyNoInteractions(datasetService);
    }

    @Test
    void apiKeyIsRejectedEvenWithControlPermission() throws Exception {
        stubApiKey("bi:dataset:read");

        mockMvc.perform(get("/api/v1/bi/datasets")
                        .header("X-Api-Key", "test-key"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verifyNoInteractions(datasetService);
    }

    @Test
    void superAdminBypassesTenantAndPermissionChecks() throws Exception {
        when(datasetService.get(any(), eq(31L))).thenReturn(dataset());

        mockMvc.perform(get("/api/v1/bi/datasets/31")
                        .header("Authorization", superAdminBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.datasetId").value("31"));
    }

    @Test
    void pageSizeAboveOneHundredIsRejectedBeforeServiceCall() throws Exception {
        mockMvc.perform(get("/api/v1/bi/datasets?pageNo=1&pageSize=101")
                        .header("Authorization", adminBearer("bi:dataset:read")))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(datasetService);
    }

    @Test
    void listAndDetailEmitIdsAndVersionsAsStrings() throws Exception {
        when(datasetService.page(any(), eq(null), eq(null), eq(null), eq(0), eq(20)))
                .thenReturn(new BiDatasetApplicationService.DatasetPage(List.of(dataset()), 1L));

        mockMvc.perform(get("/api/v1/bi/datasets")
                        .header("Authorization", adminBearer("bi:dataset:read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].datasetId").value("31"))
                .andExpect(jsonPath("$.data.items[0].versionNo").value("5"));
    }

    @Test
    void writeOnlyUserCannotPublishOrEnable() throws Exception {
        mockMvc.perform(post("/api/v1/bi/datasets/31/enable")
                        .header("Authorization", adminBearer("bi:dataset:write"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersionNo\":\"5\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/bi/dataset-versions/91/publish")
                        .header("Authorization", adminBearer("bi:dataset:write"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersionNo\":\"0\",\"expectedDatasetVersionNo\":\"5\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void publishedQueryCatalogRequiresDatasetWriteWithoutDataExchangePermission() throws Exception {
        when(queryCatalogService.list(any())).thenReturn(List.of(new BiPublishedQuery(7000L, "test_bi_query", 7001L, 1, DIGEST, 8000L, 8001L, DIGEST, "{\"type\":\"object\",\"properties\":{}}", "[{\"name\":\"amount\",\"type\":\"decimal\",\"sensitive\":false}]", 100, 30, "order:order", BiDataScopeEnforcement.DATABASE_POLICY, DIGEST)));

        mockMvc.perform(get("/api/v1/bi/published-query-catalog")
                        .header("Authorization", adminBearer("bi:dataset:write")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].queryVersionId").value("7001"))
                .andExpect(jsonPath("$.data[0].queryCode").value("test_bi_query"))
                .andExpect(jsonPath("$.data[0].parameterSchemaSnapshot")
                        .value("{\"type\":\"object\",\"properties\":{}}"))
                .andExpect(jsonPath("$.data[0].outputSchemaSnapshot")
                        .value("[{\"name\":\"amount\",\"type\":\"decimal\",\"sensitive\":false}]"));

        verify(queryCatalogService).list(any());
    }

    @Test
    void datasetVersionDetailIncludesViewerFilterKeys() throws Exception {
        when(datasetService.getVersion(any(), eq(91L))).thenReturn(datasetVersion());

        mockMvc.perform(get("/api/v1/bi/dataset-versions/91")
                        .header("Authorization", adminBearer("bi:dataset:read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bindings[0].name").value("region"))
                .andExpect(jsonPath("$.data.bindings[0].type").value("VIEWER_FILTER"))
                .andExpect(jsonPath("$.data.bindings[0].value").value("HK"))
                .andExpect(jsonPath("$.data.bindings[0].viewerFilterKey")
                        .value("region_filter"))
                .andExpect(jsonPath("$.data.bindings[0].required").value(false));
    }

    @Test
    void datasetBindingsKeepExactDecimalFixedDefaultAndIntegerCarriersThroughReadAndWrite() throws Exception {
        String exact = "9007199254740993.123456789012345678901234567890";
        var decimal = new BiScalar(BiScalarType.DECIMAL, new BigDecimal(exact));
        var version = datasetVersionWithBindings(List.of(
                DatasetParameterBinding.fixed("a_fixed", true, decimal),
                DatasetParameterBinding.viewerFilter("b_default", "amount", false, decimal),
                DatasetParameterBinding.fixed("c_id", true, new BiScalar(BiScalarType.INTEGER, Long.MAX_VALUE))),
                "{\"type\":\"object\",\"properties\":{\"a_fixed\":{\"type\":\"number\"},\"b_default\":{\"type\":\"number\"},\"c_id\":{\"type\":\"integer\"}}}");
        when(datasetService.getVersion(any(), eq(91L))).thenReturn(version);
        String response = mockMvc.perform(get("/api/v1/bi/dataset-versions/91")
                        .header("Authorization", adminBearer("bi:dataset:read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bindings[0].value").isString())
                .andExpect(jsonPath("$.data.bindings[0].value").value(exact))
                .andExpect(jsonPath("$.data.bindings[1].value").isString())
                .andExpect(jsonPath("$.data.bindings[1].value").value(exact))
                .andExpect(jsonPath("$.data.bindings[2].value").value(Long.toString(Long.MAX_VALUE)))
                .andReturn().getResponse().getContentAsString();
        var returned = objectMapper.readTree(response).path("data").path("bindings");
        when(datasetService.updateDraft(any(), any())).thenReturn(version);
        Map<String, Object> request = Map.of("expectedVersionNo", "0", "queryVersionId", "7001",
                "maxRows", 100, "queryTimeoutSeconds", 30, "cacheTtlSeconds", 180, "bindings", List.of(
                        Map.of("parameterName", "a_fixed", "bindingType", "FIXED", "required", true,
                                "fixedValue", Map.of("type", "DECIMAL", "value", returned.get(0).path("value").textValue())),
                        Map.of("parameterName", "b_default", "bindingType", "VIEWER_FILTER", "viewerFilterKey", "amount", "required", false,
                                "defaultValue", Map.of("type", "DECIMAL", "value", returned.get(1).path("value").textValue())),
                        Map.of("parameterName", "c_id", "bindingType", "FIXED", "required", true,
                                "fixedValue", Map.of("type", "INTEGER", "value", returned.get(2).path("value").textValue()))));
        mockMvc.perform(put("/api/v1/bi/dataset-versions/91")
                        .header("Authorization", adminBearer("bi:dataset:write"))
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk());
        var command = ArgumentCaptor.forClass(BiDatasetApplicationService.UpdateDraftCommand.class);
        verify(datasetService).updateDraft(any(), command.capture());
        assertThat(command.getValue().bindings()).isEqualTo(version.parameterBindings());
    }

    @Test
    void fractionalInstantDatasetBindingKeepsNanosWhileWholeSecondsKeepExistingDisplayFormat() throws Exception {
        Instant fractional = Instant.parse("2026-08-18T08:00:00.123456789Z");
        var version = datasetVersionWithBindings(List.of(
                DatasetParameterBinding.fixed("a_fractional", true, new BiScalar(BiScalarType.INSTANT, fractional)),
                DatasetParameterBinding.fixed("b_whole", true, new BiScalar(BiScalarType.INSTANT, NOW))),
                "{\"type\":\"object\",\"properties\":{\"a_fractional\":{\"type\":\"string\",\"format\":\"date-time\"},\"b_whole\":{\"type\":\"string\",\"format\":\"date-time\"}}}");
        when(datasetService.getVersion(any(), eq(91L))).thenReturn(version);
        String response = mockMvc.perform(get("/api/v1/bi/dataset-versions/91")
                        .header("Authorization", adminBearer("bi:dataset:read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bindings[0].value").value(fractional.toString()))
                .andExpect(jsonPath("$.data.bindings[1].value").value("2026-08-18 16:00:00"))
                .andReturn().getResponse().getContentAsString();
        var returned = objectMapper.readTree(response).path("data").path("bindings");
        when(datasetService.updateDraft(any(), any())).thenReturn(version);
        Map<String, Object> request = Map.of("expectedVersionNo", "0", "queryVersionId", "7001",
                "maxRows", 100, "queryTimeoutSeconds", 30, "cacheTtlSeconds", 180, "bindings", List.of(
                        Map.of("parameterName", "a_fractional", "bindingType", "FIXED", "required", true,
                                "fixedValue", Map.of("type", "INSTANT", "value", returned.get(0).path("value").textValue())),
                        Map.of("parameterName", "b_whole", "bindingType", "FIXED", "required", true,
                                "fixedValue", Map.of("type", "INSTANT", "value", returned.get(1).path("value").textValue()))));
        mockMvc.perform(put("/api/v1/bi/dataset-versions/91")
                        .header("Authorization", adminBearer("bi:dataset:write"))
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk());
        var command = ArgumentCaptor.forClass(BiDatasetApplicationService.UpdateDraftCommand.class);
        verify(datasetService).updateDraft(any(), command.capture());
        assertThat(command.getValue().bindings()).isEqualTo(version.parameterBindings());
    }

    @Test
    void validationResponseUsesTheSameContractAsVersionDetails() throws Exception {
        when(datasetService.validate(any(), eq(91L), eq(0L)))
                .thenReturn(new BiValidationResult(true, DIGEST, List.of(), NOW));

        mockMvc.perform(post("/api/v1/bi/dataset-versions/91/validate")
                        .header("Authorization", adminBearer("bi:dataset:write"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersionNo\":\"0\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.contentDigest").value(DIGEST))
                .andExpect(jsonPath("$.data.validatedAt").value("2026-08-18 16:00:00"))
                .andExpect(jsonPath("$.data.validatedDigest").doesNotExist());
    }

    @Test
    void managementPreviewMapsDefinitionThroughTheVersionDto() throws Exception {
        when(dashboardService.managementPreview(any(), any())).thenReturn(
                new BiDashboardApplicationService.DashboardPreview(dashboardVersion(),
                        new BiValidationResult(true, DIGEST, List.of(), NOW)));

        mockMvc.perform(post("/api/v1/bi/dashboard-versions/91/preview")
                        .header("Authorization", adminBearer("bi:dashboard:write"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersionNo\":\"0\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.definition.versionId").value("91"))
                .andExpect(jsonPath("$.data.definition.rendererType").exists())
                .andExpect(jsonPath("$.data.definition.rendererConfig").exists())
                .andExpect(jsonPath("$.data.definition.rendererSpec").doesNotExist())
                .andExpect(jsonPath("$.data.definition.appId").doesNotExist())
                .andExpect(jsonPath("$.data.validation.contentDigest").value(DIGEST));
    }

    @Test
    void validationErrorsMapToUnprocessableAndConflictsMapToConflict() throws Exception {
        when(datasetService.validate(any(), eq(91L), eq(0L)))
                .thenThrow(new BiRuntimeException("BI_VALIDATION_FAILED", "validation failed"));
        when(datasetService.publish(any(), eq(91L), eq(0L), eq(5L)))
                .thenThrow(new BiRuntimeException("BI_VERSION_CONFLICT", "version conflict"));

        mockMvc.perform(post("/api/v1/bi/dataset-versions/91/validate")
                        .header("Authorization", adminBearer("bi:dataset:write"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersionNo\":\"0\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("BI_VALIDATION_FAILED"));

        mockMvc.perform(post("/api/v1/bi/dataset-versions/91/publish")
                        .header("Authorization", adminBearer("bi:dataset:publish"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersionNo\":\"0\",\"expectedDatasetVersionNo\":\"5\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BI_VERSION_CONFLICT"));
    }

    @Test
    void mutationBodiesRejectTrustedContextFields() throws Exception {
        mockMvc.perform(post("/api/v1/bi/datasets")
                        .header("Authorization", adminBearer("bi:dataset:write"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"DS","name":"Dataset","description":"desc","queryVersionId":"7","bindings":[],"maxRows":100,"queryTimeoutSeconds":10,"cacheTtlSeconds":60,"tenantId":"9"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BI_INVALID_REQUEST"));
    }

    @Test
    void deleteDraftUsesExpectedVersionQueryParameter() throws Exception {
        mockMvc.perform(delete("/api/v1/bi/dataset-versions/91?expectedVersionNo=0")
                        .header("Authorization", adminBearer("bi:dataset:write")))
                .andExpect(status().isOk());

        verify(datasetService).discardDraft(any(), eq(91L), eq(0L));
    }

    @Test
    void controllerMapsStringVersionNumbersToLongCommands() throws Exception {
        mockMvc.perform(post("/api/v1/bi/datasets/31/enable")
                        .header("Authorization", adminBearer("bi:dataset:publish"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersionNo\":\"5\"}"))
                .andExpect(status().isOk());

        verify(datasetService).enable(any(), eq(31L), eq(5L));
    }

    @Test
    void datasetPreviewOmitsBlankViewerFiltersBeforeApplicationService() throws Exception {
        when(datasetService.preview(any(), any())).thenReturn(new BiDatasetQueryResult(
                List.of(), List.of(), NOW));

        mockMvc.perform(post("/api/v1/bi/dataset-versions/91/preview")
                        .header("Authorization", adminBearer("bi:dataset:write"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "viewerFilterValues": {
                                    "start_date": "",
                                    "region": {"type": "STRING", "value": "ALL"}
                                  }
                                }
                                """))
                .andExpect(status().isOk());

        ArgumentCaptor<BiDatasetApplicationService.PreviewDatasetCommand> captor =
                ArgumentCaptor.forClass(BiDatasetApplicationService.PreviewDatasetCommand.class);
        verify(datasetService).preview(any(), captor.capture());
        assertThat(captor.getValue().viewerFilterValues())
                .containsEntry("region", new BiScalar(BiScalarType.STRING, "ALL"))
                .doesNotContainKey("start_date");
    }

    @Test
    void publishedDatasetPreviewUsesExactNativeReaderAndTypedViewerFilters() throws Exception {
        BiDatasetQueryResult rows = new BiDatasetQueryResult(List.of("region"), List.of(), NOW);
        when(publishedBiReadService.loadPinnedDataset(any(), eq(91L), any(), eq(true)))
                .thenReturn(new PublishedBiDatasetReadResult(datasetVersion(), rows, false,
                        NOW, new BiDatasetExecutionStamp(DIGEST)));

        mockMvc.perform(post("/api/v1/bi/published-dataset-versions/91/preview")
                        .header("Authorization", adminBearer("bi:dataset:write"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"viewerFilterValues":{"region":{"type":"STRING","value":"HK"}}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.columns[0]").value("region"))
                .andExpect(jsonPath("$.data.refreshedAt").value("2026-08-18 16:00:00"));

        ArgumentCaptor<io.saasforge.security.SecurityContext> trusted =
                ArgumentCaptor.forClass(io.saasforge.security.SecurityContext.class);
        verify(publishedBiReadService).loadPinnedDataset(trusted.capture(), eq(91L),
                eq(Map.of("region", new BiScalar(BiScalarType.STRING, "HK"))), eq(true));
        assertThat(trusted.getValue().appId()).isEqualTo(1L);
        assertThat(trusted.getValue().tenantId()).isEqualTo(1L);
        verifyNoInteractions(datasetService);
    }

    @Test
    void publishedDatasetPreviewKeepsDatasetWritePermissionAndTrustedRequestBoundary() throws Exception {
        mockMvc.perform(post("/api/v1/bi/published-dataset-versions/91/preview")
                        .header("Authorization", adminBearer("bi:dataset:read", "bi:chart:write"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"viewerFilterValues\":{}}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("BI_PERMISSION_DENIED"));
        mockMvc.perform(post("/api/v1/bi/published-dataset-versions/91/preview")
                        .header("Authorization", adminBearer("bi:dataset:write"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"viewerFilterValues\":{},\"appId\":\"2\",\"tenantId\":\"3\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BI_INVALID_REQUEST"));
        verifyNoInteractions(publishedBiReadService);
    }

    @Test
    void chartPreviewReadsNativeTypedRowsWithoutLosingDecimalOrLongPrecision() throws Exception {
        String exact = "9007199254740993.123456789012345678901234567890";
        BiDatasetQueryResult rows = new BiDatasetQueryResult(List.of("amount", "id"),
                List.of(new BiDatasetRow(Map.of("amount", new BiScalar(BiScalarType.DECIMAL, new BigDecimal(exact)),
                        "id", new BiScalar(BiScalarType.INTEGER, Long.MAX_VALUE)))), NOW);
        when(publishedBiReadService.loadPinnedDataset(any(), eq(91L), any(), eq(true)))
                .thenReturn(new PublishedBiDatasetReadResult(datasetVersion(), rows, false, NOW,
                        new BiDatasetExecutionStamp(DIGEST)));
        String response = mockMvc.perform(post("/api/v1/bi/published-dataset-versions/91/preview")
                        .header("Authorization", adminBearer("bi:dataset:write"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"viewerFilterValues\":{}}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var result = objectMapper.readTree(response).path("data");
        assertThat(result.at("/rows/0/values/amount/value").asText()).isEqualTo(exact);
        when(chartService.preview(any(), any())).thenReturn(BiChartData.empty());
        mockMvc.perform(post("/api/v1/bi/chart-versions/92/preview")
                        .header("Authorization", adminBearer("bi:chart:write"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersionNo\":\"7\",\"filters\":[],\"result\":" + result + "}"))
                .andExpect(status().isOk());
        ArgumentCaptor<BiChartApplicationService.PreviewCommand> command =
                ArgumentCaptor.forClass(BiChartApplicationService.PreviewCommand.class);
        verify(chartService).preview(any(), command.capture());
        assertThat(command.getValue().result()).isEqualTo(rows);
    }

    @Test
    void datasetPreviewParsesTypedViewerFiltersBeforeApplicationService() throws Exception {
        when(datasetService.preview(any(), any())).thenReturn(new BiDatasetQueryResult(
                List.of(), List.of(), NOW));

        mockMvc.perform(post("/api/v1/bi/dataset-versions/91/preview")
                        .header("Authorization", adminBearer("bi:dataset:write"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "viewerFilterValues": {
                                    "start_date": {"type": "DATE", "value": "2026-08-24"},
                                    "amount": {"type": "DECIMAL", "value": "12.30"},
                                    "quantity": {"type": "INTEGER", "value": "7"},
                                    "enabled": {"type": "BOOLEAN", "value": true}
                                  }
                                }
                                """))
                .andExpect(status().isOk());

        ArgumentCaptor<BiDatasetApplicationService.PreviewDatasetCommand> captor =
                ArgumentCaptor.forClass(BiDatasetApplicationService.PreviewDatasetCommand.class);
        verify(datasetService).preview(any(), captor.capture());
        assertThat(captor.getValue().viewerFilterValues()).containsAllEntriesOf(Map.of(
                "start_date", new BiScalar(BiScalarType.DATE, LocalDate.parse("2026-08-24")),
                "amount", new BiScalar(BiScalarType.DECIMAL, new BigDecimal("12.30")),
                "quantity", new BiScalar(BiScalarType.INTEGER, 7L),
                "enabled", new BiScalar(BiScalarType.BOOLEAN, true)));
    }

    @Test
    void dashboardNavigationRequiresPublishPermission() throws Exception {
        mockMvc.perform(put("/api/v1/bi/dashboards/31/navigation")
                        .header("Authorization", adminBearer("bi:dashboard:write"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"isDefault\":true,\"displayOrder\":10,\"expectedVersionNo\":\"5\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(put("/api/v1/bi/dashboards/31/navigation")
                        .header("Authorization", adminBearer("bi:dashboard:publish"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"isDefault\":true,\"displayOrder\":10,\"expectedVersionNo\":\"5\"}"))
                .andExpect(status().isOk());

        ArgumentCaptor<BiDashboardApplicationService.NavigationCommand> captor =
                ArgumentCaptor.forClass(BiDashboardApplicationService.NavigationCommand.class);
        verify(dashboardService).updateNavigation(any(), captor.capture());
        assertThat(captor.getValue().dashboardId()).isEqualTo(31L);
        assertThat(captor.getValue().expectedVersionNo()).isEqualTo(5L);
    }

    private static BiDataset dataset() {
        return new BiDataset(
                31L,
                1L,
                "DATASET",
                "Dataset",
                "desc",
                91L,
                true,
                1001L,
                1001L,
                NOW,
                NOW,
                5L
        );
    }

    private static BiDatasetVersion datasetVersion() {
        return BiDatasetVersion.draft(
                91L,
                1L,
                31L,
                1,
                new BiPublishedQuery(7000L, "test_bi_query", 7001L, 1, DIGEST, 8000L, 8001L, DIGEST, "{\"type\":\"object\",\"properties\":{\"region\":{\"type\":\"string\"}}}", "[{\"name\":\"amount\",\"type\":\"decimal\",\"sensitive\":false}]", 100, 30, "order:order", BiDataScopeEnforcement.DATABASE_POLICY, DIGEST),
                List.of(DatasetParameterBinding.viewerFilter(
                        "region",
                        "region_filter",
                        false,
                        new BiScalar(BiScalarType.STRING, "HK"))),
                100,
                30,
                180,
                1001L,
                NOW);
    }

    private static BiDatasetVersion datasetVersionWithBindings(List<DatasetParameterBinding> bindings, String parameterSchema) {
        var query = new BiPublishedQuery(7000L, "test_bi_query", 7001L, 1, DIGEST, 8000L, 8001L, DIGEST,
                parameterSchema, "[{\"name\":\"amount\",\"type\":\"number\",\"sensitive\":false}]", 100, 30,
                "order:order", BiDataScopeEnforcement.DATABASE_POLICY, DIGEST);
        return BiDatasetVersion.draft(91L, 1L, 31L, 1, query, bindings, 100, 30, 180, 1001L, NOW);
    }

    private static BiChartVersion chartVersion() {
        return new BiChartVersion(
                51L,
                1L,
                41L,
                1,
                BiVersionStatus.DRAFT,
                21L,
                BiChartType.BAR,
                List.of(new BiChartDimensionBinding(
                        301L, BiChartDimensionRole.CATEGORY, 0, TimeGranularity.DAY)),
                List.of(new BiChartMetricBinding(401L, BiChartMetricRole.VALUE, 0)),
                new BiChartSort(
                        BiChartSortTarget.DIMENSION, 0, BiSortDirection.ASC, BiNullOrder.LAST),
                5,
                new BiChartStyle(
                        true, true, false, List.of("#0F766E"), 2,
                        "metric-card-grid", "说明", "数据来源", null, null, 3,
                        "人", Map.of("amount", "元"), Map.of("amount", "订单金额"),
                        Map.of("region", "区域")),
                DIGEST,
                new BiValidationResult(true, DIGEST, List.of(), NOW),
                new BiVersionAudit(1001L, null, NOW, NOW, null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 1001L),
                0L
        );
    }

    private static BiDashboardVersion dashboardVersion() {
        return new BiDashboardVersion(
                91L,
                1L,
                31L,
                1,
                BiVersionStatus.DRAFT,
                "title",
                "subtitle",
                "desc",
                null,
                BiDashboardRendererSpec.custom(
                        "SUMMARY_PANEL",
                        "{\"options\":{\"subtitle\":\"日报经营指标\"},"
                                + "\"slots\":{\"overview\":\"overview\"}}"),
                12,
                24,
                8,
                List.of(new BiDashboardWidget(
                        "overview", 51L, 0, 0, 6, 4, 3, 2,
                        "经营总览", true, 60)),
                List.of(new BiDashboardFilter(
                        "region", "区域", DimensionValueType.STRING,
                        DimensionFilterOperator.EQ, false,
                        new BiScalar(BiScalarType.STRING, "HK"))),
                List.of(new BiDashboardFilterBinding(
                        "region", "overview", 51L, 301L, null)),
                DIGEST,
                new BiValidationResult(true, DIGEST, List.of(), NOW),
                new BiVersionAudit(1001L, null, NOW, NOW, null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 1001L),
                0L
        );
    }

    private static String validDashboardDraftJson() {
        return """
                {
                  "expectedVersionNo": "0",
                  "title": "title",
                  "subtitle": "subtitle",
                  "description": "desc",
                  "viewPermissionCode": null,
                  "rendererType": "CUSTOM",
                  "rendererKey": "SUMMARY_PANEL",
                  "rendererConfig": {
                    "slots": {"overview": "overview"},
                    "options": {"subtitle": "日报经营指标"}
                  },
                  "layout": {"columns": 12, "rowHeight": 24, "gap": 8},
                  "widgets": [],
                  "filters": [],
                  "filterBindings": []
                }
                """;
    }
}
