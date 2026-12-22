package io.saasforge.agent.application.approval;

import io.saasforge.agent.core.scope.AgentMetadataLookup;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApproval;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.run.AgentToolCall;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.error.ApplicationException;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgentApprovalPreviewServiceTest {
    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(11L, 22L);
    private static final Instant NOW = Instant.parse("2026-09-08T01:00:00Z");
    private static final String HASH = "a".repeat(64);
    private final AgentApprovalRepository approvals = mock(AgentApprovalRepository.class);
    private final AgentRunRepository runs = mock(AgentRunRepository.class);
    private final AgentToolCallRepository tools = mock(AgentToolCallRepository.class);
    private final AgentThreadRepository threads = mock(AgentThreadRepository.class);
    private final AgentCapabilityRepository capabilities = mock(AgentCapabilityRepository.class);
    private final AgentPayloadCodec payloadCodec = mock(AgentPayloadCodec.class);
    private final AgentApprovalPreviewService service = new AgentApprovalPreviewService(
            approvals, runs, tools, threads, capabilities, payloadCodec, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void exposesOnlySchemaApprovedArgumentsForTheTrustedCaller() throws Exception {
        seed(false);
        var result = service.get(context(22L, 11L, 602L, true), 7001L);
        assertThat(result.arguments().path("target").asText()).isEqualTo("record-17");
        assertThat(result.arguments().toString()).doesNotContain("private-notes");
        assertThat(result.canDecide()).isTrue();
        assertThat(result.requesterId()).isEqualTo(601L);

        assertThat(service.get(context(22L, 11L, 601L, true), 7001L).decisionUnavailableReason())
                .isEqualTo("AGENT_APPROVAL_SELF_DECISION_FORBIDDEN");
        assertThat(service.get(context(22L, 11L, 603L, false), 7001L).canDecide()).isFalse();
    }

    @Test
    void deniesOtherAppsAndTenantsBeforeDecodingAndRequiresReadPermission() throws Exception {
        seed(false);
        assertThatThrownBy(() -> service.get(context(23L, 11L, 602L, true), 7001L))
                .isInstanceOf(AgentMetadataNotFoundException.class);
        assertThatThrownBy(() -> service.get(context(22L, 12L, 602L, true), 7001L))
                .isInstanceOf(AgentMetadataNotFoundException.class);
        var forbidden = mock(SecurityContext.class);
        assertThatThrownBy(() -> service.get(forbidden, 7001L)).isInstanceOf(ApplicationException.class);
        verifyNoInteractions(payloadCodec);
    }

    @Test
    void exposesTruncationAsSeparateMetadataForTheDecisionInterface() throws Exception {
        seed(false);
        when(payloadCodec.decode(any(), any())).thenReturn(new tools.jackson.databind.json.JsonMapper().createObjectNode()
                .put("target", "x".repeat(500)));
        assertThat(service.get(context(22L, 11L, 602L, true), 7001L).previewTruncated()).isTrue();
    }

    @Test
    void redactedPayloadReturnsUnavailableWithoutDecoding() throws Exception {
        seed(true);
        var preview = service.get(context(22L, 11L, 602L, true), 7001L);
        assertThat(preview.argumentsAvailable()).isFalse();
        assertThat(preview.arguments().isEmpty()).isTrue();
        verifyNoInteractions(payloadCodec);
    }

    private void seed(boolean redacted) throws Exception {
        var payload = redacted ? AgentStoredPayload.redacted(HASH, NOW)
                : new AgentStoredPayload("{}", HASH);
        var approval = AgentApproval.create(7001L, SCOPE, 6001L, 4001L, 5001L, 3001L,
                AgentApprovalMode.SINGLE, AgentCapabilityRiskLevel.REVERSIBLE_WRITE, payload,
                new AgentPayloadDigest(HASH), NOW.plusSeconds(60), NOW.minusSeconds(30));
        when(approvals.findById(SCOPE, 7001L)).thenReturn(Optional.of(approval));
        when(approvals.findDecisions(SCOPE, 7001L)).thenReturn(List.of());
        var run = mock(AgentRun.class);
        when(run.id()).thenReturn(6001L);
        when(run.threadId()).thenReturn(1001L);
        when(threads.findById(SCOPE, 1001L)).thenReturn(Optional.of(AgentThread.create(1001L, SCOPE,
                2001L, 3001L, PrincipalType.SYS_USER, 601L, AuthenticationMethod.BEARER, "thread-idem", HASH, NOW)));
        when(run.identitySnapshot()).thenReturn(new AgentRunIdentitySnapshot(22L, "app", "App", 1L, 11L,
                PrincipalType.SYS_USER, 501L, AuthenticationMethod.BEARER, 9001L, "trace", HASH, HASH, HASH, HASH));
        when(runs.findById(SCOPE, 6001L)).thenReturn(Optional.of(run));
        var tool = mock(AgentToolCall.class);
        when(tool.runId()).thenReturn(6001L);
        when(tool.stepId()).thenReturn(4001L);
        when(tool.approvalId()).thenReturn(7001L);
        when(tool.capabilityVersionId()).thenReturn(2001L);
        when(tool.capabilityRef()).thenReturn(AgentCapabilityRef.of("record.update", 1));
        when(tools.findById(SCOPE, 5001L)).thenReturn(Optional.of(tool));
        var capability = mock(AgentCapabilityVersion.class);
        when(capability.ref()).thenReturn(AgentCapabilityRef.of("record.update", 1));
        var json = new tools.jackson.databind.json.JsonMapper();
        when(capability.inputSchema()).thenReturn(json.readTree("""
                {"type":"object","properties":{"target":{"type":"string","x-saasforge-approval-preview":true},
                 "notes":{"type":"string"}}}
                """));
        when(capabilities.findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(22L, 11L)), 2001L))
                .thenReturn(Optional.of(capability));
        if (!redacted) {
            when(payloadCodec.decode(any(), any())).thenReturn(json.readTree(
                    "{\"target\":\"record-17\",\"notes\":\"private-notes\"}"));
        }
    }

    private static SecurityContext context(Long appId, Long tenantId, Long actor, boolean decide) {
        return new SecurityContext(new TenantContext(tenantId, "tenant", "COMPANY", "Tenant", 1L),
                new AppContext(appId, "app", "App", 1L), Set.of(tenantId),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, actor, "Approver", "INTERNAL"), Set.of("OPS"),
                decide ? Set.of("agent:approval:read", "agent:approval:decide") : Set.of("agent:approval:read"),
                List.of(), null, Set.of(), Set.of(), "trace-preview", AuthenticationMethod.BEARER, 9001L);
    }
}
