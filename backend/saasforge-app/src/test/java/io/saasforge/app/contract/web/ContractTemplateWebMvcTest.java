package io.saasforge.app.contract.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.contract.application.ContractDocumentOptionCatalog;
import io.saasforge.contract.application.ContractDocumentOptionCatalog.DocumentOption;
import io.saasforge.contract.application.ContractDocumentOptionCatalog.MappingOption;
import io.saasforge.contract.application.ContractException;
import io.saasforge.contract.application.ContractTemplateApplicationService;
import io.saasforge.contract.application.ContractTemplatePage;
import io.saasforge.contract.application.ContractTemplatePreviewApplicationService;
import io.saasforge.contract.application.ContractTemplatePreviewJobView;
import io.saasforge.contract.application.ContractTemplateValidationResult;
import io.saasforge.contract.application.ContractTemplateVersionPage;
import io.saasforge.contract.application.command.ContractTemplateVersionActionCommand;
import io.saasforge.contract.application.command.CreateContractTemplatePreviewJobCommand;
import io.saasforge.contract.application.command.SaveContractTemplateVersionCommand;
import io.saasforge.contract.application.command.UpdateContractTemplateCommand;
import io.saasforge.contract.domain.ContractTemplate;
import io.saasforge.contract.domain.ContractTemplateSigningPolicy;
import io.saasforge.contract.domain.ContractTemplateStatus;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.domain.ContractTemplateVersion.SigningOptions;
import io.saasforge.document.domain.DocumentFieldMappingRule;
import io.saasforge.document.domain.DocumentFieldMappingType;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.esign.domain.EsignSignMode;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.List;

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

