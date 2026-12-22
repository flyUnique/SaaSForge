package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.fileparsing.application.debug.FileParseDebugDemoProfileDefinitionFactory;
import io.saasforge.fileparsing.application.debug.FileParseDebugDemoProfileService;
import io.saasforge.fileparsing.application.debug.FileParseDebugSubmissionService;
import io.saasforge.fileparsing.application.profile.FileParseProfilePublisher;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.PermissionDecision;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = FileParseDebugController.class, properties = {
        "saasforge.auth.token-secret=demo-reference-web-test-secret-with-enough-length", "saasforge.auth.token-ttl=30m"
})
@Import(FileParseDebugDemoReferenceWebMvcTest.ReferenceConfiguration.class)
class FileParseDebugDemoReferenceWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean FileParseDebugSubmissionService submissions;
    @MockitoBean FileParseProfilePublisher publisher;

    @Test
    void readsFixedGoldenReferenceWithCaseManagePermissionWithoutPublishingOrSubmitting() throws Exception {
        mockMvc.perform(get("/api/v1/file-parsing/debug/demo-profile/reference?appId=999&actorId=999").header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.profileCode").value("demo-batch-document"))
                .andExpect(jsonPath("$.data.profileVersionNo").value(12)).andExpect(jsonPath("$.data.assertions.expectedPageCount").value(2))
                .andExpect(jsonPath("$.data.assertions.expectedCandidateCount").value(1));
        assertPermission("file-parsing:debug-case:manage");
        verifyNoInteractions(publisher, submissions);
    }

    @Test
    void downloadsNativeZipOnlyUnderOriginalCreatePermission() throws Exception {
        var response = mockMvc.perform(get("/api/v1/file-parsing/debug/demo-profile/reference/file").header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk()).andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/zip"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn().getResponse();
        assertThat(response.getHeader(HttpHeaders.CONTENT_DISPOSITION)).contains("attachment", "flow-reference-v12.zip");
        assertThat(response.getContentAsByteArray()).startsWith((byte) 'P', (byte) 'K');
        assertPermission("file-parsing:request:debug");
        verifyNoInteractions(publisher, submissions);
    }

    @Test
    void missingBearerAndDeniedPermissionCannotReadTheReferenceOrFile() throws Exception {
        for (String path : new String[]{"reference", "reference/file"}) {
            mockMvc.perform(get("/api/v1/file-parsing/debug/demo-profile/" + path)).andExpect(status().isUnauthorized());
        }
        when(authorizationPort.authorize(any(), any())).thenReturn(PermissionDecision.denied("DENIED", "Denied"));
        for (String path : new String[]{"reference", "reference/file"}) {
            mockMvc.perform(get("/api/v1/file-parsing/debug/demo-profile/" + path).header(HttpHeaders.AUTHORIZATION, bearer())).andExpect(status().isForbidden());
        }
        verifyNoInteractions(publisher, submissions);
    }

    @Test
    void apiKeyAndCustomerCannotUseSysUserBearerOnlyReferenceEndpoints() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        for (String path : new String[]{"reference", "reference/file"}) {
            mockMvc.perform(get("/api/v1/file-parsing/debug/demo-profile/" + path).header(HttpHeaders.AUTHORIZATION, "ApiKey demo-reference-key"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/api/v1/file-parsing/debug/demo-profile/" + path).header(HttpHeaders.AUTHORIZATION, bearer(customerContext())))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(publisher, submissions);
    }

    private void assertPermission(String code) {
        var requests = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, atLeastOnce()).authorize(any(), requests.capture());
        assertThat(requests.getAllValues().getLast().permissionCode()).isEqualTo(code);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ReferenceConfiguration {
        @Bean FileParseDebugDemoProfileService referenceService(FileParseProfilePublisher publisher) {
            return new FileParseDebugDemoProfileService(new FileParseDebugDemoProfileDefinitionFactory(), publisher);
        }
    }
}
