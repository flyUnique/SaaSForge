package io.saasforge.app.agent.studio;

import io.saasforge.agent.application.studio.AgentDefinitionCopyService;
import io.saasforge.agent.core.definition.AgentDefinitionCodeConflictException;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AgentDefinitionCopyController.class, properties = {
        "saasforge.auth.token-secret=agent-copy-web-test-secret-with-enough-length", "saasforge.auth.token-ttl=30m"
})
class AgentDefinitionCopyWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean private AgentDefinitionCopyService service;
    private static final String BODY = """
            {"sourceType":"RELEASE","sourceReleaseId":"9007199254740993","code":"copy-code","name":"Copy","mutationId":"same-command"}
            """;

    @Test
    void nativeCodeConflictIsAReviewable409InsteadOfAnInternalServerError() throws Exception {
        when(service.copy(any(), eq(101L), any())).thenThrow(new AgentDefinitionCodeConflictException());
        mockMvc.perform(post("/api/v1/agent-definitions/101/copies").header("Authorization", bearer(context(Set.of("agent:definition:manage"))))
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("AGENT_DEFINITION_CODE_CONFLICT"));
    }

    @Test
    void copyRetainsExactStringIdentitiesAndRejectsClientActorOverrides() throws Exception {
        when(service.copy(any(), eq(101L), any())).thenReturn(new AgentDefinitionCopyService.CopyResult(
                9007199254740993L, 9007199254740994L, 9007199254740995L));
        mockMvc.perform(post("/api/v1/agent-definitions/101/copies").header("Authorization", bearer(context(Set.of("agent:definition:manage"))))
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.definitionId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.draftId").value("9007199254740994"))
                .andExpect(jsonPath("$.data.draftVersionNo").value("9007199254740995"));
        mockMvc.perform(post("/api/v1/agent-definitions/101/copies").header("Authorization", bearer(context(Set.of("agent:definition:manage"))))
                        .contentType(MediaType.APPLICATION_JSON).content(BODY.trim().replace("{", "{\"actorId\":\"9\",")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void readOnlyUsersCannotInvokeCopy() throws Exception {
        when(authorizationPort.authorize(any(), argThat(request -> request != null
                && "agent:definition:manage".equals(request.permissionCode()))))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        mockMvc.perform(post("/api/v1/agent-definitions/101/copies").header("Authorization", bearer(context(Set.of("agent:definition:read"))))
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    private static SecurityContext context(Set<String> permissions) {
        return new SecurityContext(new TenantContext(11L, "admin", "ADMIN", "Admin", 0L),
                new AppContext(22L, "app", "App", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7L, "Admin", "INTERNAL"),
                Set.of(), permissions, List.of(new SecurityDataScope("agent:definition", DataScopeType.ALL, null)),
                null, Set.of(), Set.of(), "copy-web", AuthenticationMethod.BEARER).withSessionId(9001L);
    }
}