@WebMvcTest(
        controllers = ContractTemplateController.class,
        properties = {
                "saasforge.auth.token-secret=contract-template-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class ContractTemplateWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private ContractTemplateApplicationService templateService;

    @MockitoBean
    private ContractTemplatePreviewApplicationService previewService;

    @Test
    void listsTemplatesVersionsAndDocumentOptionsUsingStringIds() throws Exception {
        when(templateService.listTemplates(any(), eq(1), eq(20)))
                .thenReturn(new ContractTemplatePage(List.of(template()), 1));
        when(templateService.listVersions(any(), eq(3101L), eq(1), eq(20)))
                .thenReturn(new ContractTemplateVersionPage(List.of(configuredVersion()), 1));
        when(templateService.documentOptions(any())).thenReturn(new ContractDocumentOptionCatalog(List.of(
                new DocumentOption(
                        4101L, 7101L, "SERVICE_AGREEMENT", "v1", "服务协议", "DOCX",
                        List.of("contractNo", "partyBName"),
                        List.of(new MappingOption(
                                4201L,
                                "CHANNEL_MAPPING",
                                "渠道字段映射",
                                new DocumentTemplateMappingDefinition(List.of(new DocumentFieldMappingRule(
                                        "contractNo", "contractNo", DocumentFieldMappingType.TEXT,
                                        true, null, List.of(), null, null, false
                                )))
                        ))
                )
        )));

        mockMvc.perform(get("/api/v1/contracts/templates")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value("3101"))
                .andExpect(jsonPath("$.data.items[0].currentPublishedVersionId").value("3201"))
                .andExpect(jsonPath("$.data.items[0].versionNo").value("4"));

        mockMvc.perform(get("/api/v1/contracts/templates/3101/versions")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value("3201"))
                .andExpect(jsonPath("$.data.items[0].versionNo").value("1"))
                .andExpect(jsonPath("$.data.items[0].rowVersionNo").value("1"))
                .andExpect(jsonPath("$.data.items[0].previewInputHash").value("b".repeat(64)))
                .andExpect(jsonPath("$.data.items[0].previewPdfChecksum").value("a".repeat(64)))
                .andExpect(jsonPath("$.data.items[0].previewPageCount").value(2))
                .andExpect(jsonPath("$.data.items[0].previewedAt").value("2026-08-09 17:05:00"))
                .andExpect(jsonPath("$.data.items[0].signingPolicy.signMode").value("SEQUENTIAL"))
                .andExpect(jsonPath("$.data.items[0].signingPolicy.appId").doesNotExist());

        mockMvc.perform(get("/api/v1/contracts/templates/document-options")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.documents[0].documentTemplateId").value("4101"))
                .andExpect(jsonPath("$.data.documents[0].documentRevisionId").value("7101"))
                .andExpect(jsonPath("$.data.documents[0].placeholders[0]").value("contractNo"))
                .andExpect(jsonPath("$.data.documents[0].mappings[0].documentMappingId").value("4201"))
                .andExpect(jsonPath("$.data.documents[0].mappings[0].definition.fields[0].sourcePath")
                        .value("contractNo"));
    }

    @Test
    void createsDraftByCloningPreviousVersionWhenDocumentPairIsOmitted() throws Exception {
        when(templateService.createDraft(any(), eq(3101L), eq("v2"), eq("inherit previous")))
                .thenReturn(version());

        mockMvc.perform(post("/api/v1/contracts/templates/3101/versions")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "versionName": "v2",
                                  "changeSummary": "inherit previous"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("3201"));

        verify(templateService).createDraft(any(), eq(3101L), eq("v2"), eq("inherit previous"));
    }

    @Test
    void validatesAndPublishesWithRequiredStringRowVersion() throws Exception {
        when(templateService.validate(any(), eq(3101L), any()))
                .thenReturn(ContractTemplateValidationResult.validResult());
        when(templateService.publish(any(), eq(3101L), any())).thenReturn(version());

        String action = "{\"versionNo\":\"0\",\"reason\":\"reviewed\"}";
        mockMvc.perform(post("/api/v1/contracts/templates/3101/versions/3201/validate")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(action))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(true));
        mockMvc.perform(post("/api/v1/contracts/templates/3101/versions/3201/publish")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(action))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("3201"));
    }

    @Test
    void restoresHistoricalVersionWithRequiredStringRowVersion() throws Exception {
        when(templateService.restoreHistoricalVersion(any(), eq(3101L), any())).thenReturn(configuredVersion());

        mockMvc.perform(post("/api/v1/contracts/templates/3101/versions/3201/restore")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionNo\":\"5\",\"reason\":\"rollback to historical version\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("3201"))
                .andExpect(jsonPath("$.data.rowVersionNo").value("1"));

        ArgumentCaptor<ContractTemplateVersionActionCommand> actionCaptor =
                ArgumentCaptor.forClass(ContractTemplateVersionActionCommand.class);
        verify(templateService).restoreHistoricalVersion(any(), eq(3101L), actionCaptor.capture());
        assertThat(actionCaptor.getValue().versionId()).isEqualTo(3201L);
        assertThat(actionCaptor.getValue().rowVersionNo()).isEqualTo(5L);
        assertThat(actionCaptor.getValue().reason()).isEqualTo("rollback to historical version");
    }

    @Test
    void updatesDisablesEnablesAndDeletesDraftVersionsWithManagePermissionAndStringVersions() throws Exception {
        when(templateService.updateTemplate(any(), any())).thenReturn(new ContractTemplate(
                3101L, 1L, "SERVICE_AGREEMENT", "服务协议", "SERVICE_REQUEST",
                ContractTemplateStatus.ACTIVE, 3201L, "新版说明", 1001L, 1001L,
                Instant.parse("2026-08-09T09:00:00Z"), Instant.parse("2026-08-12T08:00:00Z"), 5
        ));
        when(templateService.disableTemplate(any(), eq(3101L), eq(4L), eq("pause"))).thenReturn(new ContractTemplate(
                3101L, 1L, "SERVICE_AGREEMENT", "服务协议", "SERVICE_REQUEST",
                ContractTemplateStatus.DISABLED, 3201L, "渠道入驻业务合同", 1001L, 1001L,
                Instant.parse("2026-08-09T09:00:00Z"), Instant.parse("2026-08-12T08:00:00Z"), 5
        ));
        when(templateService.enableTemplate(any(), eq(3101L), eq(5L), eq("resume"))).thenReturn(template());

        mockMvc.perform(put("/api/v1/contracts/templates/3101")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "versionNo":"4",
                                  "templateName":"服务协议",
                                  "bizScene":"SERVICE_REQUEST",
                                  "description":"新版说明"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.templateName").value("服务协议"))
                .andExpect(jsonPath("$.data.templateCode").value("SERVICE_AGREEMENT"))
                .andExpect(jsonPath("$.data.versionNo").value("5"));

        ArgumentCaptor<UpdateContractTemplateCommand> updateCaptor =
                ArgumentCaptor.forClass(UpdateContractTemplateCommand.class);
        verify(templateService).updateTemplate(any(), updateCaptor.capture());
        assertThat(updateCaptor.getValue().templateId()).isEqualTo(3101L);
        assertThat(updateCaptor.getValue().versionNo()).isEqualTo(4L);
        assertThat(updateCaptor.getValue().templateName()).isEqualTo("服务协议");

        mockMvc.perform(post("/api/v1/contracts/templates/3101/disable")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionNo\":\"4\",\"reason\":\"pause\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DISABLED"));

        mockMvc.perform(post("/api/v1/contracts/templates/3101/enable")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionNo\":\"5\",\"reason\":\"resume\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));

        mockMvc.perform(delete("/api/v1/contracts/templates/3101/versions/3201")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionNo\":\"0\",\"reason\":\"operator cleanup\"}"))
                .andExpect(status().isOk());

        verify(templateService).deleteDraftVersion(any(), eq(3101L), eq(3201L), eq(0L), eq("operator cleanup"));

        mockMvc.perform(delete("/api/v1/contracts/templates/3101")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionNo\":\"5\",\"reason\":\"remove disabled template\"}"))
                .andExpect(status().isOk());

        verify(templateService).deleteTemplate(any(), eq(3101L), eq(5L), eq("remove disabled template"));
    }

    @Test
    void removedSynchronousPreviewEndpointReturnsNotFound() throws Exception {
        mockMvc.perform(post("/api/v1/contracts/templates/3101/versions/3201/preview")
                        .header("Authorization", bearer()))
                .andExpect(status().isNotFound());

        verifyNoInteractions(previewService);
    }

    @Test
    void submitsAndReadsPreviewJobsThroughSafeWebProjection() throws Exception {
        when(previewService.submit(any(), eq(3101L), eq(3201L), any()))
                .thenReturn(new ContractTemplatePreviewApplicationService.PreviewJobReference(9901L));
        when(previewService.get(any(), eq(3101L), eq(3201L), eq(9901L)))
                .thenReturn(succeededPreviewJobView());

        mockMvc.perform(post("/api/v1/contracts/templates/3101/versions/3201/preview-jobs")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(previewJobPayload()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.jobId").value("9901"));

        ArgumentCaptor<CreateContractTemplatePreviewJobCommand> commandCaptor =
                ArgumentCaptor.forClass(CreateContractTemplatePreviewJobCommand.class);
        verify(previewService).submit(any(), eq(3101L), eq(3201L), commandCaptor.capture());
        assertThat(commandCaptor.getValue().versionNo()).isZero();
        assertThat(commandCaptor.getValue().documentTemplateId()).isEqualTo(4101L);
        assertThat(commandCaptor.getValue().documentRevisionId()).isEqualTo(7101L);
        assertThat(commandCaptor.getValue().documentMappingId()).isEqualTo(4201L);
        assertThat(commandCaptor.getValue().sampleData()).containsEntry("customerName", "Acme");
        assertThat(commandCaptor.getValue().signFields()).hasSize(1);

        mockMvc.perform(get("/api/v1/contracts/templates/3101/versions/3201/preview-jobs/9901")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.jobId").value("9901"))
                .andExpect(jsonPath("$.data.previewId").value("ctpa-" + "b".repeat(64)))
                .andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.fileCode").value("preview-pdf-1"))
                .andExpect(jsonPath("$.data.pdfChecksum").value("a".repeat(64)))
                .andExpect(jsonPath("$.data.pageCount").value(1))
                .andExpect(jsonPath("$.data.pages[0].pageNo").value(1))
                .andExpect(jsonPath("$.data.pages[0].width").value("595"))
                .andExpect(jsonPath("$.data.keywordMatches[0].fieldKey").value("customerSignature"))
                .andExpect(jsonPath("$.data.resolvedFields[0].positionType").value("KEYWORD"))
                .andExpect(jsonPath("$.data.inputHash").value("c".repeat(64)))
                .andExpect(jsonPath("$.data.providerFileId").doesNotExist());
    }

    @Test
    void previewJobsRequireReadPermissionBearerSysUserAndStringIds() throws Exception {
        mockMvc.perform(post("/api/v1/contracts/templates/3101/versions/3201/preview-jobs")
                        .header("Authorization", bearer(customerContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(previewJobPayload()))
                .andExpect(status().isForbidden());

        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        mockMvc.perform(post("/api/v1/contracts/templates/3101/versions/3201/preview-jobs")
                        .header("Authorization", "ApiKey template-read-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(previewJobPayload()))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/contracts/templates/3101/versions/3201/preview-jobs")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(previewJobPayload().replace("\"documentTemplateId\":\"4101\"",
                                "\"documentTemplateId\":4101")))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(previewService);
    }

    @Test
    void rejectsProviderStorageAndDownloadFieldsRecursivelyFromPreviewJobsAndSaveRequests() throws Exception {
        List<String> forbiddenFragments = List.of(
                "\"providerFileId\":\"pfid\"",
                "\"provider_file_id\":\"pfid\"",
                "\"conversionReference\":\"esign-file\"",
                "\"conversion_reference\":\"esign-file\"",
                "\"fileDownloadUrl\":\"https://example.test/file\"",
                "\"downloadUrl\":\"https://example.test/file\"",
                "\"storageKey\":\"tenant/private.pdf\"",
                "\"storage_key\":\"tenant/private.pdf\"",
                "\"objectKey\":\"object/private.pdf\"",
                "\"object_key\":\"object/private.pdf\""
        );
        for (String fragment : forbiddenFragments) {
            String payload = previewJobPayload().replace(
                    "\"customerName\":\"Acme\"",
                    "\"customerName\":\"Acme\",\"nested\":{" + fragment + "}"
            );
            mockMvc.perform(post("/api/v1/contracts/templates/3101/versions/3201/preview-jobs")
                            .header("Authorization", bearer())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isBadRequest());
        }

        String savePayload = saveVersionPayload().replace(
                "\"sampleData\":{}",
                "\"sampleData\":{\"nested\":{\"externalProviderFileId\":\"pfid\"}}"
        );
        mockMvc.perform(put("/api/v1/contracts/templates/3101/versions/3201")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(savePayload))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(previewService);
        verifyNoInteractions(templateService);
    }

    @Test
    void mapsTemplateOptimisticLockConflictToHttp409() throws Exception {
        when(templateService.saveDraft(any(), eq(3101L), any()))
                .thenThrow(ContractException.templateVersionConflict());

        mockMvc.perform(put("/api/v1/contracts/templates/3101/versions/3201")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(saveVersionPayload()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONTRACT_TEMPLATE_VERSION_CONFLICT"));
    }

    @Test
    void mapsStringIdsVersionNameAndTrustedPreviewReferencesIntoSaveCommand() throws Exception {
        when(templateService.saveDraft(any(), eq(3101L), any())).thenReturn(version());

        mockMvc.perform(put("/api/v1/contracts/templates/3101/versions/3201")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(saveVersionPayload()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("3201"));

        ArgumentCaptor<SaveContractTemplateVersionCommand> commandCaptor =
                ArgumentCaptor.forClass(SaveContractTemplateVersionCommand.class);
        verify(templateService).saveDraft(any(), eq(3101L), commandCaptor.capture());
        SaveContractTemplateVersionCommand command = commandCaptor.getValue();
        assertThat(command.versionId()).isEqualTo(3201L);
        assertThat(command.rowVersionNo()).isZero();
        assertThat(command.versionName()).isEqualTo("v1 reviewed");
        assertThat(command.documentTemplateId()).isEqualTo(4101L);
        assertThat(command.documentRevisionId()).isEqualTo(7101L);
        assertThat(command.documentMappingId()).isEqualTo(4201L);
        assertThat(command.previewId()).isEqualTo("preview-3301");
        assertThat(command.previewPdfChecksum()).isEqualTo("a".repeat(64));
    }

    @Test
    void rejectsUnknownAndContextOverrideFields() throws Exception {
        mockMvc.perform(post("/api/v1/contracts/templates")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "templateCode":"SERVICE_AGREEMENT",
                                  "templateName":"服务协议",
                                  "bizScene":"SERVICE_REQUEST",
                                  "appId":"999"
                                }
                                """))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/contracts/templates")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "templateCode":"SERVICE_AGREEMENT",
                                  "templateName":"服务协议",
                                  "bizScene":"SERVICE_REQUEST",
                                  "unexpected":true
                                }
                                """))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(templateService);
    }

    @Test
    void rejectsServerOwnedPreviewMetadataFromSaveRequest() throws Exception {
        String payload = saveVersionPayload().replace(
                "\"previewId\":\"preview-3301\"",
                "\"previewId\":\"preview-3301\",\"previewInputHash\":\"" + "b".repeat(64) + "\""
        );

        mockMvc.perform(put("/api/v1/contracts/templates/3101/versions/3201")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("invalid contract request"));

        verifyNoInteractions(templateService);
    }

    private static ContractTemplate template() {
        Instant now = Instant.parse("2026-08-09T09:00:00Z");
        return new ContractTemplate(
                3101L, 1L, "SERVICE_AGREEMENT", "服务协议", "SERVICE_REQUEST",
                ContractTemplateStatus.ACTIVE, 3201L, "渠道入驻业务合同", 1001L, 1001L,
                now, now, 4
        );
    }

    private static ContractTemplateVersion version() {
        return ContractTemplateVersion.draft(
                3201L, 1L, 3101L, 1, "v1", 4101L, 7101L, 4201L, 1001L,
                Instant.parse("2026-08-09T09:00:00Z")
        );
    }

    private static ContractTemplateVersion configuredVersion() {
        ContractTemplateVersion draft = version();
        Instant now = Instant.parse("2026-08-09T09:00:00Z");
        return draft.saveConfiguration(
                "v1 configured",
                4101L,
                7101L,
                4201L,
                java.util.Map.of(),
                List.of(),
                List.of(),
                java.util.Map.of(),
                new ContractTemplateSigningPolicy(
                        3301L, 1L, 3201L, EsignSignMode.SEQUENTIAL, 7, true,
                        now, now, 0
                ),
                SigningOptions.empty(),
                "configured",
                "b".repeat(64),
                "a".repeat(64),
                2,
                Instant.parse("2026-08-09T09:05:00Z"),
                1001L,
                now
        );
    }

    private static String saveVersionPayload() {
        return """
                {
                  "versionName":"v1 reviewed",
                  "versionNo":"0",
                  "documentTemplateId":"4101",
                  "documentRevisionId":"7101",
                  "documentMappingId":"4201",
                  "variableSchema":{},
                  "signerSchema":[],
                  "signFieldSchema":[],
                  "sampleData":{},
                  "signMode":"SEQUENTIAL",
                  "signDeadlineDays":7,
                  "allowRuntimeSelection":true,
                  "entityOptions":[{"signingEntityId":"1101","defaultOption":true}],
                  "signerOptions":[{"signingAuthorizationId":"1401","defaultOption":true}],
                  "sealOptions":[{"sealProfileId":"1301","defaultOption":true}],
                  "changeSummary":"configure v1",
                  "previewId":"preview-3301",
                  "previewPdfChecksum":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
                }
                """;
    }

    private static String previewJobPayload() {
        return """
                {
                  "versionNo":"0",
                  "documentTemplateId":"4101",
                  "documentRevisionId":"7101",
                  "documentMappingId":"4201",
                  "sampleData":{"customerName":"Acme"},
                  "signFields":[{
                    "fieldKey":"customerSignature",
                    "signerKey":"customer",
                    "actionsBySignerType":{"PERSON":"PERSON_SIGNATURE"},
                    "positionType":"KEYWORD",
                    "keyword":"客户签署",
                    "keywordOccurrence":1,
                    "keywordOffsetX":"0",
                    "keywordOffsetY":"0",
                    "width":"120",
                    "height":"40"
                  }]
                }
                """;
    }

    private static ContractTemplatePreviewJobView succeededPreviewJobView() {
        return new ContractTemplatePreviewJobView(
                9901L,
                "ctpa-" + "b".repeat(64),
                ContractTemplatePreviewJobView.Status.SUCCEEDED,
                "preview-pdf-1",
                "a".repeat(64),
                1,
                List.of(new ContractTemplatePreviewJobView.PageView(1, "595", "842", 0)),
                List.of(new ContractTemplatePreviewJobView.KeywordMatchView(
                        "customerSignature", 1, 1, "100", "200"
                )),
                List.of(new ContractTemplatePreviewJobView.ResolvedFieldView(
                        "customerSignature", "KEYWORD", 1, "100", "200", "120", "40"
                )),
                "c".repeat(64),
                null,
                Instant.parse("2026-08-12T08:00:00Z")
        );
    }
}
