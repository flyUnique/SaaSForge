package io.saasforge.app.contract.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.contract.application.ContractException;
import io.saasforge.contract.application.ContractSigningIdentityApplicationService;
import io.saasforge.contract.application.ContractSigningIdentityCatalog;
import io.saasforge.contract.application.ContractSigningIdentityCatalog.SignerProfileSummary;
import io.saasforge.contract.application.ContractSigningIdentityCatalog.SigningEntitySummary;
import io.saasforge.contract.domain.ContractSealProfile;
import io.saasforge.contract.domain.ContractSignerProfile;
import io.saasforge.contract.domain.ContractSigningAuthorization;
import io.saasforge.contract.domain.ContractSigningCapacity;
import io.saasforge.contract.domain.ContractSigningEntity;
import io.saasforge.security.PermissionDecision;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = ContractSigningIdentityController.class,
        properties = {
                "saasforge.auth.token-secret=contract-identity-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class ContractSigningIdentityWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private ContractSigningIdentityApplicationService identityService;

    @Test
    void listsStringIdsAndMaskedSensitiveValuesWithBoundedPagination() throws Exception {
        when(identityService.listCatalog(any(), eq(false))).thenReturn(new ContractSigningIdentityCatalog(
                List.of(new SigningEntitySummary(
                        1101L, "SAASFORGE_HK", "Platform Console Limited", "7***9", "HK", "1***l", "ACTIVE", 2
                )),
                List.of(new SignerProfileSummary(
                        1201L, "ALICE", "Alice Chan", "852****0000", "a***@platform.hk", "ACTIVE", 3
                )),
                List.of(),
                List.of()
        ));

        mockMvc.perform(get("/api/v1/contracts/signing-identities/entities")
                        .header("Authorization", bearer())
                        .param("pageNo", "1")
                        .param("pageSize", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value("1101"))
                .andExpect(jsonPath("$.data.items[0].registrationNoMasked").value("7***9"))
                .andExpect(jsonPath("$.data.items[0].versionNo").value("2"));

        mockMvc.perform(get("/api/v1/contracts/signing-identities")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.entities[0].id").value("1101"))
                .andExpect(jsonPath("$.data.signers[0].mobileMasked").value("852****0000"))
                .andExpect(jsonPath("$.data.signers[0].mobile").doesNotExist());

        mockMvc.perform(get("/api/v1/contracts/signing-identities/signers")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value("1201"))
                .andExpect(jsonPath("$.data.items[0].mobileMasked").value("852****0000"));
    }

    @Test
    void rejectsMissingPermissionBeforeCallingApplicationService() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(get("/api/v1/contracts/signing-identities/entities")
                        .header("Authorization", bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verifyNoInteractions(identityService);
    }

    @Test
    void rejectsContextOverridesAndUnknownFields() throws Exception {
        mockMvc.perform(post("/api/v1/contracts/signing-identities/entities")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "entityCode":"SAASFORGE_HK",
                                  "entityName":"Platform Console Limited",
                                  "registrationNo":"7654321",
                                  "jurisdiction":"HK",
                                  "registeredAddress":"Central",
                                  "appId":"999"
                                }
                                """))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/contracts/signing-identities/entities")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "entityCode":"SAASFORGE_HK",
                                  "entityName":"Platform Console Limited",
                                  "unexpected":"value"
                                }
                                """))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(identityService);
    }

    @Test
    void mapsOptimisticLockConflictToHttp409() throws Exception {
        when(identityService.updateSigner(any(), any()))
                .thenThrow(ContractException.signingIdentityVersionConflict());

        mockMvc.perform(put("/api/v1/contracts/signing-identities/signers")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "id":"1201",
                                  "signerCode":"ALICE",
                                  "signerName":"Alice Chan",
                                  "mobile":"85260000000",
                                  "email":"alice@platform.hk",
                                  "versionNo":"2"
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONTRACT_SIGNING_IDENTITY_VERSION_CONFLICT"));
    }

    @Test
    void disablesIdentityRecordsThroughVersionCheckedManageEndpoints() throws Exception {
        Instant now = Instant.parse("2026-08-09T09:00:00Z");
        when(identityService.disableEntity(any(), eq(1101L), eq(0L)))
                .thenReturn(ContractSigningEntity.create(
                        1101L, 1L, "SAASFORGE_HK", "Platform Console Limited", null, "HK", null, now
                ).disable(now));
        when(identityService.disableSigner(any(), eq(1201L), eq(0L)))
                .thenReturn(ContractSignerProfile.create(
                        1201L, 1L, "ALICE", "Alice Chan", null, null, now
                ).disable(now));
        when(identityService.disableAuthorization(any(), eq(1251L), eq(0L)))
                .thenReturn(ContractSigningAuthorization.create(
                        1251L, 1L, 1101L, 1201L, ContractSigningCapacity.OPERATOR,
                        null, null, now
                ).disable(now));
        when(identityService.disableSeal(any(), eq(1301L), eq(0L)))
                .thenReturn(ContractSealProfile.create(
                        1301L, 1L, 1101L, "COMPANY", "Company Seal", "contracts", now
                ).disable(now));

        for (String resource : List.of("entities/1101", "signers/1201", "authorizations/1251", "seals/1301")) {
            mockMvc.perform(post("/api/v1/contracts/signing-identities/" + resource + "/disable")
                            .header("Authorization", bearer())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"versionNo\":\"0\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.versionNo").value("1"));
        }

        verify(identityService).disableEntity(any(), eq(1101L), eq(0L));
        verify(identityService).disableSigner(any(), eq(1201L), eq(0L));
        verify(identityService).disableAuthorization(any(), eq(1251L), eq(0L));
        verify(identityService).disableSeal(any(), eq(1301L), eq(0L));
    }
}
