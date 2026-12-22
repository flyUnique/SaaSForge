package io.saasforge.app.agent.web;

import io.saasforge.agent.application.directory.AgentDirectoryService;
import io.saasforge.agent.core.directory.AgentDirectories.Action;
import io.saasforge.agent.core.directory.AgentDirectories.Command;
import io.saasforge.agent.core.directory.AgentDirectories.DirectoryItem;
import io.saasforge.agent.core.directory.AgentDirectories.DirectoryPage;
import io.saasforge.agent.core.directory.AgentDirectories.DirectoryReceipt;
import io.saasforge.agent.core.directory.AgentDirectories.Kind;
import io.saasforge.agent.core.directory.AgentDirectories.Status;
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

@WebMvcTest(controllers = AgentDirectoryController.AgentSkillDirectoryController.class, properties = {
        "saasforge.auth.token-secret=agent-directory-web-test-secret-with-enough-length",
        "saasforge.auth.token-ttl=30m"})
class AgentDirectoryWebMvcTest extends AbstractWebMvcSliceTest {
    private static final String PATH = "/api/v1/agent-directories/skills";
    private static final String BODY = """
            {"metadataScope":"TENANT","expectedVersionNo":"0","reason":"audit","idempotencyKey":"pause"}
            """;
    @MockitoBean AgentDirectoryService service;

    @Test
    void listAndReceiptPreserveLongsAndActionRoutesRequireSeparateAllPermission() throws Exception {
        long id = 9007199254740993L;
        var scope = MetadataScope.TENANT;
        var kind = Kind.SKILL;
        var row = new DirectoryItem(id, kind, scope, "skill", "Skill", Status.ACTIVE, 0, null, null);
        when(service.list(any(), eq(kind), eq(scope), eq(11L), eq(20), eq("skill")))
                .thenReturn(new DirectoryPage(List.of(row), id));
        var auth = bearer(caller());
        mockMvc.perform(get(PATH + "?metadataScope=TENANT&afterId=11&keyword=skill")
                        .header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.items[0].resourceId").value(Long.toString(id)))
                .andExpect(jsonPath("$.data.nextId").value(Long.toString(id)));
        var receipt = new DirectoryReceipt(42L, "pause", Action.DISABLE, scope, kind, id,
                Status.DISABLED, 1, Instant.parse("2026-12-12T02:13:40Z"));
        when(service.apply(any(), eq(kind), eq(id), eq(Action.DISABLE), eq(new Command(scope, 0, "audit", "pause"))))
                .thenReturn(receipt);
        when(service.operation(any(), eq(kind), eq(scope), eq("pause"))).thenReturn(receipt);
        mockMvc.perform(post(PATH + "/" + id + "/disable").header(HttpHeaders.AUTHORIZATION, auth)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.versionNo").value("1"));
        verify(authorizationPort).authorize(any(),
                eq(new AuthorizationRequest("agent:skill:disable", "agent:skill", DataScopeType.ALL, 11L)));
        mockMvc.perform(get(PATH + "/operations/pause?metadataScope=TENANT").header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.operationId").value("42"));
    }

    @Test
    void rejectsClientActorAndNumericRevision() throws Exception {
        for (String request : List.of(BODY.replace("{", "{\"actorId\":\"5\","), BODY.replace("\"0\"", "0"))) {
            mockMvc.perform(post(PATH + "/10/disable").header(HttpHeaders.AUTHORIZATION, bearer(caller()))
                            .contentType(MediaType.APPLICATION_JSON).content(request))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(service);
    }

    private static SecurityContext caller() {
        return new SecurityContext(new TenantContext(11L, "admin", "ADMIN", "Admin", 0L),
                new AppContext(22L, "platform", "Platform", 0L),
                new SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of(), Set.of("agent:skill:read", "agent:skill:disable"),
                List.of(new SecurityDataScope("agent:skill", DataScopeType.ALL, null)),
                null, Set.of(), Set.of(), "trace-directory", AuthenticationMethod.BEARER);
    }
}
