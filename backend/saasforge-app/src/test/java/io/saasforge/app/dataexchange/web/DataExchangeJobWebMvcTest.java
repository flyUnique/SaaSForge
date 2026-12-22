package io.saasforge.app.dataexchange.web;

import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.export.SubmitExportCommand;
import io.saasforge.dataexchange.application.importing.CreateImportJobCommand;
import io.saasforge.dataexchange.application.job.DataExchangeJobPage;
import io.saasforge.dataexchange.application.job.DataExchangeJobPageQuery;
import io.saasforge.dataexchange.application.job.DataExchangeJobStepView;
import io.saasforge.dataexchange.application.job.DataExchangeJobView;
import io.saasforge.iam.application.AuthenticateApiKeyCommand;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStepStatus;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DataExchangeJobWebMvcTest extends AbstractDataExchangeWebMvcTest {

    @Test
    void getsMaskedDataExchangeJobWithoutRawPayloadOrResultPayload() throws Exception {
        when(jobQueryService.get(any(), eq(9001L))).thenReturn(jobView());

        mockMvc.perform(get("/api/v1/data-exchange/jobs/9001")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.jobId").value("9001"))
                .andExpect(jsonPath("$.data.statistics.rowCount").value(12))
                .andExpect(jsonPath("$.data.statistics.resultFileCode").value("file_export_001"))
                .andExpect(jsonPath("$.data.steps[0].stepName").value("generate:result"))
                .andExpect(jsonPath("$.data.steps[0].statistics.rowCount").value(12))
                .andExpect(jsonPath("$.data.payload").doesNotExist())
                .andExpect(jsonPath("$.data.resultPayload").doesNotExist())
                .andExpect(content().string(not(containsString("parameters"))))
                .andExpect(content().string(not(containsString("signedUrl"))));
    }

    @Test
    void listsMaskedJobsWithCurrentTenantAndStringIds() throws Exception {
        when(jobQueryService.page(any())).thenReturn(new DataExchangeJobPage(List.of(jobView()), 1, 1, 20));

        mockMvc.perform(get("/api/v1/data-exchange/jobs")
                        .header("Authorization", bearer())
                        .param("tenantId", "999")
                        .param("jobType", "data_exchange_export")
                        .param("status", "SUCCEEDED")
                        .param("pageNo", "1")
                        .param("pageSize", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].jobId").value("9001"))
                .andExpect(jsonPath("$.data.items[0].statistics.rowCount").value(12))
                .andExpect(jsonPath("$.data.total").value("1"));

        ArgumentCaptor<DataExchangeJobPageQuery> captor = ArgumentCaptor.forClass(DataExchangeJobPageQuery.class);
        verify(jobQueryService).page(captor.capture());
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().jobType()).isEqualTo("data_exchange_export");
    }

    @Test
    void exportJobCreationAllowsApiKeyButImportCreationRequiresBearer() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any(AuthenticateApiKeyCommand.class)))
                .thenReturn(dataExchangeApiKeyContext());
        when(exportApplicationService.submit(any())).thenReturn(jobView());

        mockMvc.perform(post("/api/v1/data-exchange/export-jobs")
                        .header("Authorization", "ApiKey raw-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "templateVersionId": "4101",
                                  "outputFormat": "xlsx",
                                  "parameters": {
                                    "status": "ACTIVE"
                                  },
                                  "idempotencyKey": "export:customer:active"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.jobId").value("9001"));

        ArgumentCaptor<SubmitExportCommand> exportCaptor = ArgumentCaptor.forClass(SubmitExportCommand.class);
        verify(exportApplicationService).submit(exportCaptor.capture());
        assertThat(exportCaptor.getValue().context().authMethod()).isEqualTo(AuthenticationMethod.API_KEY);

        mockMvc.perform(post("/api/v1/data-exchange/import-jobs")
                        .header("Authorization", "ApiKey raw-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "templateVersionId": "4101",
                                  "idempotencyKey": "import:customer:20260716"
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verifyNoInteractions(importApplicationService);
    }

    @Test
    void importValidationConfirmationRetryAndCancelUseCurrentSecurityContext() throws Exception {
        when(importApplicationService.startValidation(any(), eq(9001L))).thenReturn(jobView());
        when(importApplicationService.confirm(any(), eq(9001L))).thenReturn(jobView());
        when(jobQueryService.retry(any(), eq(9001L))).thenReturn(jobView());
        when(jobQueryService.cancel(any(), eq(9001L))).thenReturn(jobView());

        mockMvc.perform(post("/api/v1/data-exchange/import-jobs/9001/start-validation")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.jobId").value("9001"));
        mockMvc.perform(post("/api/v1/data-exchange/import-jobs/9001/confirm")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/data-exchange/jobs/9001/retry")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/data-exchange/jobs/9001/cancel")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk());
    }

    @Test
    void sourceUploadUsesTrustedScopeAndReplacesOnlyTheImportRole() throws Exception {
        FileAsset asset = mock(FileAsset.class);
        when(asset.fileCode()).thenReturn("uploaded-source");
        when(fileApplicationService.directUploadReplacingActiveRole(any())).thenReturn(asset);
        MockMultipartFile source = new MockMultipartFile("file", "records.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3, 4});
        mockMvc.perform(multipart("/api/v1/data-exchange/import-jobs/9007199254740993/source").file(source)
                        .header("Authorization", bearer()).param("tenantId", "999").param("appId", "998")
                        .param("actorId", "997").param("bizRole", "EXPORT_RESULT"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.fileCode").value("uploaded-source"));
        ArgumentCaptor<DirectFileUploadCommand> command = ArgumentCaptor.forClass(DirectFileUploadCommand.class);
        verify(fileApplicationService).directUploadReplacingActiveRole(command.capture());
        assertThat(command.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(command.getValue().context().appId()).isEqualTo(1L);
        assertThat(command.getValue().context().actor().actorId()).isEqualTo(1001L);
        assertThat(command.getValue().bizType()).isEqualTo("async_job");
        assertThat(command.getValue().bizId()).isEqualTo("9007199254740993");
        assertThat(command.getValue().bizRole()).isEqualTo("IMPORT_SOURCE");
        assertThat(command.getValue().visibility()).isEqualTo(FileVisibility.INTERNAL);
        assertThat(command.getValue().sensitivityLevel()).isEqualTo(FileSensitivityLevel.INTERNAL);
    }

    @Test
    void sourceUploadRejectsWrongMediaTypeBeforeCallingFileStorage() throws Exception {
        mockMvc.perform(multipart("/api/v1/data-exchange/import-jobs/9001/source")
                        .file(new MockMultipartFile("file", "source.csv", "text/csv", new byte[]{1}))
                        .header("Authorization", bearer()))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(fileApplicationService);
    }

    private static DataExchangeJobView jobView() {
        return new DataExchangeJobView(
                9001L,
                "data_exchange_export",
                "data_exchange_template_version",
                "4101",
                AsyncJobStatus.SUCCEEDED,
                100,
                "finished",
                List.of(new DataExchangeJobStepView(
                        "generate:result",
                        AsyncJobStepStatus.SUCCEEDED,
                        Map.of("rowCount", 12, "resultFileCode", "file_export_001"),
                        null
                )),
                Map.of("businessOutcome", "EXPORTED", "rowCount", 12, "resultFileCode", "file_export_001"),
                null
        );
    }

    private static SecurityContext dataExchangeApiKeyContext() {
        return new SecurityContext(
                new TenantContext(1L, "tenant-1", "INTERNAL", "Tenant 1", 1L),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                Set.of(1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "api-key-user", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(
                        ExchangePermissionCodes.JOB_EXPORT,
                        ExchangePermissionCodes.JOB_READ
                ),
                List.of(new SecurityDataScope("data-exchange", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-api-key",
                AuthenticationMethod.API_KEY
        );
    }
}
