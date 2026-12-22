package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.fileparsing.application.query.FileParseQueryApplicationService;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = FileParseRequestController.class, properties = {
        "saasforge.auth.token-secret=file-parse-content-test-secret-with-enough-length",
        "saasforge.auth.token-ttl=30m"
})
@Import(FileParseArtifactContentControllerWebMvcTest.ContentConfiguration.class)
class FileParseArtifactContentControllerWebMvcTest extends AbstractWebMvcSliceTest {

    private static final String PATH = "/api/v1/file-parsing/requests/8001/artifacts/601/content";
    private static final byte[] BODY = "source-body".getBytes(StandardCharsets.UTF_8);

    @Autowired
    private FileParseQueryApplicationService queries;

    @BeforeEach
    void clearQueryInvocations() {
        clearInvocations(queries);
    }

    @Test
    void returnsProtectedSameOriginBytesUsingTrustedContext() throws Exception {
        mockMvc.perform(get(PATH).param("appId", "99").param("tenantId", "99").param("actorId", "99")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(content().bytes(BODY))
                .andExpect(content().contentType("image/png"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                        org.hamcrest.Matchers.containsString("internal-page.png")))
                .andExpect(header().doesNotExist(HttpHeaders.LOCATION));

        var invocation = mockingDetails(queries).getInvocations().stream()
                .filter(item -> item.getMethod().getReturnType() == FileParseArtifactContent.class)
                .findFirst().orElseThrow();
        SecurityContext current = invocation.getArgument(0);
        assertThat(current.appId()).isEqualTo(1L);
        assertThat(current.tenantId()).isEqualTo(1L);
        assertThat(current.actor().actorId()).isEqualTo(1001L);
        assertThat((Long) invocation.getArgument(1)).isEqualTo(8001L);
        assertThat((Long) invocation.getArgument(2)).isEqualTo(601L);
        ArgumentCaptor<AuthorizationRequest> permission = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort).authorize(any(), permission.capture());
        assertThat(permission.getValue().permissionCode()).isEqualTo("file-parsing:request:read-sensitive");
    }

    @Test
    void anonymousBodyReadIsRejectedBeforeApplicationService() throws Exception {
        mockMvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        verifyNoInteractions(queries);
    }

    @Test
    void revokedPermissionIsRejectedBeforeApplicationService() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        mockMvc.perform(get(PATH).header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(queries);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ContentConfiguration {
        @Bean
        FileParseQueryApplicationService queries() {
            // A typed port response lets this HTTP regression exercise a missing route before it exists.
            return mock(FileParseQueryApplicationService.class, invocation -> {
                if (invocation.getMethod().getReturnType() == FileParseArtifactContent.class) {
                    return new FileParseArtifactContent("page", "internal-page.png", "image/png",
                            BODY.length, "a".repeat(64), BODY);
                }
                return org.mockito.Answers.RETURNS_DEFAULTS.answer(invocation);
            });
        }
    }
}
