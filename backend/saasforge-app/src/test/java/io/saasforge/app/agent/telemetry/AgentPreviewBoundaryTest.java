package io.saasforge.app.agent.telemetry;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.approval.AgentApprovalPreviewService;
import io.saasforge.agent.application.skill.AgentSkillContentQueryService;
import io.saasforge.agent.core.approval.AgentApproval;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentToolCall;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.skill.AgentSkillContent;
import io.saasforge.agent.core.skill.AgentSkillDefinition;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Application-level previews retain caller admission and exact scoped content without central writes. */
class AgentPreviewBoundaryTest {
    private static final Instant NOW = Instant.parse("2026-09-08T00:00:00Z");
    private static final String HASH = "a".repeat(64);
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();

    @Test
    void skillPreviewReturnsTheExactAuthorizedRelease() throws Exception {
        var service = skillService();
        assertThat(service.get(context(), 100L, 200L).content().body()).isEqualTo("Internal guide");
    }

    @Test
    void contentReadRejectsAContextWithoutARealSession() throws Exception {
        assertThatThrownBy(() -> skillService().get(context().withSessionId(null), 100L, 200L))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("sessionId");
    }

    @Test
    void approvalPreviewReturnsOnlyApprovedArgumentFields() throws Exception {
        var scope = new AgentRuntimeScope(11L, 22L);
        var approvals = mock(AgentApprovalRepository.class);
        var runs = mock(AgentRunRepository.class);
        var threads = mock(AgentThreadRepository.class);
        var tools = mock(AgentToolCallRepository.class);
        var capabilities = mock(AgentCapabilityRepository.class);
        var payloadCodec = mock(AgentPayloadCodec.class);
        var payload = new AgentStoredPayload("{}", HASH);
        var approval = AgentApproval.create(700L, scope, 600L, 400L, 500L, 300L,
                AgentApprovalMode.SINGLE, AgentCapabilityRiskLevel.REVERSIBLE_WRITE, payload,
                new AgentPayloadDigest(HASH), NOW.plusSeconds(60), NOW.minusSeconds(1));
        when(approvals.findById(scope, 700L)).thenReturn(Optional.of(approval));
        when(approvals.findDecisions(scope, 700L)).thenReturn(List.of());
        var run = mock(AgentRun.class);
        when(run.id()).thenReturn(600L);
        when(run.threadId()).thenReturn(100L);
        when(runs.findById(scope, 600L)).thenReturn(Optional.of(run));
        when(threads.findById(scope, 100L)).thenReturn(Optional.of(AgentThread.create(100L, scope,
                200L, 300L, PrincipalType.SYS_USER, 502L, AuthenticationMethod.BEARER, "thread", HASH, NOW)));
        var tool = mock(AgentToolCall.class);
        when(tool.runId()).thenReturn(600L);
        when(tool.stepId()).thenReturn(400L);
        when(tool.approvalId()).thenReturn(700L);
        when(tool.capabilityVersionId()).thenReturn(200L);
        var ref = AgentCapabilityRef.of("record.update", 1);
        when(tool.capabilityRef()).thenReturn(ref);
        when(tools.findById(scope, 500L)).thenReturn(Optional.of(tool));
        var capability = mock(AgentCapabilityVersion.class);
        when(capability.ref()).thenReturn(ref);
        when(capability.inputSchema()).thenReturn(JSON.readTree("""
                {"type":"object","properties":{"target":{"type":"string","x-saasforge-approval-preview":true}}}
                """));
        when(capabilities.findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(22L, 11L)), 200L)).thenReturn(Optional.of(capability));
        when(payloadCodec.decode(any(), any())).thenReturn(JSON.createObjectNode().put("target", "record-17"));
        var service = new AgentApprovalPreviewService(approvals, runs, tools, threads, capabilities, payloadCodec, Clock.fixed(NOW, ZoneOffset.UTC));
        assertThat(service.get(context(), 700L).arguments().path("target").asText()).isEqualTo("record-17");
    }

    private AgentSkillContentQueryService skillService() throws Exception {
        var scope = MetadataOwner.tenant(22L, 11L);
        var definitions = mock(AgentSkillDefinitionRepository.class);
        var releases = mock(AgentSkillReleaseRepository.class);
        var definition = AgentSkillDefinition.create(100L, scope, "guide", "Guide", null, PrincipalType.SYS_USER, 501L, NOW);
        var release = AgentSkillRelease.stage(200L, scope, 100L, 1,
                new AgentSkillContent("Internal guide", JSON.createArrayNode(), JSON.createObjectNode()),
                List.of(), List.of(), "stage", HASH, PrincipalType.SYS_USER, 501L, NOW);
        when(definitions.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), 100L)).thenReturn(Optional.of(definition));
        when(releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), 200L)).thenReturn(Optional.of(release));
        return new AgentSkillContentQueryService(definitions, releases);
    }

    private static SecurityContext context() {
        return new SecurityContext(new TenantContext(11L, "admin", "ADMIN", "Admin", 1L),
                new AppContext(22L, "app", "App", 1L), Set.of(11L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Admin", "INTERNAL"), Set.of(),
                Set.of("agent:skill:read", "agent:approval:read"), List.of(), null, Set.of(), Set.of(),
                "trace-preview", AuthenticationMethod.BEARER, 9901L);
    }
}
