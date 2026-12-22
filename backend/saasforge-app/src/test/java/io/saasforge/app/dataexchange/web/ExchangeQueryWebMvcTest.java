package io.saasforge.app.dataexchange.web;

import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.common.VersionView;
import io.saasforge.dataexchange.application.query.QueryPreviewColumn;
import io.saasforge.dataexchange.application.query.QueryPreviewResult;
import io.saasforge.dataexchange.application.query.ExchangeQueryPage;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.application.query.ExchangeQueryApplicationService;
import io.saasforge.dataexchange.application.query.InferredQueryOutputColumn;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.security.DataScopeType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;

import java.util.ArrayList;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ExchangeQueryWebMvcTest extends AbstractDataExchangeWebMvcTest {

    @Test
    void exposesAuthorizedSelectionFactsWithoutTheManagementBody() throws Exception {
        when(publishedQueryReadService.getPublishedSelection(any(), eq(2101L))).thenReturn(
                new io.saasforge.dataexchange.application.query.PublishedQuerySelection(
                        2001L, 2101L, io.saasforge.metadata.MetadataScope.APP, QueryDataScope.TENANT));
        mockMvc.perform(get("/api/v1/data-exchange/query-versions/2101/selection")
                        .header("Authorization", bearer()).param("appId", "999").param("tenantId", "999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.queryId").value("2001"))
                .andExpect(jsonPath("$.data.versionId").value("2101"))
                .andExpect(jsonPath("$.data.metadataScope").value("APP"))
                .andExpect(jsonPath("$.data.dataScope").value("TENANT"))
                .andExpect(jsonPath("$.data.sql").doesNotExist())
                .andExpect(jsonPath("$.data.connectionConfig").doesNotExist());
        ArgumentCaptor<io.saasforge.security.SecurityContext> captor =
                ArgumentCaptor.forClass(io.saasforge.security.SecurityContext.class);
        verify(publishedQueryReadService).getPublishedSelection(captor.capture(), eq(2101L));
        assertThat(captor.getValue().appId()).isNotEqualTo(999L);
        assertThat(captor.getValue().tenantId()).isNotEqualTo(999L);
        org.mockito.Mockito.verifyNoInteractions(queryApplicationService);
    }

    @Test
    void unavailableSelectionReturnsNotFoundWithoutReadingManagementBody() throws Exception {
        when(publishedQueryReadService.getPublishedSelection(any(), eq(2101L))).thenThrow(
                io.saasforge.dataexchange.application.common.ExchangeConfigurationException.notFound(ExchangeResourceType.QUERY, 2101L));
        mockMvc.perform(get("/api/v1/data-exchange/query-versions/2101/selection")
                        .header("Authorization", bearer()))
                .andExpect(status().isNotFound());
        verify(publishedQueryReadService).getPublishedSelection(any(), eq(2101L));
        org.mockito.Mockito.verifyNoInteractions(queryApplicationService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "\"1\"", "2", "\"2\"", "\"APP \""})
    void rejectsNonCanonicalMetadataScopeBeforeCreatingResource(String jsonScope) throws Exception {
        stubCreatedQuery();
        mockMvc.perform(post("/api/v1/data-exchange/queries").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"queryCode\":\"current\",\"metadataScope\":" + jsonScope + "}"))
                .andExpect(status().isBadRequest());
        org.mockito.Mockito.verifyNoInteractions(queryApplicationService);
    }

    @Test
    void omittedMetadataScopeStillCreatesTenantPrivateResource() throws Exception {
        stubCreatedQuery();
        mockMvc.perform(post("/api/v1/data-exchange/queries").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"queryCode\":\"current\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.metadataScope").value("TENANT"));
    }

    private void stubCreatedQuery() {
        when(queryApplicationService.create(any(), any())).thenAnswer(call -> {
            io.saasforge.security.SecurityContext context = call.getArgument(0);
            ExchangeQueryApplicationService.CreateQueryCommand command = call.getArgument(1);
            return new io.saasforge.dataexchange.domain.query.ExchangeQuery(
                    101L, context.appId(), command.queryCode(), command.scope(),
                    command.scope() == io.saasforge.metadata.MetadataScope.TENANT ? context.tenantId() : null,
                    null, true, Instant.EPOCH, Instant.EPOCH, 0L);
        });
    }

    @Test
    void rejectsLegacyRootScopeBeforeCreatingResource() throws Exception {
        mockMvc.perform(post("/api/v1/data-exchange/queries").header("Authorization", bearer())
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"queryCode\":\"current\",\"scope\":\"APP\"}"))
                .andExpect(status().isBadRequest());
        org.mockito.Mockito.verifyNoInteractions(queryApplicationService);
    }

    @Test
    void exposesAReviewerQueryManagementList() throws Exception {
        when(queryApplicationService.pageForManagement(any(), eq(null), eq(null), eq(1), eq(20)))
                .thenReturn(new ExchangeQueryPage(List.of(), 0, 1, 20));
        mockMvc.perform(get("/api/v1/data-exchange/queries/management")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isArray());
        verify(queryApplicationService).pageForManagement(any(), eq(null), eq(null), eq(1), eq(20));
    }

    @Test
    void returnsTheOpenQueryVersionForReview() throws Exception {
        when(queryApplicationService.latestOpenVersionIdForManagement(any(), eq(2001L)))
                .thenReturn(Optional.of(2101L));
        mockMvc.perform(get("/api/v1/data-exchange/queries/2001/open-version")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value("2101"));
    }

    @Test
    void queryPreviewUsesTrustedTenantAndReturnsAtMostOneHundredMaskedRows() throws Exception {
        when(queryPreviewService.preview(any(), eq(301L), any())).thenReturn(previewResult());

        mockMvc.perform(post("/api/v1/data-exchange/query-versions/301/preview")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"parameters":{"status":"ACTIVE","tenantId":999}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows.length()").value(100))
                .andExpect(jsonPath("$.data.rows[0].identityNumber").value("****"))
                .andExpect(jsonPath("$.data.rows[0].customerName").value("Customer 0"));

        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(queryPreviewService).preview(any(), eq(301L), captor.capture());
        assertThat(captor.getValue()).containsEntry("status", "ACTIVE");
        assertThat(captor.getValue()).doesNotContainKey("__tenantId");
    }

    @Test
    void createsQueryVersionWithStringVersionId() throws Exception {
        when(queryApplicationService.createDraft(any(), eq(2001L), any()))
                .thenReturn(new VersionView(
                        ExchangeResourceType.QUERY,
                        2001L,
                        2101L,
                        1,
                        ExchangeConfigSource.ONLINE,
                        ExchangeVersionStatus.DRAFT,
                        "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
                ));

        mockMvc.perform(post("/api/v1/data-exchange/queries/2001/versions")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sql": "select customer_no as customerNo from customer where tenant_id=:__tenantId",
                                  "dataScope": "TENANT",
                                  "dataSourceVersionId": "3101",
                                  "parameterSchema": {"type":"object"},
                                  "outputSchema": [{"name":"customerNo","type":"string"}],
                                  "maxRows": 1000,
                                  "queryTimeoutSeconds": 30
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value("2101"));
    }

    @Test
    void infersQueryOutputSchemaFromSqlBeforeQueryExists() throws Exception {
        when(querySchemaInferenceService.infer(
                any(),
                eq(3101L),
                eq(QueryDataScope.TENANT),
                eq("select tenant_id, gross_amount from public.order_fact where tenant_id = :__tenantId")
        )).thenReturn(List.of(
                new InferredQueryOutputColumn("tenant_id", "INTEGER", false),
                new InferredQueryOutputColumn("gross_amount", "DECIMAL", false)
        ));

        mockMvc.perform(post("/api/v1/data-exchange/query-output-schema/infer")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "dataSourceVersionId": "3101",
                                  "dataScope": "TENANT",
                                  "sql": "select tenant_id, gross_amount from public.order_fact where tenant_id = :__tenantId"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].name").value("tenant_id"))
                .andExpect(jsonPath("$.data[0].type").value("INTEGER"))
                .andExpect(jsonPath("$.data[0].sensitive").value(false))
                .andExpect(jsonPath("$.data[1].name").value("gross_amount"))
                .andExpect(jsonPath("$.data[1].type").value("DECIMAL"));

        verify(querySchemaInferenceService).infer(
                any(),
                eq(3101L),
                eq(QueryDataScope.TENANT),
                eq("select tenant_id, gross_amount from public.order_fact where tenant_id = :__tenantId")
        );
    }

    @Test
    void returnsQueryVersionDefinitionForEditingPrefill() throws Exception {
        when(queryApplicationService.getVersion(any(), eq(2101L)))
                .thenReturn(queryVersionForEditing());

        mockMvc.perform(get("/api/v1/data-exchange/query-versions/2101")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value("2101"))
                .andExpect(jsonPath("$.data.resourceId").value("2001"))
                .andExpect(jsonPath("$.data.sql").value("select tenant_id, gross_amount from public.order_fact where tenant_id = :__tenantId"))
                .andExpect(jsonPath("$.data.dataScope").value("TENANT"))
                .andExpect(jsonPath("$.data.dataSourceId").value("3001"))
                .andExpect(jsonPath("$.data.dataSourceVersionId").value("3101"))
                .andExpect(jsonPath("$.data.parameterSchema.properties.status.type").value("string"))
                .andExpect(jsonPath("$.data.outputSchema[0].name").value("gross_amount"))
                .andExpect(jsonPath("$.data.outputSchema[0].type").value("DECIMAL"))
                .andExpect(jsonPath("$.data.outputSchema[0].sensitive").value(true))
                .andExpect(jsonPath("$.data.maxRows").value(500))
                .andExpect(jsonPath("$.data.queryTimeoutSeconds").value(20))
                .andExpect(jsonPath("$.data.securityScopeContract.resourceCode").value("bi:dataset"))
                .andExpect(jsonPath("$.data.securityScopeContract.guardProfileCode").value("first-phase-v1"));

        verify(queryApplicationService).getVersion(any(), eq(2101L));
    }

    @Test
    void mapsSecurityContractWithoutAcceptingAClientPolicyDigest() throws Exception {
        when(queryApplicationService.createDraft(any(), eq(2001L), any()))
                .thenReturn(new VersionView(
                        ExchangeResourceType.QUERY, 2001L, 2101L, 1, ExchangeConfigSource.ONLINE,
                        ExchangeVersionStatus.DRAFT,
                        "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
                ));

        mockMvc.perform(post("/api/v1/data-exchange/queries/2001/versions")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sql":"select customer_no from reporting_customer where tenant_id=:__tenantId","dataScope":"TENANT","dataSourceVersionId":"3101","parameterSchema":{"type":"object"},"outputSchema":[{"name":"customerNo","type":"string"}],"maxRows":1000,"queryTimeoutSeconds":30,"securityScopeContract":{"resourceCode":"order:order","contractVersion":1,"enforcementMode":"DATABASE_POLICY","supportedDataScopeTypes":["DEPARTMENT"],"protectedRelationsOrViews":["reporting.order_fact"],"requiredSessionKeys":["app.tenant_id"]}}
                                """))
                .andExpect(status().isOk());

        ArgumentCaptor<ExchangeQueryApplicationService.CreateQueryDraft> captor =
                ArgumentCaptor.forClass(ExchangeQueryApplicationService.CreateQueryDraft.class);
        verify(queryApplicationService).createDraft(any(), eq(2001L), captor.capture());
        assertThat(captor.getValue().securityScopeContract()).satisfies(contract -> {
            assertThat(contract.resourceCode()).isEqualTo("order:order");
            assertThat(contract.requiredSessionKeys()).containsExactly("app.tenant_id");
        });
        assertThat(java.util.Arrays.stream(
                ExchangeQueryApplicationService.SecurityScopeContractDefinition.class.getRecordComponents()
        ).map(java.lang.reflect.RecordComponent::getName))
                .doesNotContain("dataSourceSecurityPolicyDigest");
    }

    @Test
    void retiresAndSecurityRevokesQueryVersionsThroughBearerOnlyApprovalActions() throws Exception {
        VersionView retired = new VersionView(
                ExchangeResourceType.QUERY,
                2001L,
                2101L,
                1,
                ExchangeConfigSource.ONLINE,
                ExchangeVersionStatus.ARCHIVED,
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        );
        when(approvalService.retire(any(), eq(ExchangeResourceType.QUERY), eq(2101L), eq("replaced")))
                .thenReturn(retired);
        when(approvalService.securityRevoke(any(), eq(ExchangeResourceType.QUERY), eq(2101L)))
                .thenReturn(retired);

        mockMvc.perform(post("/api/v1/data-exchange/query-versions/2101/retire")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"replaced\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value("2101"));
        mockMvc.perform(post("/api/v1/data-exchange/query-versions/2101/security-revoke")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value("2101"));
        mockMvc.perform(post("/api/v1/data-exchange/query-versions/2101/retire")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"replaced\"}"))
                .andExpect(status().isUnauthorized());

        verify(approvalService).retire(any(), eq(ExchangeResourceType.QUERY), eq(2101L), eq("replaced"));
        verify(approvalService).securityRevoke(any(), eq(ExchangeResourceType.QUERY), eq(2101L));
    }

    @Test
    void preservesUnsigned64AndDecimalPrecisionInPreviewJson() throws Exception {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("large_id", new java.math.BigInteger("18446744073709551615"));
        row.put("amount", new java.math.BigDecimal("1234567890123456.1234"));
        row.put("note", null);
        when(queryPreviewService.preview(any(), eq(301L), any())).thenReturn(new QueryPreviewResult(
                List.of(new QueryPreviewColumn("large_id", "integer", false),
                        new QueryPreviewColumn("amount", "number", false),
                        new QueryPreviewColumn("note", "string", false)), List.of(row)));
        mockMvc.perform(post("/api/v1/data-exchange/query-versions/301/preview")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows[0].large_id").isString())
                .andExpect(jsonPath("$.data.rows[0].large_id").value("18446744073709551615"))
                .andExpect(jsonPath("$.data.rows[0].amount").isString())
                .andExpect(jsonPath("$.data.rows[0].amount").value("1234567890123456.1234"))
                .andExpect(jsonPath("$.data.rows[0].note").value(org.hamcrest.Matchers.nullValue()));
    }

    private static QueryPreviewResult previewResult() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int index = 0; index < 100; index++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("identityNumber", "****");
            row.put("customerName", "Customer " + index);
            rows.add(row);
        }
        return new QueryPreviewResult(
                List.of(
                        new QueryPreviewColumn("identityNumber", "string", true),
                        new QueryPreviewColumn("customerName", "string", false)
                ),
                rows
        );
    }

    private static ExchangeQueryVersion queryVersionForEditing() {
        Instant createdAt = Instant.parse("2026-08-18T08:00:00Z");
        return ExchangeQueryVersion.draft(
                2101L,
                2001L,
                2,
                ExchangeConfigSource.ONLINE,
                "select tenant_id, gross_amount from public.order_fact where tenant_id = :__tenantId",
                QueryDataScope.TENANT,
                3001L,
                3101L,
                "0".repeat(64),
                new QuerySecurityScopeContract(
                        "bi:dataset", 1, QueryScopeEnforcementMode.SQL_GUARD,
                        Set.of(DataScopeType.ALL), List.of("public.order_fact"),
                        "0".repeat(64), Set.of(), "first-phase-v1"
                ),
                """
                        {"type":"object","properties":{"status":{"type":"string"}},"required":[]}
                        """,
                """
                        [{"name":"gross_amount","type":"DECIMAL","sensitive":true}]
                        """,
                500,
                20,
                1L,
                createdAt
        ).submit(2L, createdAt.plusSeconds(1))
                .approve(3L, createdAt.plusSeconds(2));
    }
}
