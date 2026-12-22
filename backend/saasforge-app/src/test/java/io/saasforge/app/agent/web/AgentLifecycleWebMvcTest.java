package io.saasforge.app.agent.web;

import io.saasforge.agent.application.directory.AgentLifecycleService;
import io.saasforge.agent.core.directory.AgentLifecycle.Action;
import io.saasforge.agent.core.directory.AgentLifecycle.Command;
import io.saasforge.agent.core.directory.AgentLifecycle.LifecycleVersion;
import io.saasforge.agent.core.directory.AgentLifecycle.LifecycleVersions;
import io.saasforge.agent.core.directory.AgentLifecycle.LifecycleReceipt;
import io.saasforge.agent.core.directory.AgentDirectories.Kind;
import io.saasforge.agent.core.directory.AgentLifecycle.State;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AgentLifecycleController.AgentCapabilityLifecycleController.class, properties = {
        "saasforge.auth.token-secret=agent-directory-web-test-secret-with-enough-length",
        "saasforge.auth.token-ttl=30m"})
class AgentLifecycleWebMvcTest extends AbstractWebMvcSliceTest {
    private static final String PATH = "/api/v1/agent-lifecycle/capabilities";
    private static final String BODY = """
            {"metadataScope":"TENANT","versionId":"23","expectedVersionNo":"0","reason":"audit","idempotencyKey":"pause"}
            """;
    @MockitoBean AgentLifecycleService service;

    @Test
    void listAndReceiptPreserveLongsAndActionRoutesRequireSeparateAllPermission() throws Exception {
        long id = 9007199254740993L;
        var scope = MetadataScope.TENANT;
        var kind = Kind.CAPABILITY;
        var row = new LifecycleVersion(id, 1, State.ACTIVE, 0,
                io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget.MCP, "a".repeat(64));
        when(service.versions(any(), eq(kind), eq(scope), eq(23L), eq(11L), eq(20)))
                .thenReturn(new LifecycleVersions(List.of(row), id));
        var auth = bearer(caller());
        mockMvc.perform(get(PATH + "/23/versions?metadataScope=TENANT&afterId=11")
                        .header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.items[0].versionId").value(Long.toString(id)))
                .andExpect(jsonPath("$.data.nextId").value(Long.toString(id)));
        var receipt = new LifecycleReceipt(42L, "pause", Action.SECURITY_RETIRE, scope, kind, id,
                23L, State.RETIRED, 1, Instant.parse("2026-12-12T02:13:40Z"));
        when(service.apply(any(), eq(kind), eq(id), eq(Action.SECURITY_RETIRE), eq(new Command(scope, 23L, 0, "audit", "pause"))))
                .thenReturn(receipt);
        when(service.operation(any(), eq(kind), eq(scope), eq("pause"))).thenReturn(receipt);
        mockMvc.perform(post(PATH + "/" + id + "/security-retire").header(HttpHeaders.AUTHORIZATION, auth)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.versionNo").value("1"));
        verify(authorizationPort).authorize(any(),
                eq(new AuthorizationRequest("agent:capability:security-retire", "agent:capability", DataScopeType.ALL, 11L)));
        mockMvc.perform(get(PATH + "/operations/pause?metadataScope=TENANT").header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.operationId").value("42"));
    }

    @Test
    void rejectsClientActorAndNumericRevision() throws Exception {
        for (String request : List.of(BODY.replace("{", "{\"actorId\":\"5\","), BODY.replace("\"0\"", "0"),
                BODY.replace("\"23\"", "23"))) {
            mockMvc.perform(post(PATH + "/10/security-retire").header(HttpHeaders.AUTHORIZATION, bearer(caller()))
                            .contentType(MediaType.APPLICATION_JSON).content(request))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(service);
    }

    private static SecurityContext caller() {
        return new SecurityContext(new TenantContext(11L, "admin", "ADMIN", "Admin", 0L),
                new AppContext(22L, "platform", "Platform", 0L),
                new SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of(), Set.of("agent:capability:read", "agent:capability:security-retire"),
                List.of(new SecurityDataScope("agent:capability", DataScopeType.ALL, null)),
                null, Set.of(), Set.of(), "trace-directory", AuthenticationMethod.BEARER);
    }
}
