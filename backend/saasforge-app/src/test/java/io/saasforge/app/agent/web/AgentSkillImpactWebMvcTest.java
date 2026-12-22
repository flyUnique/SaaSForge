package io.saasforge.app.agent.web;

import io.saasforge.agent.application.skill.AgentSkillImpactService;
import io.saasforge.agent.application.skill.AgentSkillImpactService.Mode;
import io.saasforge.agent.application.skill.AgentSkillImpactService.Preview;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
import io.saasforge.agent.port.metadata.AgentSkillImpactRepository.Kind;
import io.saasforge.agent.port.metadata.AgentSkillImpactRepository.Reference;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AgentSkillImpactController.class, properties = {
        "saasforge.auth.token-secret=agent-impact-web-test-secret-with-enough-length",
        "saasforge.auth.token-ttl=30m"
})
class AgentSkillImpactWebMvcTest extends AbstractWebMvcSliceTest {
    private static final String PATH = "/api/v1/agent-skills/101/releases/102/";

    @MockitoBean
    private AgentSkillImpactService service;

    @ParameterizedTest
    @EnumSource(Mode.class)
    void returnsOnlyTheVisiblePageWithIndependentPermissionsAndStringIds(Mode mode) throws Exception {
        boolean security = mode == Mode.SECURITY;
        boolean abandon = mode == Mode.ABANDON;
        String permission = abandon ? "agent:skill:manage" : security ? "agent:skill:security-retire" : "agent:skill:publish";
        String path = abandon ? "abandonment-impact" : security ? "security-retirement-impact" : "retirement-impact";
        when(service.preview(any(), eq(MetadataScope.TENANT), eq(101L), eq(102L), eq(mode), eq(2), eq(1)))
                .thenReturn(new Preview(101L, 102L, "TENANT", 23,
                        abandon ? AgentSkillReleaseStatus.STAGED : AgentSkillReleaseStatus.ACTIVE,
                        security, false, true, 2, 1, 3L, 2L, 1L, true, List.of(new Reference(
                        Kind.AGENT_RELEASE, "TENANT", "guide", 9007199254740993L, "ACTIVE", 2, true, false))));
        mockMvc.perform(get(PATH + path).param("metadataScope", "TENANT").param("pageNo", "2").param("pageSize", "1")
                        .header(HttpHeaders.AUTHORIZATION, bearer(caller(permission))))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.versionNo").value("23"))
                .andExpect(jsonPath("$.data.total").value("3"))
                .andExpect(jsonPath("$.data.blockingTotal").value("2"))
                .andExpect(jsonPath("$.data.inFlightTotal").value("1"))
                .andExpect(jsonPath("$.data.hasNext").value(true))
                .andExpect(jsonPath("$.data.canRetire").value(security))
                .andExpect(jsonPath("$.data.canAbandon").value(false))
                .andExpect(jsonPath("$.data.hasOtherBlockers").value(true))
                .andExpect(jsonPath("$.data.references[0].versionId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.references[0].resourceType").value("AGENT_RELEASE"))
                .andExpect(jsonPath("$.data.references[0].depth").value(2))
                .andExpect(jsonPath("$.data.references[0].tenantId").doesNotExist())
                .andExpect(jsonPath("$.data.impactJson").doesNotExist());
        var request = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort).authorize(any(), request.capture());
        assertThat(request.getValue().permissionCode()).isEqualTo(permission);
        assertThat(request.getValue().requiredScope()).isEqualTo(DataScopeType.ALL);
        assertThat(request.getValue().resourceTenantId()).isEqualTo(11L);
    }

    @Test
    void requiresExplicitMetadataScopeAndRejectsUnsupportedScope() throws Exception {
        String token = bearer(caller("agent:skill:publish"));
        mockMvc.perform(get(PATH + "retirement-impact").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(PATH + "retirement-impact").param("metadataScope", "GLOBAL")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    private static SecurityContext caller(String permission) {
        return new SecurityContext(new TenantContext(11L, "admin", "ADMIN", "Admin", 1L),
                new AppContext(22L, "platform", "Platform", 1L),
                new SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"), Set.of(),
                Set.of(permission, "agent:skill:read"), List.of(new SecurityDataScope("agent:skill", DataScopeType.ALL, null)),
                null, Set.of(), Set.of(), "trace-agent-impact", AuthenticationMethod.BEARER);
    }
}
