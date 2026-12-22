package io.saasforge.app.contract.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.contract.application.ContractApplicationService;
import io.saasforge.contract.application.ContractCreateResult;
import io.saasforge.contract.application.ContractException;
import io.saasforge.contract.application.ContractInstancePage;
import io.saasforge.contract.application.ContractInstanceView;
import io.saasforge.contract.application.ContractSigningApplicationService;
import io.saasforge.contract.application.command.CreateContractCommand;
import io.saasforge.contract.domain.ContractInstanceStatus;
import io.saasforge.esign.application.EsignApplicationService;
import io.saasforge.esign.application.EsignFlowView;
import io.saasforge.esign.domain.EsignFlowStatus;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignSignMode;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = ContractInstanceController.class,
        properties = {
                "saasforge.auth.token-secret=contract-instance-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class ContractInstanceWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private ContractApplicationService contractService;

    @MockitoBean
    private ContractSigningApplicationService signingService;

    @MockitoBean
    private EsignApplicationService esignService;

    @Test
    void createsContractFromTrustedContextAndBusinessReferencesOnly() throws Exception {
        when(contractService.createAndStartSigning(any())).thenReturn(new ContractCreateResult(
                5101L, "CT-5101", ContractInstanceStatus.PREPARING, 6101L
        ));

        mockMvc.perform(post("/api/v1/contracts/instances")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.contractInstanceId").value("5101"))
                .andExpect(jsonPath("$.data.jobId").value("6101"));

        ArgumentCaptor<CreateContractCommand> captor = ArgumentCaptor.forClass(CreateContractCommand.class);
        verify(contractService).createAndStartSigning(captor.capture());
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().context().appId()).isEqualTo(1L);
        assertThat(captor.getValue().signingEntityId()).isEqualTo(1101L);
        assertThat(captor.getValue().businessSigners()).singleElement().satisfies(signer -> {
            assertThat(signer.signerKey()).isEqualTo("customer_2001");
            assertThat(signer.refId()).isEqualTo("2001");
        });
    }

    @Test
    void listsAndGetsTenantScopedInstancesWithStringIds() throws Exception {
        when(contractService.page(any(), eq(null), eq(null), eq(null), eq(null), eq(1), eq(20)))
                .thenReturn(new ContractInstancePage(List.of(instance()), 1));
        when(contractService.get(any(), eq(5101L))).thenReturn(instance());
        when(esignService.findLatestFlow(any(), eq("CONTRACT_INSTANCE"), eq("5101")))
                .thenReturn(Optional.of(latestFlow()));

        mockMvc.perform(get("/api/v1/contracts/instances")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value("5101"))
                .andExpect(jsonPath("$.data.items[0].templateVersionId").value("3201"))
                .andExpect(jsonPath("$.data.items[0].tenantId").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].sourceAppId").doesNotExist());

        mockMvc.perform(get("/api/v1/contracts/instances/5101")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("5101"))
                .andExpect(jsonPath("$.data.versionNo").value("3"))
                .andExpect(jsonPath("$.data.latestSigningAttempt.status").value("SIGNING"))
                .andExpect(jsonPath("$.data.latestEsignFlow").doesNotExist())
                .andExpect(jsonPath("$.data.latestSigningAttempt.provider").doesNotExist())
                .andExpect(jsonPath("$.data.latestSigningAttempt.flowId").doesNotExist())
                .andExpect(jsonPath("$.data.latestSigningAttempt.flowNo").doesNotExist())
                .andExpect(jsonPath("$.data.latestSigningAttempt.failureReason").doesNotExist())
                .andExpect(jsonPath("$.data.latestSigningAttempt.lastError").doesNotExist());
    }

    @Test
    void getsSanitizedLatestSigningFailureReason() throws Exception {
        when(contractService.get(any(), eq(5101L))).thenReturn(instance());
        when(esignService.findLatestFlow(any(), eq("CONTRACT_INSTANCE"), eq("5101")))
                .thenReturn(Optional.of(failedLatestFlow()));

        mockMvc.perform(get("/api/v1/contracts/instances/5101")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.latestSigningAttempt.status").value("FAILED"))
                .andExpect(jsonPath("$.data.latestSigningAttempt.failureReason")
                        .value("eSign provider rejected request: code=200, message=invalid signer"))
                .andExpect(jsonPath("$.data.latestSigningAttempt.provider").doesNotExist())
                .andExpect(jsonPath("$.data.latestSigningAttempt.flowId").doesNotExist())
                .andExpect(jsonPath("$.data.latestSigningAttempt.flowNo").doesNotExist())
                .andExpect(jsonPath("$.data.latestSigningAttempt.lastError").doesNotExist());
    }

    @Test
    void passesContractNumberToTenantScopedServerSideSearch() throws Exception {
        when(contractService.page(any(), eq("CT-51"), eq(null), eq(null), eq(null), eq(1), eq(20)))
                .thenReturn(new ContractInstancePage(List.of(instance()), 1));

        mockMvc.perform(get("/api/v1/contracts/instances")
                        .header("Authorization", bearer())
                        .param("contractNo", "CT-51"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));

        verify(contractService).page(any(), eq("CT-51"), eq(null), eq(null), eq(null), eq(1), eq(20));
    }

    @Test
    void startCancelAndRetryRequireStringVersionAndMapConflictsTo409() throws Exception {
        when(signingService.startSigning(any(), eq(5101L), eq(3L))).thenReturn(instance());
        when(signingService.cancel(any(), eq(5101L), eq(3L))).thenReturn(instance());
        when(contractService.retryGeneration(any(), eq(5101L), eq(3L)))
                .thenThrow(ContractException.instanceConflict("contract instance version conflict"));

        String action = "{\"versionNo\":\"3\"}";
        mockMvc.perform(post("/api/v1/contracts/instances/5101/start-signing")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(action))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/contracts/instances/5101/cancel")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(action))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/contracts/instances/5101/retry-generation")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(action))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONTRACT_INSTANCE_CONFLICT"));
    }

    @Test
    void rejectsProviderContextAndUnknownFieldsRecursively() throws Exception {
        mockMvc.perform(post("/api/v1/contracts/instances")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload().replace(
                                "\"name\":\"Customer One\"",
                                "\"name\":\"Customer One\",\"providerAccountId\":\"forbidden\""
                        )))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/contracts/instances")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload().replace(
                                "\"name\":\"Customer One\"",
                                "\"name\":\"Customer One\",\"unexpected\":true"
                        )))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/contracts/instances")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload().replace("\"signingEntityId\":\"1101\"", "\"signingEntityId\":1101")))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(contractService, signingService);
    }

    private static ContractInstanceView instance() {
        Instant now = Instant.parse("2026-08-09T09:00:00Z");
        return new ContractInstanceView(
                5101L, 1L, 1L, "SERVICE_REQUEST", "9001", "CT-5101",
                3101L, 3201L, "F_GENERATED", null, ContractInstanceStatus.GENERATED,
                "channel:9001:contract:v1", 1101L, 1201L, 1301L,
                Map.of("channelName", "Partner One"), Map.of("entityName", "Platform Console Limited"),
                List.of(Map.of("signerKey", "customer_2001")), Map.of("signMode", "SEQUENTIAL"),
                List.of(Map.of("fieldKey", "internal_signature")), now, now, 3
        );
    }

    private static EsignFlowView latestFlow() {
        return new EsignFlowView(
                7101L, "ES-7101", EsignProvider.ESIGNBAO, "CONTRACT_INSTANCE", "5101",
                "F_GENERATED", null, EsignFlowStatus.SIGNING, EsignSignMode.SEQUENTIAL,
                List.of(), List.of(), Instant.parse("2026-08-16T09:00:00Z"),
                null, null, null, null, null
        );
    }

    private static EsignFlowView failedLatestFlow() {
        return new EsignFlowView(
                7102L, "ES-7102", EsignProvider.ESIGNBAO, "CONTRACT_INSTANCE", "5101",
                "F_GENERATED", null, EsignFlowStatus.FAILED, EsignSignMode.SEQUENTIAL,
                List.of(), List.of(), Instant.parse("2026-08-16T09:00:00Z"),
                null, null, null, null, "eSign provider rejected request: code=200, message=invalid signer"
        );
    }

    private static String createPayload() {
        return """
                {
                  "bizType":"SERVICE_REQUEST",
                  "bizId":"9001",
                  "contractTemplateCode":"SERVICE_AGREEMENT",
                  "variables":{"channelName":"Partner One"},
                  "businessSigners":[{
                    "signerKey":"customer_2001",
                    "signerType":"PERSON",
                    "name":"Customer One",
                    "mobile":"85261110000",
                    "refType":"CUSTOMER",
                    "refId":"2001"
                  }],
                  "signingEntityId":"1101",
                  "signingAuthorizationId":"1401",
                  "sealProfileId":"1301",
                  "idempotencyKey":"channel:9001:contract:v1"
                }
                """;
    }
}
