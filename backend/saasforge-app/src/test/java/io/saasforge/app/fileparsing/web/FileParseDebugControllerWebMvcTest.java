package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.app.web.exception.GlobalExceptionHandler;
import io.saasforge.fileparsing.application.debug.FileParseDebugDemoProfileService;
import io.saasforge.fileparsing.application.debug.FileParseDebugDemoProfileView;
import io.saasforge.fileparsing.application.debug.FileParseDebugSubmissionService;
import io.saasforge.fileparsing.application.debug.SubmitFileParseDebugRequestCommand;
import io.saasforge.fileparsing.application.request.SubmitFileParseRequestResult;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContextHolder;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = FileParseDebugController.class,
        properties = {
                "saasforge.auth.token-secret=file-parse-debug-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class FileParseDebugControllerWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private FileParseDebugDemoProfileService demoProfileService;

    @MockitoBean
    private FileParseDebugSubmissionService debugSubmissionService;

    @Test
    void ensuresDemoProfileWithTrustedContextAndDebugPermission() throws Exception {
        when(demoProfileService.ensureDemoProfile(any())).thenReturn(new FileParseDebugDemoProfileView(
                "demo-batch-document",
                "文件解析调试示例",
                "file-parsing.demo-batch-v1",
                1,
                7001L,
                "PUBLISHED"
        ));

        mockMvc.perform(post("/api/v1/file-parsing/debug/demo-profile")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.profileCode").value("demo-batch-document"))
                .andExpect(jsonPath("$.data.profileVersionId").value("7001"))
                .andExpect(jsonPath("$.data.status").value("PUBLISHED"));

        ArgumentCaptor<io.saasforge.security.SecurityContext> contextCaptor =
                ArgumentCaptor.forClass(io.saasforge.security.SecurityContext.class);
        verify(demoProfileService).ensureDemoProfile(contextCaptor.capture());
        assertThat(contextCaptor.getValue().tenantId()).isEqualTo(1L);
        assertThat(contextCaptor.getValue().appId()).isEqualTo(1L);
        assertAuthorization();
    }

    @Test
    void submitsDebugBatchWithTrustedContextAndFileBindingsOnly() throws Exception {
        when(debugSubmissionService.submit(any())).thenReturn(new SubmitFileParseRequestResult(
                8001L,
                9001L,
                7001L,
                FileParseRequestStatus.CREATED,
                false
        ));

        mockMvc.perform(post("/api/v1/file-parsing/debug/requests")
                        .header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": "999",
                                  "appId": "999",
                                  "userId": "999",
                                  "profileCode": "demo-batch-document",
                                  "bizType": "FILE_PARSE_DEMO_BATCH",
                                  "bizId": "debug-batch-1",
                                  "idempotencyKey": "idem-debug-1",
                                  "priority": 3,
                                  "files": [
                                    {"fileCode": "F001", "clientFileId": "client-1", "bizRole": "DEMO_INPUT_1"},
                                    {"fileCode": "F002", "bizRole": "DEMO_INPUT_2"}
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requestId").value("8001"))
                .andExpect(jsonPath("$.data.asyncJobId").value("9001"))
                .andExpect(jsonPath("$.data.profileVersionId").value("7001"))
                .andExpect(jsonPath("$.data.status").value("CREATED"))
                .andExpect(jsonPath("$.data.reusedExisting").value(false));

        ArgumentCaptor<SubmitFileParseDebugRequestCommand> commandCaptor =
                ArgumentCaptor.forClass(SubmitFileParseDebugRequestCommand.class);
        verify(debugSubmissionService).submit(commandCaptor.capture());
        SubmitFileParseDebugRequestCommand command = commandCaptor.getValue();
        assertThat(command.context().tenantId()).isEqualTo(1L);
        assertThat(command.context().appId()).isEqualTo(1L);
        assertThat(command.context().actor().actorId()).isEqualTo(1001L);
        assertThat(command.profileCode()).isEqualTo("demo-batch-document");
        assertThat(command.bizType()).isEqualTo("FILE_PARSE_DEMO_BATCH");
        assertThat(command.bizId()).isEqualTo("debug-batch-1");
        assertThat(command.idempotencyKey()).isEqualTo("idem-debug-1");
        assertThat(command.priority()).isEqualTo(3);
        assertThat(command.files())
                .extracting(
                        SubmitFileParseDebugRequestCommand.InputFile::fileCode,
                        SubmitFileParseDebugRequestCommand.InputFile::clientFileId,
                        SubmitFileParseDebugRequestCommand.InputFile::bizRole
                )
                .containsExactly(
                        org.assertj.core.api.Assertions.tuple("F001", "client-1", "DEMO_INPUT_1"),
                        org.assertj.core.api.Assertions.tuple("F002", null, "DEMO_INPUT_2")
                );
        assertAuthorization();
    }

    @Test
    void rejectsCustomerBearerAndApiKey() throws Exception {
        mockMvc.perform(post("/api/v1/file-parsing/debug/demo-profile")
                        .header(HttpHeaders.AUTHORIZATION, bearer(customerContext())))
                .andExpect(status().isForbidden());

        when(apiKeyApplicationService.authenticateApiKey(any()))
                .thenReturn(apiKeyContext());

        mockMvc.perform(post("/api/v1/file-parsing/debug/demo-profile")
                        .header(HttpHeaders.AUTHORIZATION, "ApiKey file-parse-debug-key"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(demoProfileService, debugSubmissionService);
    }

    @Test
    void reportsDemoUnavailableWhenReferenceExampleIsNotEnabled() throws Exception {
        missingServicesMvc().perform(post("/api/v1/file-parsing/debug/demo-profile"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("FILE_PARSING_DEMO_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value("内置参考示例当前不可用，请选择已发布的解析配置或联系管理员启用示例。"));
    }

    @Test
    void reportsDemoUnavailableForReferenceWhenReferenceExampleIsNotEnabled() throws Exception {
        missingServicesMvc().perform(get("/api/v1/file-parsing/debug/demo-profile/reference"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("FILE_PARSING_DEMO_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value("内置参考示例当前不可用，请选择已发布的解析配置或联系管理员启用示例。"));
    }

    @Test
    void reportsDemoUnavailableForReferenceFileWhenReferenceExampleIsNotEnabled() throws Exception {
        missingServicesMvc().perform(get("/api/v1/file-parsing/debug/demo-profile/reference/file"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("FILE_PARSING_DEMO_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value("内置参考示例当前不可用，请选择已发布的解析配置或联系管理员启用示例。"));
    }

    @Test
    void reportsSubmissionUnavailableWhenParsingSubmissionServiceIsNotReady() throws Exception {
        SecurityContextHolder.setContext(adminContext());
        try {
            missingServicesMvc().perform(post("/api/v1/file-parsing/debug/requests")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"profileCode":"published-profile","bizType":"DEBUG","bizId":"debug-1","files":[]}
                                    """))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("FILE_PARSING_DEBUG_UNAVAILABLE"))
                    .andExpect(jsonPath("$.message").value("解析提交服务尚未就绪，请联系管理员检查文件解析服务。"));
        } finally {
            SecurityContextHolder.clear();
        }
    }

    private MockMvc missingServicesMvc() {
        DefaultListableBeanFactory services = new DefaultListableBeanFactory();
        return MockMvcBuilders.standaloneSetup(new FileParseDebugController(
                        services.getBeanProvider(FileParseDebugDemoProfileService.class),
                        services.getBeanProvider(FileParseDebugSubmissionService.class)
                ))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private void assertAuthorization() {
        ArgumentCaptor<AuthorizationRequest> captor = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, org.mockito.Mockito.atLeastOnce()).authorize(any(), captor.capture());
        AuthorizationRequest request = captor.getAllValues().getLast();
        assertThat(request.permissionCode()).isEqualTo("file-parsing:request:debug");
        assertThat(request.resourceCode()).isEqualTo("file-parsing:request");
        assertThat(request.requiredScope()).isEqualTo(DataScopeType.ALL);
    }
}
