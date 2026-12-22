package io.saasforge.app.dataexchange.web;

import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.common.VersionView;
import io.saasforge.dataexchange.application.template.ExchangeTemplateAccessService;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.file.application.CreateFileAccessUrlCommand;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileAccessUrlResult;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;

import java.net.URI;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ExchangeTemplateWebMvcTest extends AbstractDataExchangeWebMvcTest {

    @Test
    void rejectsLegacyRootScopeBeforeCreatingResource() throws Exception {
        mockMvc.perform(post("/api/v1/data-exchange/templates").header("Authorization", bearer())
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"templateCode\":\"current\",\"direction\":\"EXPORT\",\"scope\":\"APP\"}"))
                .andExpect(status().isBadRequest());
        org.mockito.Mockito.verifyNoInteractions(templateApplicationService);
    }

    @Test
    void exposesDraftDefinitionUpdateWithRealDigestAndTrustedContext() throws Exception {
        when(templateApplicationService.updateDraft(any(), eq(4101L), eq("digest"), any()))
                .thenReturn(new VersionView(ExchangeResourceType.TEMPLATE, 4001L, 4101L, 1,
                        ExchangeConfigSource.ONLINE, ExchangeVersionStatus.DRAFT, "updated-digest"));
        mockMvc.perform(put("/api/v1/data-exchange/template-versions/4101")
                        .header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expectedContentDigest":"digest","definition":{"sheetName":"Data","headers":["name"]}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value("4101"));
        verify(templateApplicationService).updateDraft(any(), eq(4101L), eq("digest"), any());
    }

    @Test
    void exposesTemplateDisableThroughTheApplicationService() throws Exception {
        mockMvc.perform(post("/api/v1/data-exchange/templates/4001/disable")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk());
        verify(templateApplicationService).setEnabled(any(), eq(4001L), eq(false));
    }

    @Test
    void createsTemplateVersionWithStringVersionId() throws Exception {
        when(templateApplicationService.createDraft(any(), eq(4001L), any()))
                .thenReturn(new VersionView(
                        ExchangeResourceType.TEMPLATE,
                        4001L,
                        4101L,
                        1,
                        ExchangeConfigSource.ONLINE,
                        ExchangeVersionStatus.DRAFT,
                        "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
                ));

        mockMvc.perform(post("/api/v1/data-exchange/templates/4001/versions")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "processingMode": "DIRECT_WRITE",
                                  "queryVersionId": "2101",
                                  "definition": {"columns":[{"name":"customerNo"}]},
                                  "maxRows": 1000,
                                  "timeoutSeconds": 60
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value("4101"));
    }

    @Test
    void templateDownloadEndpointUsesFileModuleAuthorization() throws Exception {
        when(templateAccessService.download(any(), eq(4101L)))
                .thenReturn(new ExchangeTemplateAccessService.TemplateFileReference(4101L, "file_tpl_001"));
        when(fileApplicationService.createAccessUrl(any()))
                .thenReturn(new FileAccessUrlResult(
                        "file_tpl_001",
                        FileAccessAction.DOWNLOAD,
                        URI.create("https://files.example.test/template.xlsx"),
                        "GET",
                        Map.of(),
                        Instant.parse("2026-07-15T08:30:00Z"),
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                        "template.xlsx"
                ));

        mockMvc.perform(get("/api/v1/data-exchange/template-versions/4101/download")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value("4101"))
                .andExpect(jsonPath("$.data.file.fileCode").value("file_tpl_001"))
                .andExpect(jsonPath("$.data.file.action").value("DOWNLOAD"));

        ArgumentCaptor<CreateFileAccessUrlCommand> captor =
                ArgumentCaptor.forClass(CreateFileAccessUrlCommand.class);
        verify(fileApplicationService).createAccessUrl(captor.capture());
        assertThat(captor.getValue().fileCode()).isEqualTo("file_tpl_001");
        assertThat(captor.getValue().action()).isEqualTo(FileAccessAction.DOWNLOAD);
        assertThat(captor.getValue().bizType()).isEqualTo("exchange_template_version");
        assertThat(captor.getValue().bizId()).isEqualTo("4101");
    }
}
