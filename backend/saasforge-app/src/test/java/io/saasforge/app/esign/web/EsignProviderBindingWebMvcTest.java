package io.saasforge.app.esign.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.esign.application.EsignProviderBindingApplicationService;
import io.saasforge.esign.application.EsignProviderBindingCatalog;
import io.saasforge.esign.application.EsignProviderBindingCatalog.SealBindingView;
import io.saasforge.esign.application.EsignProviderBindingCatalog.SubjectBindingView;
import io.saasforge.esign.application.EsignProviderReadiness;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignProviderBindingStatus;
import io.saasforge.esign.domain.EsignProviderSubjectType;
import io.saasforge.esign.domain.EsignSubjectRef;
import io.saasforge.esign.domain.EsignSubjectRefType;
import io.saasforge.iam.application.AuthenticateApiKeyCommand;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = EsignProviderBindingController.class,
        properties = {
                "saasforge.auth.token-secret=esign-binding-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class EsignProviderBindingWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private EsignProviderBindingApplicationService bindingService;

    @Test
    void listsOnlyMaskedProviderIdentifiersAndStringIds() throws Exception {
        when(bindingService.listBindings(any(), eq(EsignProvider.ESIGNBAO)))
                .thenReturn(new EsignProviderBindingCatalog(
                        List.of(new SubjectBindingView(
                                2101L, 1L, EsignProvider.ESIGNBAO, EsignProviderSubjectType.SIGNER_PROFILE,
                                "1201", "ac****89", null, EsignProviderBindingStatus.ACTIVE, 1
                        )),
                        List.of(new SealBindingView(
                                2201L, 1L, EsignProvider.ESIGNBAO, 1301L,
                                "se****90", EsignProviderBindingStatus.ACTIVE, 2
                        ))
                ));

        mockMvc.perform(get("/api/v1/esign/provider-bindings/subjects")
                        .header("Authorization", bearer())
                        .param("provider", "ESIGNBAO"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value("2101"))
                .andExpect(jsonPath("$.data.items[0].providerAccountIdMasked").value("ac****89"))
                .andExpect(jsonPath("$.data.items[0].appId").doesNotExist());

        mockMvc.perform(get("/api/v1/esign/provider-bindings/seals")
                        .header("Authorization", bearer())
                        .param("provider", "ESIGNBAO"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].sealProfileId").value("1301"))
                .andExpect(jsonPath("$.data.items[0].providerSealIdMasked").value("se****90"));
    }

    @Test
    void rejectsApiKeyAuthentication() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any(AuthenticateApiKeyCommand.class)))
                .thenReturn(apiKeyContext());

        mockMvc.perform(put("/api/v1/esign/provider-bindings/subjects")
                        .header("Authorization", "ApiKey raw-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(subjectBindingPayload()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verifyNoInteractions(bindingService);
    }

    @Test
    void readinessReturnsLogicalReferenceErrorsWithoutProviderRuntimeData() throws Exception {
        EsignSubjectRef missingRef = new EsignSubjectRef(
                EsignSubjectRefType.CONTRACT_SIGNING_ENTITY,
                "1101"
        );
        when(bindingService.checkReadiness(any(), any())).thenReturn(new EsignProviderReadiness(
                false,
                List.of(new EsignProviderReadiness.Error(
                        "organization", missingRef, "active organization binding is missing"
                ))
        ));

        mockMvc.perform(post("/api/v1/esign/provider-bindings/readiness")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "provider":"ESIGNBAO",
                                  "organizationSubjectRef":{
                                    "type":"CONTRACT_SIGNING_ENTITY",
                                    "id":"1101"
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ready").value(false))
                .andExpect(jsonPath("$.data.errors[0].slot").value("organization"))
                .andExpect(jsonPath("$.data.errors[0].subjectRef.id").value("1101"))
                .andExpect(jsonPath("$.data.providerOrganizationId").doesNotExist());
    }

    @Test
    void rejectsUnknownAndContextOverrideFields() throws Exception {
        mockMvc.perform(put("/api/v1/esign/provider-bindings/subjects")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(subjectBindingPayload().replace("}", ",\"tenantId\":\"999\"}")))
                .andExpect(status().isBadRequest());

        mockMvc.perform(put("/api/v1/esign/provider-bindings/subjects")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(subjectBindingPayload().replace("}", ",\"unexpected\":true}")))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(bindingService);
    }

    private static String subjectBindingPayload() {
        return """
                {
                  "provider":"ESIGNBAO",
                  "subjectType":"SIGNER_PROFILE",
                  "subjectId":"1201",
                  "providerAccountId":"account-123456789",
                  "status":"ACTIVE"
                }
                """;
    }
}
