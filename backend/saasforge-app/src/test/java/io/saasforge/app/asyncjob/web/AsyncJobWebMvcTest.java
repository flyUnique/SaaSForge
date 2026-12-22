package io.saasforge.app.asyncjob.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.asynctask.core.AsyncHookDispatcher;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobNotFoundException;
import io.saasforge.asynctask.core.AsyncJobPage;
import io.saasforge.asynctask.core.AsyncJobPageQuery;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobResultTransitionService;
import io.saasforge.asynctask.core.AsyncJobResultWritebackProcessor;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobSummary;
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobStepStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWritebackCommand;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackContextHolder;
import io.saasforge.asynctask.core.AsyncJobWritebackException;
import io.saasforge.asynctask.core.AsyncJobWritebackFailure;
import io.saasforge.asynctask.core.AsyncJobWritebackOperation;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenService;
import io.saasforge.asynctask.port.AsyncJobWritebackUseCase;
import io.saasforge.dataexchange.application.export.DataExchangeExportApplicationService;
import io.saasforge.dataexchange.application.export.ExportJobPayload;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AsyncJobController.class)
class AsyncJobWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean
    private io.saasforge.notification.port.NotificationHttpRepository notificationHttpRepository;

    @MockitoBean
    private AsyncJobRepository asyncJobRepository;

    @MockitoBean
    private AsyncJobService asyncJobService;

    @MockitoBean
    private AsyncJobProgressService progressService;

    @MockitoBean
    private AsyncJobWritebackUseCase writebackUseCase;

    @MockitoBean
    private AsyncJobWritebackTokenService writebackTokenService;

    @MockitoBean
    private AsyncJobControlService controlService;

    @BeforeEach
    void defaultAppScopedJobLookup() {
        when(writebackTokenService.supports(any(String.class),
                any(io.saasforge.asynctask.port.AsyncJobWritebackTokenClassification.class)))
                .thenCallRealMethod();
        when(asyncJobRepository.findById(eq(1L), eq(1L), any(Long.class)))
                .thenAnswer(invocation -> Optional.of(asyncJob(
                        invocation.getArgument(2), 0, "", Map.of()
                )));
    }

    @Test
    void platformTenantCanInspectPlatformJobWithoutFabricatedApp() throws Exception {
        AsyncJob job = AsyncJob.create(new SubmitAsyncJobCommand(1L, null, "data_retention_cleanup", "scheduled_task",
                "101", Map.of(), 3, null, AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofMinutes(10), null, false,
                io.saasforge.security.ExecutionScope.PLATFORM), 9001L, AsyncJobRequester.system(),
                "platform-test", Instant.now());
        when(asyncJobRepository.findById(1L, 1L, 9001L)).thenReturn(Optional.empty());
        when(asyncJobRepository.findPlatformById(9001L)).thenReturn(Optional.of(job));

        mockMvc.perform(get("/api/v1/async-jobs/9001").header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.executionScope").value("PLATFORM"))
                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.hasKey("sourceAppId")))
                .andExpect(jsonPath("$.data.sourceAppId").isEmpty());
    }

    @Test
    void scheduledCallbackCannotBeSubmittedThroughGenericJobApi() throws Exception {
        mockMvc.perform(post("/api/v1/async-jobs").header("Authorization", "Bearer " + token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"jobType\":\"scheduled-http-callback\",\"bizType\":\"scheduled_task\",\"bizId\":\"1\",\"payload\":{\"profileId\":\"301\"},\"maxAttempts\":1}"))
                .andExpect(status().isNotFound());
        verify(asyncJobService, never()).submit(any(), any());
    }


    @Test
    void nativeOAuthJobsCannotBeForgedRetriedCancelledOrOverwrittenThroughTheGenericApi() throws Exception {
        mockMvc.perform(post("/api/v1/async-jobs").header("Authorization","Bearer "+token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"jobType\":\"credential-oauth-operation\",\"bizType\":\"credential_oauth_operation\",\"bizId\":\"41\",\"payload\":{\"operationId\":\"41\"},\"maxAttempts\":1}"))
                .andExpect(status().isNotFound());
        var job=asyncJobOfType(9001L,"credential-oauth-operation",Map.of("operationId","41"));
        when(asyncJobRepository.findById(1L,1L,9001L)).thenReturn(Optional.of(job));
        for(String action:List.of("retry","cancel")) {
            mockMvc.perform(post("/api/v1/async-jobs/9001/"+action).header("Authorization","Bearer "+token())).andExpect(status().isNotFound());
        }
        mockMvc.perform(put("/api/v1/async-jobs/9001/result").header("Authorization","Bearer "+token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"resultPayload\":{}}")).andExpect(status().isNotFound());
        verify(asyncJobService,never()).submit(any(),any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"http-callback", "workflow-http"})
    void ownedHttpJobsCannotBeForgedRetriedCancelledOrOverwrittenThroughTheGenericApi(String jobType) throws Exception {
        mockMvc.perform(post("/api/v1/async-jobs").header("Authorization","Bearer "+token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"jobType\":\"" + jobType + "\",\"bizType\":\"http_endpoint_profile\",\"bizId\":\"41\",\"payload\":{\"operationId\":\"41\"},\"maxAttempts\":1}"))
                .andExpect(status().isNotFound());
        var job=asyncJobOfType(9001L,jobType,Map.of("operationId","41"));
        when(asyncJobRepository.findById(1L,1L,9001L)).thenReturn(Optional.of(job));
        for(String action:List.of("retry","cancel")) {
            mockMvc.perform(post("/api/v1/async-jobs/9001/"+action).header("Authorization","Bearer "+token())).andExpect(status().isNotFound());
        }
        mockMvc.perform(put("/api/v1/async-jobs/9001/result").header("Authorization","Bearer "+token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"resultPayload\":{}}")).andExpect(status().isNotFound());
        verify(asyncJobService,never()).submit(any(),any());
    }


    @Test
    void notificationJobsCannotBeForgedAndBoundHttpJobsAreReadOnlyThroughGenericControl() throws Exception {
        mockMvc.perform(post("/api/v1/async-jobs").header("Authorization","Bearer "+token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"jobType\":\"notification.send-delivery\",\"bizType\":\"message_delivery\",\"bizId\":\"41\",\"payload\":{\"deliveryId\":\"41\"},\"maxAttempts\":3}"))
                .andExpect(status().isNotFound());
        var job=AsyncJob.create(new SubmitAsyncJobCommand(1L,1L,"notification.send-delivery","message_delivery","41",
                Map.of("deliveryId","41"),3,"notification:delivery:41:http:1",AsyncJobTriggerMode.THREAD,0,Duration.ofMinutes(5),null,false),
                9001L,AsyncJobRequester.system(),"trace",Instant.now());
        when(asyncJobRepository.findById(1L,1L,9001L)).thenReturn(Optional.of(job));
        var binding=org.mockito.Mockito.mock(io.saasforge.notification.domain.http.NotificationHttpDelivery.class);
        when(notificationHttpRepository.findDelivery(1L,1L,41L)).thenReturn(Optional.of(binding));
        // The exact deliveryId is restored from the persisted job, never from a mutation body.
        for(String action:List.of("retry","cancel")) {
            mockMvc.perform(post("/api/v1/async-jobs/9001/"+action).header("Authorization","Bearer "+token())).andExpect(status().isNotFound());
        }
        mockMvc.perform(put("/api/v1/async-jobs/9001/result").header("Authorization","Bearer "+token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"resultPayload\":{}}" )).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/async-jobs/9001").header("Authorization","Bearer "+token())).andExpect(status().isOk());
    }

    @Test
    void copiedExportPayloadCannotEnterThroughGenericCreation() throws Exception {
        var copied = acceptedExportFixture();
        when(asyncJobService.submit(any(), any(), any(SecurityContext.class))).thenReturn(copied);
        var body = objectMapper.writeValueAsString(Map.of("jobType", copied.jobType(), "bizType", copied.bizType(),
                "bizId", copied.bizId(), "payload", copied.payload(), "maxAttempts", 3, "triggerMode", "THREAD"));

        mockMvc.perform(post("/api/v1/async-jobs").header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNotFound());
        verify(asyncJobService, never()).submit(any(), any(), any(SecurityContext.class));
    }

    @Test
    void authorizedGenericInspectionAndControlContinueForAcceptedExports() throws Exception {
        var job = acceptedExportFixture();
        when(asyncJobRepository.findById(1L, 1L, job.jobId())).thenReturn(Optional.of(job));
        when(controlService.retry(1L, 1L, job.jobId())).thenReturn(job);
        when(controlService.cancel(1L, 1L, job.jobId())).thenReturn(job);

        mockMvc.perform(get("/api/v1/async-jobs/9001").header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.payload.queryVersionId").value("47"));
        for (String action : List.of("retry", "cancel")) {
            mockMvc.perform(post("/api/v1/async-jobs/9001/" + action).header("Authorization", "Bearer " + token()))
                    .andExpect(status().isOk());
        }
        verify(controlService).retry(1L, 1L, job.jobId());
        verify(controlService).cancel(1L, 1L, job.jobId());
    }

    private static AsyncJob acceptedExportFixture() {
        var payload = new ExportJobPayload(41L, "a".repeat(64), 47L, "b".repeat(64), 53L, "c".repeat(64),
                "d".repeat(64), "CSV", Map.of("period", "2026-11"));
        return AsyncJob.create(new SubmitAsyncJobCommand(1L, 1L, DataExchangeExportApplicationService.JOB_TYPE,
                DataExchangeExportApplicationService.BIZ_TYPE_TEMPLATE_VERSION, "41", payload.toPayload(),
                3, "copied-export-fixture", AsyncJobTriggerMode.THREAD, 0, Duration.ofMinutes(1)),
                9001L, new AsyncJobRequester(PrincipalType.SYS_USER, 1L), "trace", Instant.now());
    }

    @Test
    void protectedContractJobsCannotBeCreatedByBearerOrApiKey() throws Exception {
        String body = """
                {"jobType":"contract_template_preview","bizType":"template","bizId":"1",
                 "payload":{},"maxAttempts":1}
                """;

        mockMvc.perform(post("/api/v1/async-jobs")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNotFound());
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeySecurityContext());
        mockMvc.perform(post("/api/v1/async-jobs")
                        .header("Authorization", "ApiKey ordinary-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.replace("contract_template_preview", "contract_generate")))
                .andExpect(status().isNotFound());

        verify(asyncJobService, never()).submit(any(), any());
    }

    @Test
    void protectedContractJobByIdOperationsReturnSafeDisplayOnlyBeforeDownstreamMutation() throws Exception {
        AsyncJob protectedJob = contractTemplatePreviewJobWithRuntimePayload(9001L);
        when(asyncJobRepository.findById(1L, 1L, 9001L)).thenReturn(Optional.of(protectedJob));

        mockMvc.perform(get("/api/v1/async-jobs/9001").header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.jobType").value("contract_template_preview"))
                .andExpect(jsonPath("$.data.payload.templateId").value("3101"))
                .andExpect(jsonPath("$.data.payload.versionId").value("3201"))
                .andExpect(jsonPath("$.data.payload.inputHash").value("c".repeat(64)))
                .andExpect(jsonPath("$.data.payload.signFieldCount").value(1))
                .andExpect(jsonPath("$.data.payload.sampleData").doesNotExist())
                .andExpect(jsonPath("$.data.payload.signFields").doesNotExist())
                .andExpect(jsonPath("$.data.resultPayload.previewId").value("ctpa-" + "e".repeat(64)))
                .andExpect(jsonPath("$.data.resultPayload.pageCount").value(1))
                .andExpect(jsonPath("$.data.resultPayload.pages").doesNotExist())
                .andExpect(jsonPath("$.data.resultPayload.keywordMatches").doesNotExist())
                .andExpect(jsonPath("$.data.resultPayload.resolvedFields").doesNotExist())
                .andExpect(jsonPath("$.data.steps[0].stepName").value("esign-document-upload"))
                .andExpect(jsonPath("$.data.steps[0].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.steps[0].resultPayload.*", org.hamcrest.Matchers.hasSize(0)))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Acme Limited"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("customerSignature"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("provider-file-1"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("conversion-ref-1"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("private/provider.pdf"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("provider.example"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("raw provider error"))));
        mockMvc.perform(post("/api/v1/async-jobs/9001/retry").header("Authorization", "Bearer " + token()))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/async-jobs/9001/cancel").header("Authorization", "Bearer " + token()))
                .andExpect(status().isNotFound());
        mockMvc.perform(patch("/api/v1/async-jobs/9001/progress")
                        .header("Authorization", "Bearer " + token()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"progressPercent\":1,\"progressDescription\":\"started\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(put("/api/v1/async-jobs/9001/result")
                        .header("Authorization", "Bearer " + token()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resultPayload\":{}}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(put("/api/v1/async-jobs/9001/steps/upload/result")
                        .header("Authorization", "Bearer " + token()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"SUCCEEDED\",\"resultPayload\":{}}"))
                .andExpect(status().isNotFound());

        verify(controlService, never()).retry(any(), any(), any());
        verify(controlService, never()).cancel(any(), any(), any());
        verify(progressService, never()).updateProgress(any(), any(), any(), any(Integer.class), any());
        verify(progressService, never()).updateResultPayload(any(), any(), any(), any());
        verify(progressService, never()).updateStepResult(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void genericResponseRecursivelyRedactsProviderStorageAndUrlKeys() throws Exception {
        when(asyncJobRepository.findById(1L, 1L, 9001L)).thenReturn(Optional.of(asyncJobOfType(
                9001L, "ordinary", Map.of(
                        "safe", true,
                        "nested", Map.of(
                                "providerFileId", "provider-secret",
                                "items", List.of(Map.of(
                                        "storageKey", "tenant/private.pdf",
                                        "downloadUrl", "https://private.example/token",
                                        "safeValue", 7
                                ))
                        )
                )
        )));

        mockMvc.perform(get("/api/v1/async-jobs/9001").header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.resultPayload.safe").value(true))
                .andExpect(jsonPath("$.data.resultPayload.nested.items[0].safeValue").value(7))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("provider-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("private.pdf"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("private.example"))));
    }

    @Test
    void genericResponseSanitizesNestedPojoWithExactDenyKeysAndPreservesSafeFields() throws Exception {
        when(asyncJobRepository.findById(1L, 1L, 9001L)).thenReturn(Optional.of(
                ordinaryJobWithNestedPojo(9001L)
        ));

        mockMvc.perform(get("/api/v1/async-jobs/9001").header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.resultPayload.providerStatus").value("READY"))
                .andExpect(jsonPath("$.data.resultPayload.designUrl").value("https://safe.example/design"))
                .andExpect(jsonPath("$.data.resultPayload.map.designurl").value("safe-lower-design-url"))
                .andExpect(jsonPath("$.data.resultPayload.map.designationid").value("safe-designation-id"))
                .andExpect(jsonPath("$.data.resultPayload.map.signingEntityId").value("safe-signing-entity-id"))
                .andExpect(jsonPath("$.data.resultPayload.map.objectiveid").value("safe-objective-id"))
                .andExpect(jsonPath("$.data.resultPayload.pojo.safeLabel").value("visible"))
                .andExpect(jsonPath("$.data.lastError").value("ESIGN_PROVIDER_UNAVAILABLE"))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("nested-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("provider-file-url-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("provider-upload-url-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("storage-url-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("presigned-url-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("snake-url-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("provider-uri-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("provider-token-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("sign-url-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("storage-path-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("object-token-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("presigned-path-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("signing-url-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("signed-url-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("customer-sign-url-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("archive-storage-key-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("external-provider-id-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("lower-provider-upload-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("lower-storage-url-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("lower-presigned-url-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("lower-external-provider-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("lower-customer-sign-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("lower-file-upload-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("lower-external-download-secret"))));
    }

    @Test
    void createsAsyncJobWithinCurrentTenant() throws Exception {
        SubmitAsyncJobCommand command = new SubmitAsyncJobCommand(1L, 1L, "cloud_function_job", "document", "doc-1", Map.of("documentId", "doc-1"), 3, "cloud_function:document:doc-1", AsyncJobTriggerMode.THREAD, 5, Duration.ofSeconds(120));
        AsyncJobRequester requester = new AsyncJobRequester(PrincipalType.SYS_USER, 1001L);
        when(asyncJobService.submit(eq(command), eq(requester), any(SecurityContext.class))).thenReturn(submittedAsyncJob());

        mockMvc.perform(post("/api/v1/async-jobs")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "jobType": "cloud_function_job",
                                  "bizType": "document",
                                  "bizId": "doc-1",
                                  "payload": {
                                    "documentId": "doc-1"
                                  },
                                  "maxAttempts": 3,
                                  "idempotencyKey": "cloud_function:document:doc-1",
                                  "triggerMode": "THREAD",
                                  "priority": 5,
                                  "timeoutSeconds": 120,
                                  "requestedById": 999999
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.tenantId").value("1"))
                .andExpect(jsonPath("$.data.jobId").value("9101"))
                .andExpect(jsonPath("$.data.jobType").value("cloud_function_job"))
                .andExpect(jsonPath("$.data.bizType").value("document"))
                .andExpect(jsonPath("$.data.bizId").value("doc-1"))
                .andExpect(jsonPath("$.data.payload.documentId").value("doc-1"))
                .andExpect(jsonPath("$.data.maxAttempts").value(3))
                .andExpect(jsonPath("$.data.idempotencyKey").value("cloud_function:document:doc-1"))
                .andExpect(jsonPath("$.data.triggerMode").value("THREAD"))
                .andExpect(jsonPath("$.data.priority").value(5));

        ArgumentCaptor<SecurityContext> trusted = ArgumentCaptor.forClass(SecurityContext.class);
        verify(asyncJobService).submit(eq(command), eq(requester), trusted.capture());
        org.assertj.core.api.Assertions.assertThat(trusted.getValue().appId()).isEqualTo(1L);
        org.assertj.core.api.Assertions.assertThat(trusted.getValue().tenantId()).isEqualTo(1L);
        org.assertj.core.api.Assertions.assertThat(trusted.getValue().actor().actorType()).isEqualTo(PrincipalType.SYS_USER);
        org.assertj.core.api.Assertions.assertThat(trusted.getValue().actor().actorId()).isEqualTo(1001L);
    }

    @Test
    void createAsyncJobRequiresCreatePermission() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        when(asyncJobService.submit(any())).thenReturn(submittedAsyncJob());

        mockMvc.perform(post("/api/v1/async-jobs")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "jobType": "cloud_function_job",
                                  "bizType": "document",
                                  "bizId": "doc-1",
                                  "payload": {
                                    "documentId": "doc-1"
                                  },
                                  "maxAttempts": 3
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));
    }

    @Test
    void getsAsyncJobByIdWithinCurrentTenant() throws Exception {
        when(asyncJobRepository.findById(1L, 1L, 9001L))
                .thenReturn(Optional.of(asyncJob(
                        9001L,
                        45,
                        "generating pdf",
                        Map.of("fileId", "file-1")
                )));

        mockMvc.perform(get("/api/v1/async-jobs/9001")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.code").value("SUCCESS"))
                .andExpect(jsonPath("$.data.jobId").value("9001"))
                .andExpect(jsonPath("$.data.tenantId").value("1"))
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.progressPercent").value(45))
                .andExpect(jsonPath("$.data.retryAttempts").value(0))
                .andExpect(jsonPath("$.data.progressDescription").value("generating pdf"))
                .andExpect(jsonPath("$.data.resultPayload.fileId").value("file-1"))
                .andExpect(content().string(containsString("\"jobId\":\"9001\"")))
                .andExpect(content().string(containsString("\"tenantId\":\"1\"")));
    }

    @Test
    void listsAsyncJobsUsingTokenTenantFiltersAndStringLongValues() throws Exception {
        AsyncJobPageQuery query = new AsyncJobPageQuery(
                1L,
                1L,
                Set.of(),
                "data_exchange_import",
                "data_exchange_template_version",
                "3001",
                AsyncJobStatus.FAILED,
                PrincipalType.SYS_USER,
                7001L,
                Instant.parse("2026-07-01T00:00:00Z"),
                Instant.parse("2026-07-15T00:00:00Z"),
                2,
                25
        );
        when(controlService.pageVisibleSummaries(query)).thenReturn(AsyncJobSummary.Page.from(new AsyncJobPage(
                List.of(asyncJob(9001L, 45, "failed", Map.of())),
                26,
                2,
                25
        )));

        mockMvc.perform(get("/api/v1/async-jobs")
                        .header("Authorization", "Bearer " + token())
                        .param("tenantId", "999")
                        .param("jobType", "data_exchange_import")
                        .param("bizType", "data_exchange_template_version")
                        .param("bizId", "3001")
                        .param("status", "FAILED")
                        .param("requestedByType", "SYS_USER")
                        .param("requestedById", "7001")
                        .param("createdFrom", "2026-07-01T00:00:00Z")
                        .param("createdTo", "2026-07-15T00:00:00Z")
                        .param("pageNo", "2")
                        .param("pageSize", "25"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.items[0].tenantId").value("1"))
                .andExpect(jsonPath("$.data.items[0].jobId").value("9001"))
                .andExpect(jsonPath("$.data.items[0].versionNo").value("0"))
                .andExpect(jsonPath("$.data.total").value("26"))
                .andExpect(jsonPath("$.data.pageNo").value(2))
                .andExpect(jsonPath("$.data.pageSize").value(25))
                .andExpect(jsonPath("$.data.totalPages").value("2"))
                .andExpect(jsonPath("$.data.hasNext").value(false));

        verify(controlService).pageVisibleSummaries(query);
        verify(authorizationPort).authorize(any(), argThat(request ->
                request.permissionCode().equals("async-task:job:read")));
    }

    @Test
    void listOffersOnlyAuthorizedOrdinaryAppActionsAndOmitsDetailPayloads() throws Exception {
        var platform = AsyncJob.create(new SubmitAsyncJobCommand(1L, null, "platform-job", "scheduled_task",
                "101", Map.of(), 3, null, AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofMinutes(10), null, false,
                io.saasforge.security.ExecutionScope.PLATFORM), 9004L, AsyncJobRequester.system(),
                "platform-test", fixedClock().instant());
        var jobs = List.of(asyncJobInStatus(9001L, AsyncJobStatus.FAILED),
                asyncJobInStatus(9002L, AsyncJobStatus.RUNNING),
                asyncJobOfType(9003L, "scheduled-http-callback", Map.of()), platform,
                asyncJobInStatus(9005L, AsyncJobStatus.CANCELLED));
        when(controlService.pageVisibleSummaries(any())).thenReturn(
                AsyncJobSummary.Page.from(new AsyncJobPage(jobs, jobs.size(), 1, 20)));
        mockMvc.perform(get("/api/v1/async-jobs").header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].canRetry").value(true))
                .andExpect(jsonPath("$.data.items[0].canCancel").value(false))
                .andExpect(jsonPath("$.data.items[1].canCancel").value(true))
                .andExpect(jsonPath("$.data.items[2].canCancel").value(false))
                .andExpect(jsonPath("$.data.items[2].readOnlyReason").value("DEDICATED"))
                .andExpect(jsonPath("$.data.items[3].canCancel").value(false))
                .andExpect(jsonPath("$.data.items[3].readOnlyReason").value("PLATFORM"))
                .andExpect(jsonPath("$.data.items[4].canRetry").value(false))
                .andExpect(jsonPath("$.data.items[4].readOnlyReason").value("FINISHED"))
                .andExpect(jsonPath("$.data.items[0].payload").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].steps").doesNotExist());
        mockMvc.perform(get("/api/v1/async-jobs").header("Authorization", "Bearer " +
                        token(securityContext(Set.of("async-task:job:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].readOnlyReason").value("PERMISSION"))
                .andExpect(jsonPath("$.data.items[0].canRetry").value(false))
                .andExpect(jsonPath("$.data.items[1].canCancel").value(false));
        mockMvc.perform(get("/api/v1/async-jobs").header("Authorization", "Bearer " +
                        token(securityContext(Set.of("async-task:job:read", "async-task:job:cancel")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].canRetry").value(false))
                .andExpect(jsonPath("$.data.items[1].canCancel").value(true));
    }

    @Test
    void listChecksNotificationOwnershipOnceAndNeverOffersActionsOnBoundHttpJobs() throws Exception {
        var jobs = List.of(41L, 42L).stream().map(id -> AsyncJob.create(new SubmitAsyncJobCommand(
                1L, 1L, "notification.send-delivery", "message_delivery", id.toString(),
                Map.of("deliveryId", id.toString()), 3, "notification:delivery:" + id, AsyncJobTriggerMode.THREAD,
                0, Duration.ofMinutes(5), null, false), id + 9000L, AsyncJobRequester.system(),
                "test", fixedClock().instant())).toList();
        when(controlService.pageVisibleSummaries(any())).thenReturn(
                AsyncJobSummary.Page.from(new AsyncJobPage(jobs, jobs.size(), 1, 20)));
        when(notificationHttpRepository.findJobBindings(eq(1L), eq(1L), any())).thenReturn(
                List.of(new io.saasforge.notification.port.NotificationHttpRepository.JobBinding(41L, 9041L)));
        mockMvc.perform(get("/api/v1/async-jobs").header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].canCancel").value(false))
                .andExpect(jsonPath("$.data.items[1].canCancel").value(true));
        verify(notificationHttpRepository).findJobBindings(eq(1L), eq(1L),
                argThat(ids -> ids.size() == 2 && ids.containsAll(List.of(41L, 42L))));
    }

    @Test
    void listsProtectedContractJobsUsingSafeDisplayProjection() throws Exception {
        AsyncJobPageQuery query = new AsyncJobPageQuery(
                1L,
                1L,
                Set.of(),
                "contract_template_preview",
                null,
                null,
                AsyncJobStatus.FAILED,
                null,
                null,
                null,
                null,
                1,
                20
        );
        when(controlService.pageVisibleSummaries(query)).thenReturn(AsyncJobSummary.Page.from(new AsyncJobPage(
                List.of(contractTemplatePreviewJobWithRuntimePayload(9001L)),
                1,
                1,
                20
        )));

        mockMvc.perform(get("/api/v1/async-jobs")
                        .header("Authorization", "Bearer " + token())
                        .param("jobType", "contract_template_preview")
                        .param("status", "FAILED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].jobType").value("contract_template_preview"))
                .andExpect(jsonPath("$.data.items[0].payload").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].resultPayload").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].steps").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].idempotencyKey").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].canRetry").value(false))
                .andExpect(jsonPath("$.data.items[0].canCancel").value(false))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Acme Limited"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("provider-file-1"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("private/provider.pdf"))));

        verify(controlService).pageVisibleSummaries(query);
    }

    @Test
    void specifiedProtectedTypePageUsesRepositoryPagingForDisplay() throws Exception {
        AsyncJobPageQuery query = new AsyncJobPageQuery(
                1L,
                1L,
                Set.of(),
                "contract_generate",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                1,
                20
        );
        when(controlService.pageVisibleSummaries(query)).thenReturn(AsyncJobSummary.Page.from(new AsyncJobPage(List.of(), 0, 1, 20)));

        mockMvc.perform(get("/api/v1/async-jobs")
                        .header("Authorization", "Bearer " + token())
                        .param("jobType", "contract_generate"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value("0"));

        verify(controlService).pageVisibleSummaries(query);
    }

    @Test
    void retriesAsyncJobWithinTokenTenantUsingRetryPermission() throws Exception {
        when(controlService.retry(1L, 1L, 9001L))
                .thenReturn(asyncJob(9001L, 0, "retry scheduled", Map.of()));

        mockMvc.perform(post("/api/v1/async-jobs/9001/retry")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value("1"))
                .andExpect(jsonPath("$.data.jobId").value("9001"));

        verify(controlService).retry(1L, 1L, 9001L);
        verify(authorizationPort).authorize(any(), argThat(request ->
                request.permissionCode().equals("async-task:job:retry")));
    }

    @Test
    void runningCancellationIsVisibleOnTheReceiptAndTheNextRead() throws Exception {
        AsyncJob running = asyncJobInStatus(9001L, AsyncJobStatus.RUNNING);
        running.requestCancellation(fixedClock().instant());
        when(asyncJobRepository.findById(1L, 1L, 9001L)).thenReturn(Optional.of(running));
        when(controlService.cancel(1L, 1L, 9001L)).thenReturn(running);
        for (var request : List.of(post("/api/v1/async-jobs/9001/cancel"), get("/api/v1/async-jobs/9001"))) {
            mockMvc.perform(request.header("Authorization", "Bearer " + token()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("RUNNING"))
                    .andExpect(jsonPath("$.data.cancellationRequestedAt").value("2026-07-07 08:00:00"));
        }
    }

    @Test
    void cancelsAsyncJobWithinTokenTenantUsingCancelPermission() throws Exception {
        when(controlService.cancel(1L, 1L, 9001L))
                .thenReturn(asyncJob(9001L, 45, "cancelled", Map.of()));

        mockMvc.perform(post("/api/v1/async-jobs/9001/cancel")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value("1"))
                .andExpect(jsonPath("$.data.jobId").value("9001"));

        verify(controlService).cancel(1L, 1L, 9001L);
        verify(authorizationPort).authorize(any(), argThat(request ->
                request.permissionCode().equals("async-task:job:cancel")));
    }

    @Test
    void retryReturnsConflictWhenJobStateDoesNotAllowRetry() throws Exception {
        AsyncJobControlService realControlService = new AsyncJobControlService(
                asyncJobRepository,
                fixedClock(),
                new io.saasforge.asynctask.adapter.trigger.ThreadPoolAsyncJobTrigger(
                        org.mockito.Mockito.mock(io.saasforge.asynctask.core.AsyncJobWorker.class), Runnable::run)
        );
        when(asyncJobRepository.findById(1L, 9001L))
                .thenReturn(Optional.of(asyncJobInStatus(9001L, AsyncJobStatus.PENDING)));
        when(controlService.retry(1L, 1L, 9001L))
                .thenAnswer(invocation -> realControlService.retry(1L, 1L, 9001L));

        mockMvc.perform(post("/api/v1/async-jobs/9001/retry")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("ASYNC_JOB_RETRY_CONFLICT"));
    }

    @Test
    void cancelReturnsConflictWhenJobStateDoesNotAllowCancellation() throws Exception {
        AsyncJobControlService realControlService = new AsyncJobControlService(
                asyncJobRepository,
                fixedClock(),
                new io.saasforge.asynctask.adapter.trigger.ThreadPoolAsyncJobTrigger(
                        org.mockito.Mockito.mock(io.saasforge.asynctask.core.AsyncJobWorker.class), Runnable::run)
        );
        when(asyncJobRepository.findById(1L, 1L, 9001L))
                .thenReturn(Optional.of(asyncJobInStatus(9001L, AsyncJobStatus.SUCCEEDED)));
        when(controlService.cancel(1L, 1L, 9001L))
                .thenAnswer(invocation -> realControlService.cancel(1L, 1L, 9001L));

        mockMvc.perform(post("/api/v1/async-jobs/9001/cancel")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("ASYNC_JOB_CANCEL_CONFLICT"));
    }

    @Test
    void listRejectsPageSizeAboveOneHundred() throws Exception {
        mockMvc.perform(get("/api/v1/async-jobs")
                        .header("Authorization", "Bearer " + token())
                        .param("pageSize", "101"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
    }

    @Test
    void updatesAsyncJobProgressWithinCurrentTenant() throws Exception {
        when(progressService.updateProgress(1L, 1L, 9001L, 70, "uploading archive"))
                .thenReturn(asyncJob(9001L, 70, "uploading archive", Map.of()));

        mockMvc.perform(patch("/api/v1/async-jobs/9001/progress")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "progressPercent": 70,
                                  "progressDescription": "uploading archive"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.jobId").value("9001"))
                .andExpect(jsonPath("$.data.progressPercent").value(70))
                .andExpect(jsonPath("$.data.progressDescription").value("uploading archive"));

        verify(progressService).updateProgress(1L, 1L, 9001L, 70, "uploading archive");
    }

    @Test
    void allowedApiKeyStillUsesOrdinaryProgressService() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeySecurityContext());
        when(progressService.updateProgress(1L, 1L, 9001L, 70, "uploading archive"))
                .thenReturn(asyncJob(9001L, 70, "uploading archive", Map.of()));

        mockMvc.perform(patch("/api/v1/async-jobs/9001/progress")
                        .header("Authorization", "ApiKey ordinary-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"progressPercent":70,"progressDescription":"uploading archive"}
                                """))
                .andExpect(status().isOk());

        verify(progressService).updateProgress(1L, 1L, 9001L, 70, "uploading archive");
        verify(writebackUseCase, never()).updateProgress(any(), any(Integer.class), any());
    }

    @Test
    void scopedResultWritebackUsesHandlerPathWithoutCreatingUserContext() throws Exception {
        AsyncJobWritebackContext context = scopedContext(Set.of(AsyncJobWritebackOperation.RESULT));
        when(writebackTokenService.supports("scoped-token")).thenReturn(true);
        when(writebackTokenService.verify(eq("scoped-token"), any())).thenReturn(context);
        var commands = recordAuthenticatedResultCommands();

        mockMvc.perform(put("/api/v1/async-jobs/9001/result")
                        .header("Authorization", "Bearer scoped-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"resultPayload":{"z":1,"nested":{"b":2,"a":1},"array":[{"b":2,"a":1},3]}}
                                """))
                .andExpect(status().isOk());

        org.assertj.core.api.Assertions.assertThat(commands).singleElement().satisfies(command -> {
            org.assertj.core.api.Assertions.assertThat(command.context()).isEqualTo(context);
            org.assertj.core.api.Assertions.assertThat(command.writebackDigest())
                    .isEqualTo("sha256:ed1ac7af1801ec7c89d529422d7fbe5708498f204604afa4d3b8afc19d5a1247");
        });
        verify(progressService, never()).updateResultPayload(any(), any(), any(), any());
        org.assertj.core.api.Assertions.assertThat(io.saasforge.security.SecurityContextHolder.getContext()).isEmpty();
        org.assertj.core.api.Assertions.assertThat(AsyncJobWritebackContextHolder.getContext()).isEmpty();
    }


    @ParameterizedTest
    @ValueSource(strings = {"credential-oauth-operation", "workflow-http"})
    void privateNativeJobsCannotUseTheGenericWritebackPathEvenWithAScopedToken(String jobType) throws Exception {
        var context=scopedContext(Set.of(AsyncJobWritebackOperation.RESULT));
        when(writebackTokenService.supports("scoped-token")).thenReturn(true);
        when(writebackTokenService.verify(eq("scoped-token"),any())).thenReturn(context);
        when(asyncJobRepository.findById(1L,1L,9001L)).thenReturn(Optional.of(asyncJobOfType(9001L,jobType,Map.of())));
        mockMvc.perform(put("/api/v1/async-jobs/9001/result").header("Authorization","Bearer scoped-token")
                .contentType(MediaType.APPLICATION_JSON).content("{\"resultPayload\":{}}")).andExpect(status().isForbidden());
        verify(writebackUseCase, never()).writeAuthenticatedResult(anyString(), anyLong(), any());
    }

    @Test
    void scopedResultCanonicalDigestPreservesNullNumbersUnicodeAndArrayOrder() throws Exception {
        AsyncJobWritebackContext context = scopedContext(Set.of(AsyncJobWritebackOperation.RESULT));
        when(writebackTokenService.supports("scoped-token")).thenReturn(true);
        when(writebackTokenService.verify(eq("scoped-token"), any())).thenReturn(context);
        var commands = recordAuthenticatedResultCommands();

        String first = """
                {"resultPayload":{"z":null,"nested":{"b":null,"a":"香"},
                "long":9223372036854775807,"decimal":12.340,"array":[1,2]}}
                """;
        String equivalent = """
                {"resultPayload":{"array":[1,2],"decimal":12.34,"long":9223372036854775807,
                "nested":{"a":"\\u9999","b":null},"z":null}}
                """;
        String reorderedArray = equivalent.replace("[1,2]", "[2,1]");

        for (String body : List.of(first, equivalent, reorderedArray)) {
            mockMvc.perform(put("/api/v1/async-jobs/9001/result")
                            .header("Authorization", "Bearer scoped-token")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk());
        }

        org.assertj.core.api.Assertions.assertThat(commands).hasSize(3);
        org.assertj.core.api.Assertions.assertThat(commands.getFirst().rawResultPayload())
                .containsEntry("z", null)
                .containsEntry("long", Long.MAX_VALUE);
        org.assertj.core.api.Assertions.assertThat(
                commands.getFirst().rawResultPayload().get("decimal").toString()
        ).isEqualTo("12.34");
        org.assertj.core.api.Assertions.assertThat(commands.get(0).writebackDigest())
                .isEqualTo(commands.get(1).writebackDigest())
                .isNotEqualTo(commands.get(2).writebackDigest());
    }

    private List<AsyncJobWritebackCommand> recordAuthenticatedResultCommands() {
        var commands = new ArrayList<AsyncJobWritebackCommand>();
        var clock = Clock.systemUTC();
        var transition = new AsyncJobResultTransitionService(clock, Duration.ofMinutes(1), AsyncHookDispatcher.noop());
        var processor = new AsyncJobResultWritebackProcessor(asyncJobRepository, List.of(), transition, () -> writebackTokenService, objectMapper, clock);
        when(writebackUseCase.writeAuthenticatedResult(anyString(), anyLong(), any())).thenAnswer(call -> {
            commands.add(processor.authenticateResult(call.getArgument(0), call.getArgument(1), call.getArgument(2)).command());
            return asyncJob(9001L, 100, "finished", Map.of());
        });
        return commands;
    }

    @Test
    void scopedProgressUsesWritebackUseCaseAndTokenTenant() throws Exception {
        AsyncJobWritebackContext context = scopedContext(Set.of(AsyncJobWritebackOperation.PROGRESS));
        when(writebackTokenService.supports("scoped-token")).thenReturn(true);
        when(writebackTokenService.verify(eq("scoped-token"), any())).thenReturn(context);
        when(writebackUseCase.updateProgress(context, 70, "uploading archive"))
                .thenReturn(asyncJob(9001L, 70, "uploading archive", Map.of()));

        mockMvc.perform(patch("/api/v1/async-jobs/9001/progress")
                        .header("Authorization", "Bearer scoped-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"progressPercent":70,"progressDescription":"uploading archive"}
                                """))
                .andExpect(status().isOk());

        verify(writebackUseCase).updateProgress(context, 70, "uploading archive");
        verify(progressService, never()).updateProgress(any(), any(), any(), any(Integer.class), any());
    }

    @Test
    void scopedWritebackRequiresExactSourceAppBeforeDownstreamAndReturnsOnlySafeStatus() throws Exception {
        AsyncJobWritebackContext wrongApp = new AsyncJobWritebackContext(
                1L, 2L, 9001L, 1, "invocation-1", Set.of(AsyncJobWritebackOperation.PROGRESS),
                Instant.now().minusSeconds(60), Instant.now().plusSeconds(600), "key-1"
        );
        when(writebackTokenService.supports("scoped-token")).thenReturn(true);
        when(writebackTokenService.verify(eq("scoped-token"), any())).thenReturn(wrongApp);
        when(asyncJobRepository.findById(1L, 2L, 9001L)).thenReturn(Optional.empty());

        mockMvc.perform(patch("/api/v1/async-jobs/9001/progress")
                        .header("Authorization", "Bearer scoped-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"progressPercent\":70,\"progressDescription\":\"uploading\"}"))
                .andExpect(status().isForbidden());

        verify(writebackUseCase, never()).updateProgress(any(), any(Integer.class), any());
    }

    @Test
    void scopedWritebackResponseDoesNotExposePayloadResultOrStepPayload() throws Exception {
        AsyncJobWritebackContext context = scopedContext(Set.of(AsyncJobWritebackOperation.PROGRESS));
        when(writebackTokenService.supports("scoped-token")).thenReturn(true);
        when(writebackTokenService.verify(eq("scoped-token"), any())).thenReturn(context);
        when(writebackUseCase.updateProgress(context, 70, "uploading"))
                .thenReturn(asyncJobOfType(9001L, "contract_template_preview", Map.of(
                        "providerFileId", "result-secret")));

        mockMvc.perform(patch("/api/v1/async-jobs/9001/progress")
                        .header("Authorization", "Bearer scoped-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"progressPercent\":70,\"progressDescription\":\"uploading\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.*", org.hamcrest.Matchers.hasSize(4)))
                .andExpect(jsonPath("$.data.jobId").value("9001"))
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.progressPercent").value(45))
                .andExpect(jsonPath("$.data.progressDescription").value("working"))
                .andExpect(jsonPath("$.data.jobType").doesNotExist())
                .andExpect(jsonPath("$.data.steps").doesNotExist())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("secret"))));
    }

    @Test
    void scopedContractPreviewWritebackDoesNotExposeRuntimePayloadResultOrProviderSteps() throws Exception {
        AsyncJobWritebackContext context = scopedContext(Set.of(AsyncJobWritebackOperation.PROGRESS));
        when(writebackTokenService.supports("scoped-token")).thenReturn(true);
        when(writebackTokenService.verify(eq("scoped-token"), any())).thenReturn(context);
        when(writebackUseCase.updateProgress(context, 70, "uploading"))
                .thenReturn(contractTemplatePreviewJobWithRuntimePayload(9001L));

        mockMvc.perform(patch("/api/v1/async-jobs/9001/progress")
                        .header("Authorization", "Bearer scoped-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"progressPercent\":70,\"progressDescription\":\"uploading\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.*", org.hamcrest.Matchers.hasSize(4)))
                .andExpect(jsonPath("$.data.jobId").value("9001"))
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.payload").doesNotExist())
                .andExpect(jsonPath("$.data.resultPayload").doesNotExist())
                .andExpect(jsonPath("$.data.steps").doesNotExist())
                .andExpect(jsonPath("$.data.lastError").doesNotExist())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Acme Limited"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("customerSignature"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("provider-file-1"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("conversion-ref-1"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("private/provider.pdf"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("provider.example"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("raw provider error"))));
    }

    @Test
    void scopedStepResultUsesWritebackUseCase() throws Exception {
        AsyncJobWritebackContext context = scopedContext(Set.of(AsyncJobWritebackOperation.STEP_RESULT));
        when(writebackTokenService.supports("scoped-token")).thenReturn(true);
        when(writebackTokenService.verify(eq("scoped-token"), any())).thenReturn(context);
        when(writebackUseCase.updateStepResult(
                context, "runtime-1-finished", AsyncJobStepStatus.SUCCEEDED, Map.of("safe", true), null
        )).thenReturn(asyncJobWithSteps(
                9001L, List.of(AsyncJobStep.succeeded("runtime-1-finished", Map.of("safe", true)))
        ));

        mockMvc.perform(put("/api/v1/async-jobs/9001/steps/runtime-1-finished/result")
                        .header("Authorization", "Bearer scoped-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status":"SUCCEEDED","resultPayload":{"safe":true},"errorMessage":null}
                                """))
                .andExpect(status().isOk());

        verify(writebackUseCase).updateStepResult(
                context, "runtime-1-finished", AsyncJobStepStatus.SUCCEEDED, Map.of("safe", true), null
        );
        verify(progressService, never()).updateStepResult(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void invalidScopedTokenReturnsUnauthorized() throws Exception {
        when(writebackTokenService.supports("scoped-token")).thenReturn(true);
        when(writebackTokenService.verify(eq("scoped-token"), any()))
                .thenThrow(new IllegalArgumentException("invalid token"));

        mockMvc.perform(patch("/api/v1/async-jobs/9001/progress")
                        .header("Authorization", "Bearer scoped-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"progressPercent\":1,\"progressDescription\":\"started\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void scopedTokenCannotQueryOrCreateJobs() throws Exception {
        when(writebackTokenService.supports("scoped-token")).thenReturn(true);

        mockMvc.perform(get("/api/v1/async-jobs/9001")
                        .header("Authorization", "Bearer scoped-token"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/async-jobs")
                        .header("Authorization", "Bearer scoped-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void scopedTokenRejectsOperationAndJobMismatch() throws Exception {
        when(writebackTokenService.supports("scoped-token")).thenReturn(true);
        when(writebackTokenService.verify(eq("scoped-token"), any()))
                .thenReturn(scopedContext(Set.of(AsyncJobWritebackOperation.PROGRESS)));

        mockMvc.perform(put("/api/v1/async-jobs/9001/result")
                        .header("Authorization", "Bearer scoped-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resultPayload\":{}}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/v1/async-jobs/9002/progress")
                        .header("Authorization", "Bearer scoped-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"progressPercent\":1,\"progressDescription\":\"started\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void scopedTokenTenantMismatchReturnsForbidden() throws Exception {
        AsyncJobWritebackContext context = new AsyncJobWritebackContext(
                2L, 1L, 9001L, 1, "invocation-1", Set.of(AsyncJobWritebackOperation.PROGRESS),
                Instant.now().minusSeconds(60), Instant.now().plusSeconds(600), "key-1"
        );
        when(writebackTokenService.supports("scoped-token")).thenReturn(true);
        when(writebackTokenService.verify(eq("scoped-token"), any())).thenReturn(context);
        when(writebackUseCase.updateProgress(context, 1, "started"))
                .thenThrow(new AsyncJobWritebackException(AsyncJobWritebackFailure.FORBIDDEN, "tenant mismatch"));

        mockMvc.perform(patch("/api/v1/async-jobs/9001/progress")
                        .header("Authorization", "Bearer scoped-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"progressPercent\":1,\"progressDescription\":\"started\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void scopedWritebackFailuresUseDedicatedHttpStatuses() throws Exception {
        when(writebackTokenService.supports("scoped-token")).thenReturn(true);
        when(writebackTokenService.verify(eq("scoped-token"), any()))
                .thenReturn(scopedContext(Set.of(AsyncJobWritebackOperation.RESULT)));
        when(writebackUseCase.writeAuthenticatedResult(anyString(), anyLong(), any()))
                .thenThrow(new AsyncJobWritebackException(AsyncJobWritebackFailure.DIGEST_CONFLICT, "conflict"))
                .thenThrow(new AsyncJobWritebackException(AsyncJobWritebackFailure.GONE, "gone"))
                .thenThrow(new AsyncJobWritebackException(AsyncJobWritebackFailure.CALLBACK_NOT_READY, "early"))
                .thenThrow(new AsyncJobWritebackException(AsyncJobWritebackFailure.HANDLER_NOT_FOUND, "missing"));

        var request = put("/api/v1/async-jobs/9001/result")
                .header("Authorization", "Bearer scoped-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"resultPayload\":{}}");
        mockMvc.perform(request).andExpect(status().isConflict());
        mockMvc.perform(request).andExpect(status().isGone());
        mockMvc.perform(request).andExpect(status().is(425));
        mockMvc.perform(request).andExpect(status().isInternalServerError());
    }

    @Test
    void updatesAsyncJobResultPayloadWithinCurrentTenant() throws Exception {
        when(progressService.updateResultPayload(eq(1L), eq(1L), eq(9001L), eq(Map.of("fileId", "file-2"))))
                .thenReturn(asyncJob(9001L, 100, "finished", Map.of("fileId", "file-2")));

        mockMvc.perform(put("/api/v1/async-jobs/9001/result")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "resultPayload": {
                                    "fileId": "file-2"
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.jobId").value("9001"))
                .andExpect(jsonPath("$.data.resultPayload.fileId").value("file-2"));

        verify(progressService).updateResultPayload(1L, 1L, 9001L, Map.of("fileId", "file-2"));
    }

    @Test
    void updatesAsyncJobStepResultWithinCurrentTenant() throws Exception {
        when(progressService.updateStepResult(eq(1L), eq(1L), eq(9001L), eq("invoke-cloud-function"), eq(AsyncJobStepStatus.SUCCEEDED), eq(Map.of("externalTaskId", "cf-task-1")), isNull())).thenReturn(asyncJobWithSteps(
                9001L,
                List.of(AsyncJobStep.succeeded("invoke-cloud-function", Map.of("externalTaskId", "cf-task-1")))
        ));

        mockMvc.perform(put("/api/v1/async-jobs/9001/steps/invoke-cloud-function/result")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "status": "SUCCEEDED",
                                  "resultPayload": {
                                    "externalTaskId": "cf-task-1"
                                  },
                                  "errorMessage": null
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.jobId").value("9001"))
                .andExpect(jsonPath("$.data.steps[0].stepName").value("invoke-cloud-function"))
                .andExpect(jsonPath("$.data.steps[0].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.steps[0].resultPayload.externalTaskId").value("cf-task-1"));

        verify(progressService).updateStepResult(1L, 1L, 9001L, "invoke-cloud-function", AsyncJobStepStatus.SUCCEEDED, Map.of("externalTaskId", "cf-task-1"), null);
    }

    @Test
    void updateAsyncJobStepResultRequiresStepResultPermission() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        when(progressService.updateStepResult(eq(1L), eq(1L), eq(9001L), eq("invoke-cloud-function"), eq(AsyncJobStepStatus.SUCCEEDED), eq(Map.of("externalTaskId", "cf-task-1")), isNull())).thenReturn(asyncJobWithSteps(
                9001L,
                List.of(AsyncJobStep.succeeded("invoke-cloud-function", Map.of("externalTaskId", "cf-task-1")))
        ));

        mockMvc.perform(put("/api/v1/async-jobs/9001/steps/invoke-cloud-function/result")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "status": "SUCCEEDED",
                                  "resultPayload": {
                                    "externalTaskId": "cf-task-1"
                                  },
                                  "errorMessage": null
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));
    }

    @Test
    void getAsyncJobReturnsNotFoundWhenCurrentTenantCannotSeeIt() throws Exception {
        when(asyncJobRepository.findById(1L, 1L, 9999L)).thenReturn(Optional.empty());

        mockMvc.perform(get("/api/v1/async-jobs/9999")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void updateAsyncJobProgressReturnsNotFoundWhenCurrentTenantCannotSeeIt() throws Exception {
        when(progressService.updateProgress(1L, 1L, 9999L, 10, "starting"))
                .thenThrow(new AsyncJobNotFoundException(9999L));

        mockMvc.perform(patch("/api/v1/async-jobs/9999/progress")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "progressPercent": 10,
                                  "progressDescription": "starting"
                                }
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void updateAsyncJobResultPayloadReturnsNotFoundWhenCurrentTenantCannotSeeIt() throws Exception {
        when(progressService.updateResultPayload(eq(1L), eq(1L), eq(9999L), eq(Map.of("fileId", "file-1"))))
                .thenThrow(new AsyncJobNotFoundException(9999L));

        mockMvc.perform(put("/api/v1/async-jobs/9999/result")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "resultPayload": {
                                    "fileId": "file-1"
                                  }
                                }
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    private String token() {
        return token(securityContext());
    }

    private AsyncJob asyncJob(
            Long jobId,
            int progressPercent,
            String progressDescription,
            Map<String, Object> resultPayload
    ) {
        Instant now = Instant.parse("2026-07-07T00:00:00Z");
        return AsyncJob.rehydrate(1L, 1L, jobId, AsyncJobRequester.system(), "pdf_generate", "document", "doc-1", Map.of("documentId", "doc-1"), 3, null, AsyncJobTriggerMode.THREAD, 0, null, "trace-1", now, List.of(), AsyncJobStatus.PENDING, 0, progressPercent, progressDescription, resultPayload, null, now, null, null, now, 0);
    }

    private AsyncJob asyncJobOfType(Long jobId, String jobType, Map<String, Object> resultPayload) {
        Instant now = Instant.parse("2026-07-07T00:00:00Z");
        return AsyncJob.rehydrate(
                1L, 1L, jobId, AsyncJobRequester.system(), jobType, "document", "doc-1",
                Map.of("providerUpload", Map.of("providerFileId", "payload-secret")), 3, null,
                AsyncJobTriggerMode.THREAD, 0, null, "trace-1", now,
                List.of(AsyncJobStep.succeeded("upload", Map.of(
                        "providerFileId", "step-secret", "storageKey", "private/object"))),
                AsyncJobStatus.PENDING, 0, 45, "working", resultPayload, "provider body secret",
                now, null, null, now, 0
        );
    }

    private AsyncJob contractTemplatePreviewJobWithRuntimePayload(Long jobId) {
        Instant now = Instant.parse("2026-07-07T00:00:00Z");
        return AsyncJob.rehydrate(
                1L, 1L, jobId, AsyncJobRequester.system(), "contract_template_preview",
                "CONTRACT_TEMPLATE_VERSION", "3201",
                Map.ofEntries(
                        Map.entry("templateId", "3101"),
                        Map.entry("versionId", "3201"),
                        Map.entry("versionNo", 0),
                        Map.entry("documentTemplateId", "4101"),
                        Map.entry("documentMappingId", "4201"),
                        Map.entry("sampleData", Map.of(
                                "customerName", "Acme Limited",
                                "nested", Map.of("providerReference", "provider-ref-1")
                        )),
                        Map.entry("signFields", List.of(Map.of(
                                "fieldKey", "customerSignature",
                                "positionType", "KEYWORD",
                                "keyword", "客户签署",
                                "keywordOccurrence", 1,
                                "providerFileId", "provider-file-in-sign-field"
                        ))),
                        Map.entry("inputHash", "c".repeat(64))
                ),
                3, "ctpa-" + "d".repeat(64), AsyncJobTriggerMode.THREAD, 0, null, "trace-1", now,
                List.of(AsyncJobStep.succeeded("esign-document-upload", Map.of(
                        "providerFileId", "provider-file-1",
                        "conversionReference", "conversion-ref-1",
                        "downloadUrl", "https://provider.example/download"
                ))),
                AsyncJobStatus.PENDING, 0, 45, "working",
                Map.ofEntries(
                        Map.entry("previewId", "ctpa-" + "e".repeat(64)),
                        Map.entry("fileCode", "preview-pdf-1"),
                        Map.entry("pdfChecksum", "a".repeat(64)),
                        Map.entry("pageCount", 1),
                        Map.entry("pages", List.of(Map.of("pageNo", 1, "width", "595", "height", "842"))),
                        Map.entry("keywordMatches", List.of(Map.of(
                                "fieldKey", "customerSignature",
                                "providerFileId", "provider-file-in-match"
                        ))),
                        Map.entry("resolvedFields", List.of(Map.of(
                                "fieldKey", "customerSignature",
                                "storageKey", "private/provider.pdf"
                        ))),
                        Map.entry("inputHash", "c".repeat(64))
                ),
                "raw provider error: provider-file-1", now, null, null, now, 0
        );
    }

    private AsyncJob ordinaryJobWithNestedPojo(Long jobId) {
        Instant now = Instant.parse("2026-07-07T00:00:00Z");
        return AsyncJob.rehydrate(
                1L, 1L, jobId, AsyncJobRequester.system(), "ordinary", "document", "doc-1",
                Map.of("documentId", "doc-1"), 3, null, AsyncJobTriggerMode.THREAD, 0, null,
                "trace-1", now, List.of(), AsyncJobStatus.FAILED, 1, 45, "working",
                Map.of(
                        "providerStatus", "READY",
                        "designUrl", "https://safe.example/design",
                        "customerSignUrl", "customer-sign-url-secret",
                        "archiveStorageKey", "archive-storage-key-secret",
                        "externalProviderFileId", "external-provider-id-secret",
                        "pojo", new NestedProviderPayload(
                                "nested-secret",
                                "provider-file-url-secret",
                                "provider-upload-url-secret",
                                "storage-url-secret",
                                "presigned-url-secret",
                                "provider-uri-secret",
                                "provider-token-secret",
                                "sign-url-secret",
                                "storage-path-secret",
                                "object-token-secret",
                                "presigned-path-secret",
                                "visible"
                        ),
                        "nested", List.of(Map.of("provider_file_url", "snake-url-secret")),
                        "array", new Object[] {Map.of("signingUrl", "signing-url-secret")},
                        "map", Map.ofEntries(
                                Map.entry("signedUrl", "signed-url-secret"),
                                Map.entry("provideruploadurl", "lower-provider-upload-secret"),
                                Map.entry("storageurl", "lower-storage-url-secret"),
                                Map.entry("presignedurl", "lower-presigned-url-secret"),
                                Map.entry("externalproviderfileid", "lower-external-provider-secret"),
                                Map.entry("customersignurl", "lower-customer-sign-secret"),
                                Map.entry("fileuploadurl", "lower-file-upload-secret"),
                                Map.entry("externaldownloadtoken", "lower-external-download-secret"),
                                Map.entry("designurl", "safe-lower-design-url"),
                                Map.entry("designationid", "safe-designation-id"),
                                Map.entry("signingEntityId", "safe-signing-entity-id"),
                                Map.entry("objectiveid", "safe-objective-id")
                        )
                ),
                "ESIGN_PROVIDER_UNAVAILABLE", now, now, now, now, 1
        );
    }

    private record NestedProviderPayload(
            String providerFileId,
            String providerFileUrl,
            String providerUploadURL,
            String storageUrl,
            String presignedUrl,
            String providerDocumentUri,
            String providerAccessToken,
            String signUrl,
            String storageObjectPath,
            String objectAccessToken,
            String presignedDownloadPath,
            String safeLabel
    ) {
    }

    private AsyncJob asyncJobInStatus(Long jobId, AsyncJobStatus status) {
        Instant now = fixedClock().instant();
        boolean started = status != AsyncJobStatus.PENDING;
        return AsyncJob.rehydrate(1L, 1L, jobId, AsyncJobRequester.system(), "pdf_generate", "document", "doc-1", Map.of("documentId", "doc-1"), 3, null, AsyncJobTriggerMode.THREAD, 0, null, "trace-1", now, List.of(), status, started ? 1 : 0, 0, "", Map.of(), null, now, started ? now : null, null, now, 0);
    }

    private Clock fixedClock() {
        return Clock.fixed(Instant.parse("2026-07-07T00:00:00Z"), ZoneOffset.UTC);
    }

    private AsyncJob asyncJobWithSteps(Long jobId, List<AsyncJobStep> steps) {
        Instant now = Instant.parse("2026-07-07T00:00:00Z");
        return AsyncJob.rehydrate(1L, 1L, jobId, AsyncJobRequester.system(), "cloud_function_job", "document", "doc-1", Map.of("documentId", "doc-1"), 3, null, AsyncJobTriggerMode.THREAD, 0, null, "trace-1", now, steps, AsyncJobStatus.PENDING, 0, 60, "invoking cloud function", Map.of(), null, now, null, null, now, 1);
    }

    private AsyncJob submittedAsyncJob() {
        Instant now = Instant.parse("2026-07-07T00:00:00Z");
        return AsyncJob.rehydrate(1L, 1L, 9101L, AsyncJobRequester.system(), "cloud_function_job", "document", "doc-1", Map.of("documentId", "doc-1"), 3, "cloud_function:document:doc-1", AsyncJobTriggerMode.THREAD, 5, now.plusSeconds(120), "trace-1", now, List.of(), AsyncJobStatus.PENDING, 0, 0, "", Map.of(), null, now, null, null, now, 0);
    }

    private SecurityContext securityContext() {
        return securityContext(Set.of("async-task:job:read", "async-task:job:retry", "async-task:job:cancel"));
    }

    private SecurityContext securityContext(Set<String> permissions) {
        return new SecurityContext(
                new TenantContext(1L, "platform", "PLATFORM", "平台租户", 1),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of("ADMIN"),
                permissions,
                List.of(new SecurityDataScope("async-task:job", DataScopeType.ALL, null)),
                2001L,
                Set.of(2001L),
                Set.of(3001L),
                "trace-1"
        );
    }

    private SecurityContext apiKeySecurityContext() {
        SecurityContext context = securityContext();
        return new SecurityContext(
                context.tenantContext(),
                        new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L), context.tenantIds(), context.actor(), context.roleCodes(),
                context.permissionCodes(), context.dataScopes(), context.primaryOrgId(), context.orgIds(),
                context.positionIds(), context.traceId(), io.saasforge.security.AuthenticationMethod.API_KEY
        );
    }

    private AsyncJobWritebackContext scopedContext(Set<AsyncJobWritebackOperation> operations) {
        return new AsyncJobWritebackContext(
                1L, 1L, 9001L, 1, "invocation-1", operations,
                Instant.now().minusSeconds(60), Instant.now().plusSeconds(600), "key-1"
        );
    }
}
