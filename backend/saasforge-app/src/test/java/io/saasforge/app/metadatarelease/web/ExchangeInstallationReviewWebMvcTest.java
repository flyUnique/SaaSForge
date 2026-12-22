package io.saasforge.app.metadatarelease.web;

import io.saasforge.app.metadatarelease.adapter.ExchangeInstallationReviewAdapter;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.dataexchange.application.release.ExchangeCandidateReview;
import io.saasforge.dataexchange.application.release.ExchangeInstallationApprovalService;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.util.List;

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

@WebMvcTest(controllers = ExchangeInstallationReviewController.class, properties = {
        "saasforge.auth.token-secret=test-secret-with-at-least-32-characters", "saasforge.auth.token-ttl=30m"})
class ExchangeInstallationReviewWebMvcTest extends AbstractWebMvcSliceTest {
    private static final Long ID = 2104453725610373123L;
    private static final Long VERSION = 2104453725610373133L;
    private static final String ROOT = "/api/v1/metadata-releases/installations/" + ID + "/exchange-candidates";
    private static final String DIGEST = "a".repeat(64);
    @MockitoBean ExchangeInstallationReviewAdapter reviews;

    @Test
    void listUsesTrustedInstallationContextAndStringLongIdentity() throws Exception {
        when(reviews.list(any(), eq(ID), eq(2), eq(10))).thenReturn(new ExchangeInstallationReviewAdapter.Page(ID, List.of(), 0, 2, 10));
        mockMvc.perform(get(ROOT + "?pageNo=2&pageSize=10").header("Authorization", bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.installationId").value(ID.toString()))
                .andExpect(jsonPath("$.data.total").value("0"));
        var access = ArgumentCaptor.forClass(ReleaseAccess.class);
        verify(reviews).list(access.capture(), eq(ID), eq(2), eq(10));
        assertThat(access.getValue().appId()).isEqualTo(1L);
        assertThat(access.getValue().operationTenantId()).isEqualTo(1L);
        assertThat(access.getValue().actor().id()).isEqualTo(1001L);
    }

    @Test
    void submissionAndIndependentDecisionCarryExactCandidateAndSubjectOnly() throws Exception {
        mockMvc.perform(post(ROOT + "/" + VERSION + "/submissions").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"subjectDigest\":\"" + DIGEST + "\"}"))
                .andExpect(status().isOk());
        verify(reviews).submit(any(), eq(ID), eq(VERSION), eq(DIGEST));
        mockMvc.perform(post(ROOT + "/" + VERSION + "/decisions").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"subjectDigest\":\"" + DIGEST + "\",\"outcome\":\"APPROVED\",\"superAdministratorOverride\":false,\"reason\":\"Target checked\"}"))
                .andExpect(status().isOk());
        var decision = ArgumentCaptor.forClass(ExchangeInstallationApprovalService.DecisionRequest.class);
        verify(reviews).decide(any(), eq(ID), eq(VERSION), eq(DIGEST), decision.capture());
        assertThat(decision.getValue().outcome()).isEqualTo(ExchangeCandidateReview.Outcome.APPROVED);
        assertThat(decision.getValue().superAdministratorOverride()).isFalse();
    }

    @Test
    void rejectsApiKeysForgedOwnershipActorAndMalformedDigestOrOverrideBeforeService() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        mockMvc.perform(get(ROOT).header("Authorization", "ApiKey receiver-key")).andExpect(status().isForbidden());
        for (String field : List.of("appId", "tenantId", "owner", "actorId", "reviewedBy", "planRevision")) {
            mockMvc.perform(post(ROOT + "/" + VERSION + "/submissions").header("Authorization", bearer())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"subjectDigest\":\"" + DIGEST + "\",\"" + field + "\":\"1\"}"))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(post(ROOT + "/" + VERSION + "/submissions").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"subjectDigest\":\"bad\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(ROOT + "/" + VERSION + "/decisions").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"subjectDigest\":\"" + DIGEST + "\",\"outcome\":\"APPROVED\",\"superAdministratorOverride\":\"true\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(ROOT + "?pageSize=101").header("Authorization", bearer())).andExpect(status().isBadRequest());
        verifyNoInteractions(reviews);
    }
}
