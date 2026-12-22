package io.saasforge.app.document.web;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.document.application.DocumentTemplateManagementApplicationService;
import io.saasforge.document.domain.DocumentFieldMappingRule;
import io.saasforge.document.domain.DocumentFieldMappingType;
import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.document.domain.DocumentTemplateMapping;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.AuthorizationRequest;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = DocumentTemplateController.class,
        properties = {
                "saasforge.auth.token-secret=document-template-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class DocumentTemplateControllerWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private DocumentTemplateManagementApplicationService service;

    @Test
    void listsTemplatesWithStringIdsAndReadPermission() throws Exception {
        when(service.list(any())).thenReturn(List.of(detail()));

        mockMvc.perform(get("/api/v1/document/templates")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value("8101"))
                .andExpect(jsonPath("$.data[0].versionNo").value("2"))
                .andExpect(jsonPath("$.data[0].currentFile.fileCode").value("doc-file"))
                .andExpect(jsonPath("$.data[0].mappings[0].id").value("9101"))
                .andExpect(jsonPath("$.data[0].mappings[0].versionNo").value("0"))
                .andExpect(jsonPath("$.data[0].mappings[0].definition.fields[0].targetField").value("companyName"));

        assertAuthorization("document:template:read");
    }

    @Test
    void createsTemplateWithMultipartMetadataAndFile() throws Exception {
        when(service.create(any(), any(), any())).thenReturn(detail());

        MockMultipartFile metadata = new MockMultipartFile(
                "metadata",
                "",
                MediaType.APPLICATION_JSON_VALUE,
                """
                        {
                          "templateCode":"SERVICE_AGREEMENT",
                          "templateVersion":"v1",
                          "templateName":"服务协议",
                          "templateType":"DOCX_TEXT",
                          "status":"ACTIVE",
                          "configPayload":{"placeholderSyntax":"${name}"}
                        }
                        """.getBytes()
        );
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "channel.docx",
                DocumentTemplateManagementApplicationService.DOCX_CONTENT_TYPE,
                "docx".getBytes()
        );

        mockMvc.perform(multipart("/api/v1/document/templates")
                        .file(metadata)
                        .file(file)
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("8101"));

        verify(service).create(any(), any(), any());
        assertAuthorization("document:template:manage");
    }

    @Test
    void updatesRetiresDeletesAndReplacesFileWithStringVersions() throws Exception {
        when(service.update(any(), eq(8101L), any())).thenReturn(detail());
        when(service.retire(any(), eq(8101L), eq(2L))).thenReturn(retiredDetail());
        when(service.replaceFile(any(), eq(8101L), eq(2L), any())).thenReturn(pdfDetail());

        mockMvc.perform(put("/api/v1/document/templates/8101")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "versionNo":"2",
                                  "templateCode":"SERVICE_AGREEMENT",
                                  "templateVersion":"v1",
                                  "templateName":"服务协议新版",
                                  "templateType":"DOCX_TEXT",
                                  "status":"ACTIVE",
                                  "configPayload":{}
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionNo").value("2"));
        assertAuthorization("document:template:manage");

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "channel.pdf",
                MediaType.APPLICATION_PDF_VALUE,
                "pdf".getBytes()
        );
        mockMvc.perform(multipart("/api/v1/document/templates/8101/file")
                        .file(file)
                        .param("versionNo", "2")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.templateType").value("PDF_ACROFORM"));

        mockMvc.perform(post("/api/v1/document/templates/8101/retire")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionNo\":\"2\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RETIRED"));

        mockMvc.perform(delete("/api/v1/document/templates/8101")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionNo\":\"2\",\"reason\":\"no longer used\"}"))
                .andExpect(status().isOk());

        verify(service).delete(any(), eq(8101L), eq(2L), eq("no longer used"));
    }

    @Test
    void managesMappings() throws Exception {
        when(service.createMapping(any(), eq(8101L), any())).thenReturn(detail());
        when(service.updateMapping(any(), eq(8101L), eq(9101L), any())).thenReturn(detail());

        mockMvc.perform(post("/api/v1/document/templates/8101/mappings")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mappingPayload(null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.mappings[0].mappingCode").value("default"));

        mockMvc.perform(put("/api/v1/document/templates/8101/mappings/9101")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mappingPayload("0")))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/v1/document/templates/8101/mappings/9101")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionNo\":\"0\"}"))
                .andExpect(status().isOk());

        verify(service).deleteMapping(any(), eq(8101L), eq(9101L), eq(0L));
    }

    @Test
    void returnsConflictWhenRetiredTemplateIsStillReferenced() throws Exception {
        doThrow(new ApplicationException(
                        ErrorType.CONFLICT,
                        "DOCUMENT_TEMPLATE_IN_USE",
                        "document template is referenced by business data"
                ))
                .when(service).delete(any(), eq(8101L), eq(2L), any());

        mockMvc.perform(delete("/api/v1/document/templates/8101")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionNo\":\"2\",\"reason\":\"cleanup\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOCUMENT_TEMPLATE_IN_USE"));
    }

    @Test
    void returnsMappingSpecificConflictWhenMappingIsStillReferenced() throws Exception {
        doThrow(new ApplicationException(
                        ErrorType.CONFLICT,
                        "DOCUMENT_TEMPLATE_MAPPING_IN_USE",
                        "document template mapping is referenced by business data"
                ))
                .when(service).deleteMapping(any(), eq(8101L), eq(9101L), eq(0L));

        mockMvc.perform(delete("/api/v1/document/templates/8101/mappings/9101")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionNo\":\"0\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOCUMENT_TEMPLATE_MAPPING_IN_USE"));
    }

    @Test
    void rejectsCustomerBearerAndApiKey() throws Exception {
        mockMvc.perform(get("/api/v1/document/templates")
                        .header("Authorization", bearer(customerContext())))
                .andExpect(status().isForbidden());

        when(apiKeyApplicationService.authenticateApiKey(any()))
                .thenReturn(apiKeyContext());

        mockMvc.perform(get("/api/v1/document/templates")
                        .header("Authorization", "ApiKey document-template-key"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(service);
    }

    private void assertAuthorization(String permissionCode) {
        ArgumentCaptor<AuthorizationRequest> captor = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, org.mockito.Mockito.atLeastOnce()).authorize(any(), captor.capture());
        assertThat(captor.getAllValues().getLast().permissionCode()).isEqualTo(permissionCode);
        assertThat(captor.getAllValues().getLast().resourceCode()).isEqualTo("document:template");
    }

    private static String mappingPayload(String versionNo) {
        String versionPart = versionNo == null ? "" : "\"versionNo\":\"" + versionNo + "\",";
        return """
                {
                  %s
                  "mappingCode":"default",
                  "mappingName":"默认映射",
                  "status":"ACTIVE",
                  "definition":{
                    "fields":[{
                      "targetField":"companyName",
                      "sourcePath":"company.name",
                      "type":"TEXT",
                      "required":true,
                      "defaultValue":null,
                      "transforms":[],
                      "onValue":null,
                      "offValue":null,
                      "invertBoolean":false
                    }]
                  }
                }
                """.formatted(versionPart);
    }

    private static DocumentTemplateManagementApplicationService.DocumentTemplateDetail detail() {
        return new DocumentTemplateManagementApplicationService.DocumentTemplateDetail(
                template(DocumentTemplateType.DOCX_TEXT, DocumentTemplateStatus.ACTIVE, "doc-file"),
                new DocumentTemplateManagementApplicationService.DocumentTemplateFile(
                        "doc-file",
                        "channel.docx",
                        DocumentTemplateManagementApplicationService.DOCX_CONTENT_TYPE,
                        128,
                        "checksum"
                ),
                List.of(mapping()),
                new io.saasforge.document.port.DocumentTemplateRevisionRepository.Head(1L, 8101L, 0, 1, 8102L, null)
        );
    }

    private static DocumentTemplateManagementApplicationService.DocumentTemplateDetail retiredDetail() {
        return new DocumentTemplateManagementApplicationService.DocumentTemplateDetail(
                template(DocumentTemplateType.DOCX_TEXT, DocumentTemplateStatus.RETIRED, "doc-file"),
                null,
                List.of(mapping()),
                new io.saasforge.document.port.DocumentTemplateRevisionRepository.Head(1L, 8101L, 0, 1, 8102L, null)
        );
    }

    private static DocumentTemplateManagementApplicationService.DocumentTemplateDetail pdfDetail() {
        return new DocumentTemplateManagementApplicationService.DocumentTemplateDetail(
                template(DocumentTemplateType.PDF_ACROFORM, DocumentTemplateStatus.ACTIVE, "pdf-file"),
                new DocumentTemplateManagementApplicationService.DocumentTemplateFile(
                        "pdf-file",
                        "channel.pdf",
                        MediaType.APPLICATION_PDF_VALUE,
                        128,
                        "checksum-pdf"
                ),
                List.of(mapping()),
                new io.saasforge.document.port.DocumentTemplateRevisionRepository.Head(1L, 8101L, 0, 1, 8102L, null)
        );
    }

    private static DocumentTemplate template(
            DocumentTemplateType type,
            DocumentTemplateStatus status,
            String fileCode
    ) {
        String contentType = type == DocumentTemplateType.PDF_ACROFORM
                ? MediaType.APPLICATION_PDF_VALUE
                : DocumentTemplateManagementApplicationService.DOCX_CONTENT_TYPE;
        return new DocumentTemplate(
                8101L,
                1L,
                "SERVICE_AGREEMENT",
                "v1",
                "服务协议",
                type,
                DocumentTemplateSource.fileAsset(1L, fileCode),
                contentType,
                "checksum",
                status,
                Map.of("placeholderSyntax", "${name}"),
                2L
        , io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
    }

    private static DocumentTemplateMapping mapping() {
        return new DocumentTemplateMapping(
                9101L,
                1L,
                8101L,
                "default",
                "默认映射",
                DocumentTemplateMappingStatus.ACTIVE,
                new DocumentTemplateMappingDefinition(List.of(new DocumentFieldMappingRule(
                        "companyName",
                        "company.name",
                        DocumentFieldMappingType.TEXT,
                        true,
                        null,
                        List.of(),
                        null,
                        null,
                        false
                ))),
                0L
        , io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
    }
}
