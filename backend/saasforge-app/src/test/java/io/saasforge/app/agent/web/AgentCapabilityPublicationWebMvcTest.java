package io.saasforge.app.agent.web;

import io.saasforge.agent.application.capability.AgentCapabilityPublicationService;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AgentCapabilityPublicationController.class)
class AgentCapabilityPublicationWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean AgentCapabilityPublicationService service;

    @Test void stageUsesTheSameMetadataScopeContractAsOtherPublicationActions() throws Exception {
        var row = mock(AgentCapabilityVersion.class);
        when(row.scope()).thenReturn(io.saasforge.metadata.MetadataOwner.app(22L));
        when(row.ref()).thenReturn(AgentCapabilityRef.of("test.tool", 1));
        when(row.id()).thenReturn(9007199254740993L);
        when(row.status()).thenReturn(AgentCapabilityVersionStatus.STAGED);
        when(service.stage(any(), any())).thenReturn(row);
        mockMvc.perform(post("/api/v1/agent-capabilities/versions/stage")
                .header("Authorization", bearer(caller())).contentType(MediaType.APPLICATION_JSON)
                .content("{\"metadataScope\":\"APP\",\"code\":\"test.tool\",\"name\":\"Tool\",\"version\":1,\"specification\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.metadataScope").value("APP"));
        org.mockito.Mockito.verify(service).stage(any(), org.mockito.ArgumentMatchers.argThat(command ->
                command.scope() == io.saasforge.metadata.MetadataScope.APP
                        && command.code().equals("test.tool")));
    }

    @Test void rejectsClientSuppliedActorAndScopeIdentifiersBeforeCallingNativeService() throws Exception {
        for (String field : List.of("createdBy", "actorId", "appId", "tenantId")) {
            mockMvc.perform(post("/api/v1/agent-capabilities/versions/stage")
                    .header("Authorization", bearer(caller())).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"metadataScope\":\"APP\",\"code\":\"test.tool\",\"name\":\"Tool\",\"version\":2,\"specification\":{},\"" + field + "\":\"99\"}"))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(service);
    }

    @Test void lifecycleRequestRejectsClientActorAndScopeIds() throws Exception {
        for (String field : List.of("actorId", "appId", "tenantId")) {
            mockMvc.perform(post("/api/v1/agent-capabilities/versions/9007199254740993/publish")
                    .header("Authorization", bearer(caller())).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"metadataScope\":\"APP\",\"expectedVersionNo\":\"0\",\"" + field + "\":\"99\"}"))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(service);
    }

    @Test void independentPublicationPermissionIsRequired() throws Exception {
        when(authorizationPort.authorize(any(), any())).thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "Denied"));
        mockMvc.perform(post("/api/v1/agent-capabilities/versions/9007199254740993/publish")
                .header("Authorization", bearer(caller())).contentType(MediaType.APPLICATION_JSON)
                .content("{\"metadataScope\":\"APP\",\"expectedVersionNo\":\"0\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test void publishedIdsAndCasTokensAreStrings() throws Exception {
        var row = mock(AgentCapabilityVersion.class);
        when(row.scope()).thenReturn(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(22L, null));
        when(row.ref()).thenReturn(AgentCapabilityRef.of("test.tool", 2));
        when(row.id()).thenReturn(9007199254740993L);
        when(row.versionNo()).thenReturn(1L);
        when(row.status()).thenReturn(AgentCapabilityVersionStatus.ACTIVE);
        when(row.contentHash()).thenReturn("a".repeat(64));
        when(service.publish(any(), eq(io.saasforge.metadata.MetadataScope.APP), eq(9007199254740993L), eq(0L))).thenReturn(row);
        mockMvc.perform(post("/api/v1/agent-capabilities/versions/9007199254740993/publish")
                .header("Authorization", bearer(caller())).contentType(MediaType.APPLICATION_JSON)
                .content("{\"metadataScope\":\"APP\",\"expectedVersionNo\":\"0\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.versionId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.versionNo").value("1")).andExpect(jsonPath("$.data.lifecycle").value("ACTIVE"));
    }

    private static SecurityContext caller() {
        return new SecurityContext(new TenantContext(11L, "admin", "ADMIN", "Admin", 0L),
                new AppContext(22L, "platform", "Platform", 0L), new SecurityActor(PrincipalType.SYS_USER, 501L, "Operator", "INTERNAL"),
                Set.of(), Set.of("agent:capability:manage", "agent:capability:publish"),
                List.of(new SecurityDataScope("agent:capability", DataScopeType.ALL, null)), "capability-web");
    }
}
