package io.saasforge.app.reporting.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.iam.application.AuthenticateApiKeyCommand;
import io.saasforge.reporting.application.catalog.ReportCatalogApplicationService;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.definition.ReportDefinitionApplicationService;
import io.saasforge.reporting.application.definition.ReportDefinitionPage;
import io.saasforge.reporting.application.definition.ReportVersionPage;
import io.saasforge.reporting.application.execution.ReportExecutionApplicationService;
import io.saasforge.reporting.application.management.ReportManagementQueryService;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.reporting.application.export.ReportExportApplicationService;
import io.saasforge.reporting.application.operations.ReportOperationsQueryService;
import io.saasforge.reporting.application.preview.ReportPreviewApplicationService;
import io.saasforge.reporting.application.preview.ReportPreviewResult;
import io.saasforge.reporting.application.schedule.ReportScheduleApplicationService;
import io.saasforge.reporting.application.share.ReportSnapshotShareApplicationService;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportDatasetBinding;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportSlotType;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportVersionAudit;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.execution.ReportSlotResult;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReportDefinitionWebMvcTest extends AbstractReportingWebMvcTest {

    @Test
    void runtimeDefinitionRejectsAnonymousCustomerAndApiKeyCallers() throws Exception {
        String path = "/api/v1/reports/by-code/monthly-sales/runtime-definition";
        mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(path).header("Authorization", bearer(customerContext())))
                .andExpect(status().isForbidden());
        stubApiKey();
        mockMvc.perform(get(path).header("X-Api-Key", "test-key"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(definitionService);
    }

    @Test
    void runtimeDefinitionReturnsServerSelectedVersionAndSelectionMode() throws Exception {
        when(definitionService.runtimeDefinition(any(), eq("monthly-sales")))
                .thenReturn(new ReportDefinitionApplicationService.RuntimeDefinition(draft(), true));
        mockMvc.perform(get("/api/v1/reports/by-code/monthly-sales/runtime-definition")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.managed").value(true))
                .andExpect(jsonPath("$.data.version.id").value("200"))
                .andExpect(jsonPath("$.data.version.reportDefinitionId").value("100"));
    }

    @Test
    void returnsExactDatasetVersionIdAsStringInsideDefinition() throws Exception {
        long datasetVersionId = 2102923524179058690L;
        ReportDefinitionPayload base = payload();
        ReportDefinitionPayload withDataset = new ReportDefinitionPayload(
                base.schemaVersion(), base.title(), base.parameters(),
                List.of(new ReportDatasetBinding("account_facts", datasetVersionId, Map.of(), List.of("account_code"), List.of(), Set.of("account_code"), 100)),
                base.workbook(), base.resultSlots(), base.presentation(), base.zoneId(), base.locale());
        ReportVersion version = new ReportVersion(200L, 1L, 100L, 2, ReportVersionStatus.DRAFT,
                withDataset, "definition-digest", null, ReportVersionAudit.created(1001L, NOW), 7L);
        when(definitionService.currentDraft(any(), eq(100L))).thenReturn(version);

        mockMvc.perform(get("/api/v1/reports/100/draft")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.definition.datasets[0].datasetVersionId")
                        .isString())
                .andExpect(jsonPath("$.data.definition.datasets[0].datasetVersionId")
                        .value(Long.toString(datasetVersionId)));
    }

    @Test
    void exposesEveryDefinitionRouteAndDelegatesParsedCommands() throws Exception {
        when(definitionService.page(any(), any())).thenReturn(new ReportDefinitionPage(
                List.of(definition()), 1L, 0, 20));
        when(definitionService.create(any(), any())).thenReturn(definition());
        when(definitionService.get(any(), eq(100L))).thenReturn(definition());
        when(definitionService.currentPublishedByCode(any(), eq("monthly-sales"))).thenReturn(draft());
        when(definitionService.versions(any(), any())).thenReturn(new ReportVersionPage(
                List.of(draft()), 1L, 0, 20));
        when(definitionService.version(any(), eq(100L), eq(200L))).thenReturn(draft());
        when(definitionService.currentDraft(any(), eq(100L))).thenReturn(draft());
        when(definitionService.saveDraft(any(), any())).thenReturn(draft());
        when(definitionService.createDraft(any(), any())).thenReturn(draft());
        when(definitionService.validate(any(), any())).thenReturn(draft());
        when(previewService.preview(any(), any())).thenReturn(new ReportPreviewResult(
                Map.of(), Map.of(), Map.of(), List.of(), List.of(), Map.of()));
        when(definitionService.publish(any(), any())).thenReturn(draft());
        when(definitionService.archive(any(), any())).thenReturn(definition());
        when(definitionService.enable(any(), any())).thenReturn(definition());

        mockMvc.perform(get("/api/v1/reports")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value("100"))
                .andExpect(jsonPath("$.data.total").value("1"));
        mockMvc.perform(post("/api/v1/reports")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createRequest()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentDraftVersionId").value("200"));
        mockMvc.perform(get("/api/v1/reports/100")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/reports/by-code/monthly-sales/published")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("200"))
                .andExpect(jsonPath("$.data.definition.schemaVersion").value(1));
        mockMvc.perform(get("/api/v1/reports/100/versions")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value("200"))
                .andExpect(jsonPath("$.data.items[0].versionNo").value("7"))
                .andExpect(jsonPath("$.data.items[0].definition").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].compiledPlan").doesNotExist());
        mockMvc.perform(get("/api/v1/reports/100/versions/200")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("200"))
                .andExpect(jsonPath("$.data.definition.schemaVersion").value(1));
        mockMvc.perform(get("/api/v1/reports/100/draft")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.definition.schemaVersion").value(1));
        mockMvc.perform(put("/api/v1/reports/100/draft")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"draftVersionId\":\"200\",\"expectedVersionNo\":\"7\",\"definition\":"
                                + definitionJson() + "}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/reports/100/drafts")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedDefinitionVersionNo\":\"3\",\"sourceVersionId\":\"201\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/reports/100/validate")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"draftVersionId\":\"200\",\"expectedVersionNo\":\"7\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/reports/100/preview")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reportVersionId\":\"200\",\"expectedVersionNo\":\"7\",\"parameters\":{}}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/reports/100/publish")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedDraftVersionNo\":\"7\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/reports/100/archive")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedDefinitionVersionNo\":\"3\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/reports/100/enable")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedDefinitionVersionNo\":\"4\"}"))
                .andExpect(status().isOk());

        ArgumentCaptor<ReportDefinitionApplicationService.SaveDraftCommand> saveDraft =
                ArgumentCaptor.forClass(ReportDefinitionApplicationService.SaveDraftCommand.class);
        verify(definitionService).saveDraft(any(), saveDraft.capture());
        assertThat(saveDraft.getValue().definitionId()).isEqualTo(100L);
        assertThat(saveDraft.getValue().draftVersionId()).isEqualTo(200L);
        assertThat(saveDraft.getValue().expectedVersionNo()).isEqualTo(7L);

        ArgumentCaptor<ReportDefinitionApplicationService.CreateDraftCommand> createDraft =
                ArgumentCaptor.forClass(ReportDefinitionApplicationService.CreateDraftCommand.class);
        verify(definitionService).createDraft(any(), createDraft.capture());
        assertThat(createDraft.getValue().expectedDefinitionVersionNo()).isEqualTo(3L);
        assertThat(createDraft.getValue().sourceVersionId()).isEqualTo(201L);

        ArgumentCaptor<ReportPreviewApplicationService.PreviewReportCommand> preview =
                ArgumentCaptor.forClass(ReportPreviewApplicationService.PreviewReportCommand.class);
        verify(previewService).preview(any(), preview.capture());
        assertThat(preview.getValue().definitionId()).isEqualTo(100L);
        assertThat(preview.getValue().reportVersionId()).isEqualTo(200L);
        assertThat(preview.getValue().expectedDraftVersionNo()).isEqualTo(7L);
        assertThat(preview.getValue().parameters()).isEmpty();

        ArgumentCaptor<ReportDefinitionApplicationService.EnableReportCommand> enable =
                ArgumentCaptor.forClass(ReportDefinitionApplicationService.EnableReportCommand.class);
        verify(definitionService).enable(any(), enable.capture());
        assertThat(enable.getValue().definitionId()).isEqualTo(100L);
        assertThat(enable.getValue().expectedDefinitionVersionNo()).isEqualTo(4L);
    }

    @Test
    void createRejectsClientControlledScopeFields() throws Exception {
        String request = createRequest();
        mockMvc.perform(post("/api/v1/reports")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request.substring(0, request.length() - 1)
                                + ",\"tenantId\":\"999\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_INVALID_REQUEST"));

        verifyNoInteractions(definitionService);
    }

    @Test
    void createRejectsUnknownNestedDefinitionAndAstFields() throws Exception {
        String unknownDefinition = definitionJson().replace(
                "\"rendererKey\": null", "\"rendererKey\": null, \"credential\": \"secret\"");
        String unknownAst = formulaDefinitionJson().replace(
                "\"parameterKey\": \"amount\"",
                "\"parameterKey\": \"amount\", \"sql\": \"select 1\"");

        mockMvc.perform(post("/api/v1/reports")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createRequest(unknownDefinition)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_INVALID_REQUEST"));
        mockMvc.perform(post("/api/v1/reports")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createRequest(unknownAst)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_INVALID_REQUEST"));

        verifyNoInteractions(definitionService);
    }

    @Test
    void malformedReportingBodyUsesSanitizedInvalidRequest() throws Exception {
        mockMvc.perform(post("/api/v1/reports")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"monthly-sales\",\"definition\":"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_INVALID_REQUEST"))
                .andExpect(jsonPath("$.message").value("REPORT_INVALID_REQUEST"));

        verifyNoInteractions(definitionService);
    }

    @Test
    void invalidSubtypeAndMissingExpectedVersionAreReportingBadRequests() throws Exception {
        mockMvc.perform(post("/api/v1/reports")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createRequest(definitionJson().replace("WORKBOOK", "CUSTOM_UNKNOWN"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_INVALID_REQUEST"));
        mockMvc.perform(put("/api/v1/reports/100/draft")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"draftVersionId\":\"200\",\"definition\":" + definitionJson() + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_INVALID_REQUEST"));
        mockMvc.perform(post("/api/v1/reports/100/preview")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parameters\":{}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_INVALID_REQUEST"));

        verifyNoInteractions(definitionService);
    }

    @Test
    void staleDraftMapsToConflictWithSafeTraceId() throws Exception {
        when(definitionService.saveDraft(any(), any())).thenThrow(new ReportingRuntimeException(
                ReportingErrorCode.OPTIMISTIC_LOCK,
                "select * from protected_report where parameter_json = 'secret'"));

        mockMvc.perform(put("/api/v1/reports/100/draft")
                        .header("Authorization", bearer())
                        .header("traceparent", TRACEPARENT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"draftVersionId\":\"200\",\"expectedVersionNo\":\"6\",\"definition\":"
                                + definitionJson() + "}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REPORT_OPTIMISTIC_LOCK"))
                .andExpect(jsonPath("$.message").value("REPORT_OPTIMISTIC_LOCK"))
                .andExpect(jsonPath("$.traceId").value(TRACE_ID));
    }

    @Test
    void stalePreviewVersionMapsToConflict() throws Exception {
        when(previewService.preview(any(), any())).thenThrow(new ReportingRuntimeException(
                ReportingErrorCode.OPTIMISTIC_LOCK,
                "stale draft version"));

        mockMvc.perform(post("/api/v1/reports/100/preview")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedDraftVersionNo\":\"6\",\"parameters\":{}}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REPORT_OPTIMISTIC_LOCK"));
    }

    @Test
    void unexpectedPreviewSlotValuesReturnSanitizedReportingError() throws Exception {
        when(previewService.preview(any(), any())).thenReturn(new ReportPreviewResult(
                Map.of(),
                Map.of(),
                Map.of("unsafe", new ReportSlotResult(
                        "unsafe", ReportSlotType.SCALAR,
                        Map.of("parameterEnvelope", "must-not-leak"))),
                List.of(),
                List.of(),
                Map.of()
        ));

        mockMvc.perform(post("/api/v1/reports/100/preview")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedDraftVersionNo\":\"7\",\"parameters\":{}}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("REPORT_INTERNAL_FAILURE"))
                .andExpect(jsonPath("$.message").value("REPORT_INTERNAL_FAILURE"))
                .andExpect(content().string(not(containsString("must-not-leak"))));
    }

    @Test
    void definitionPagesRejectOutOfRangeBounds() throws Exception {
        mockMvc.perform(get("/api/v1/reports?pageNo=0")
                        .header("Authorization", bearer()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_INVALID_REQUEST"));
        mockMvc.perform(get("/api/v1/reports/100/versions?pageSize=101")
                        .header("Authorization", bearer()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_INVALID_REQUEST"));

        verifyNoInteractions(definitionService);
    }

    @Test
    void createDraftAllowsOmittedSourceVersion() throws Exception {
        when(definitionService.createDraft(any(), any())).thenReturn(draft());

        mockMvc.perform(post("/api/v1/reports/100/drafts")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedDefinitionVersionNo\":\"3\"}"))
                .andExpect(status().isOk());

        ArgumentCaptor<ReportDefinitionApplicationService.CreateDraftCommand> command =
                ArgumentCaptor.forClass(ReportDefinitionApplicationService.CreateDraftCommand.class);
        verify(definitionService).createDraft(any(), command.capture());
        assertThat(command.getValue().sourceVersionId()).isNull();
    }

    private static String createRequest() {
        return createRequest(definitionJson());
    }

    private static String createRequest(String definition) {
        return "{\"code\":\"monthly-sales\",\"name\":\"Monthly Sales\","
                + "\"description\":\"Monthly sales report\",\"definition\":" + definition + "}";
    }

    static String definitionJson() {
        return """
                {
                  "schemaVersion": 1,
                  "title": "Monthly Sales",
                  "parameters": [],
                  "datasets": [],
                  "workbook": {"sheets": []},
                  "resultSlots": [],
                  "presentation": {"viewType": "WORKBOOK", "rendererKey": null},
                  "zoneId": "UTC",
                  "locale": "en-US"
                }
                """;
    }

    private static String formulaDefinitionJson() {
        return """
                {
                  "schemaVersion": 1,
                  "title": "Formula",
                  "parameters": [{
                    "parameterKey": "amount",
                    "valueType": "NUMBER",
                    "required": true,
                    "sensitive": false,
                    "defaultValue": null
                  }],
                  "datasets": [],
                  "workbook": {"sheets": []},
                  "resultSlots": [],
                  "presentation": {"viewType": "WORKBOOK", "rendererKey": null},
                  "zoneId": "UTC",
                  "locale": "en-US"
                }
                """;
    }
}

@WebMvcTest(
        controllers = {
                ReportDefinitionController.class,
                ReportExecutionController.class,
                ReportSnapshotController.class,
                ReportCatalogController.class,
                ReportScheduleController.class,
                ReportScheduleQueryController.class,
                ReportSnapshotShareController.class,
                ReportSharePublicController.class,
                ReportOperationsController.class
        },
        properties = {
                "saasforge.auth.token-secret=reporting-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
@Import(AbstractReportingWebMvcTest.ReportingTestConfiguration.class)
abstract class AbstractReportingWebMvcTest extends AbstractWebMvcSliceTest {

    static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    static final String TRACEPARENT = "00-" + TRACE_ID + "-00f067aa0ba902b7-01";
    static final Instant NOW = Instant.parse("2026-08-21T08:00:00Z");

    @MockitoBean
    protected ReportDefinitionApplicationService definitionService;
    @MockitoBean
    protected ReportPreviewApplicationService previewService;
    @MockitoBean
    protected ReportExecutionApplicationService executionService;
    @MockitoBean
    protected ReportSnapshotApplicationService snapshotService;
    @MockitoBean
    protected ReportExportApplicationService exportService;
    @MockitoBean
    protected ReportCatalogApplicationService catalogService;
    @MockitoBean
    protected ReportSnapshotShareApplicationService shareService;
    @MockitoBean
    protected ReportScheduleApplicationService scheduleService;
    @MockitoBean
    protected ReportManagementQueryService managementQueryService;
    @MockitoBean
    protected ReportOperationsQueryService operationsService;

    protected void stubApiKey() {
        when(apiKeyApplicationService.authenticateApiKey(any(AuthenticateApiKeyCommand.class)))
                .thenReturn(apiKeyContext());
    }

    static ReportDefinitionPayload payload() {
        return new ReportDefinitionPayload(
                1,
                "Monthly Sales",
                List.of(),
                List.of(),
                new ReportWorkbook(List.of()),
                List.of(),
                new ReportPresentation(ReportViewType.WORKBOOK, null),
                ZoneId.of("UTC"),
                Locale.US
        );
    }

    static ReportDefinition definition() {
        return new ReportDefinition(
                100L, 1L, "monthly-sales", "Monthly Sales", "Monthly sales report",
                true, 200L, 201L, 1001L, 1001L, 3L, NOW, NOW, null
        );
    }

    static ReportVersion draft() {
        return new ReportVersion(
                200L, 1L, 100L, 2, ReportVersionStatus.DRAFT, payload(),
                "definition-digest", null, ReportVersionAudit.created(1001L, NOW), 7L
        );
    }

    static ReportTriggerType apiTrigger() {
        return ReportTriggerType.API;
    }

    @TestConfiguration
    static class ReportingTestConfiguration {

        @Bean
        ReportCanonicalJson reportCanonicalJson() {
            return new ReportCanonicalJson();
        }

        @Bean
        ReportAccessPolicy reportAccessPolicy() {
            return new ReportAccessPolicy();
        }
    }
}
