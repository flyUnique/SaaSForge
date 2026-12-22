package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.fileparsing.application.source.FileParseUrlSubmissionService;
import io.saasforge.fileparsing.application.source.SubmitUrlFileParseCommand;
import io.saasforge.fileparsing.application.request.SubmitFileParseRequestResult;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.security.AuthorizationRequest;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = FileParseSourceController.class, properties = {
        "saasforge.auth.token-secret=file-parse-source-web-test-secret-with-enough-length", "saasforge.auth.token-ttl=30m"})
class FileParseSourceControllerWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean private FileParseUrlSubmissionService submissions;
    @Test void usesTrustedContextAndSubmitPermissionAndReturnsStringIds() throws Exception {
        when(submissions.submit(any())).thenReturn(new SubmitFileParseRequestResult(8001L, 9001L, 7001L, FileParseRequestStatus.CREATED, false));
        mockMvc.perform(post("/api/v1/file-parsing/requests/from-url").header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("""
                        {"profileCode":"native-profile","bizType":"DOCUMENT","bizId":"doc-1","idempotencyKey":"import-1",
                         "safeFilename":"document.json","sourceUrl":"https://registered.example/doc?signature=credential"}
                        """))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.requestId").value("8001"));
        var command = ArgumentCaptor.forClass(SubmitUrlFileParseCommand.class);
        verify(submissions).submit(command.capture());
        assertThat(command.getValue().context().appId()).isEqualTo(1L);
        assertThat(command.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(command.getValue().context().actor().actorId()).isNotNull();
        assertThat(command.getValue().toString()).doesNotContain("credential", "signature");
        var authorization = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, org.mockito.Mockito.atLeastOnce()).authorize(any(), authorization.capture());
        assertThat(authorization.getAllValues().getLast().permissionCode()).isEqualTo("file-parsing:request:submit");
    }
    @Test void rejectsCustomerAndApiKeyBeforeImporting() throws Exception {
        mockMvc.perform(post("/api/v1/file-parsing/requests/from-url")
                        .header(HttpHeaders.AUTHORIZATION, bearer(customerContext()))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        mockMvc.perform(post("/api/v1/file-parsing/requests/from-url")
                        .header(HttpHeaders.AUTHORIZATION, "ApiKey file-parse-source-test")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(submissions);
    }

}
