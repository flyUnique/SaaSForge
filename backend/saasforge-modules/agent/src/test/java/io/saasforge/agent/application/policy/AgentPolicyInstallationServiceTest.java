package io.saasforge.agent.application.policy;

import io.saasforge.agent.core.scope.AgentMetadataLookup;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.policy.AgentPolicyTarget;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.agent.core.policy.PlatformHardPolicy;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentPolicyInstallationServiceTest {
    static java.util.stream.Stream<NativeMetadataOwner> owners() {
        return java.util.stream.Stream.of(new NativeMetadataOwner(MetadataScope.APP,21L,null),new NativeMetadataOwner(MetadataScope.TENANT,21L,12L),
                new NativeMetadataOwner(MetadataScope.APP,22L,null),new NativeMetadataOwner(MetadataScope.TENANT,22L,12L));
    }
    @ParameterizedTest @MethodSource("owners")
    void preparationIsPureAndKeepsExplicitOwnerAndFullPolicy(NativeMetadataOwner owner) {
        var repository=mock(AgentPolicyRepository.class);var authority=mock(MetadataOwnerAuthorizationPort.class);var journal=mock(NativeInstallationJournal.class);
        when(repository.pageExactHistory(any(),any(),anyString(),anyInt(),anyInt())).thenReturn(List.of());
        when(authority.requireAllowed(any(),any(),anyString())).thenAnswer(call->new MetadataOwnerAuthorizationPort.Authorization(call.getArgument(1),
                owner.tenantId()==null?null:"target",true));
        var service=new AgentPolicyInstallationService(repository,mock(AgentReleaseRepository.class),mock(AgentCapabilityRepository.class),hardPolicy(),authority,
                journal,Clock.fixed(Instant.EPOCH,ZoneOffset.UTC));
        var original=context(owner.appId());var target=owner.tenantId()==null?AgentPolicyTarget.forApp():AgentPolicyTarget.forTenant();
        var definition=new AgentPolicyInstallationService.Definition(io.saasforge.agent.core.policy.AgentPolicyCodes.RUNTIME,target,content(6));
        var prepared=service.prepare(original,owner,new NativeInstallationReference(900L,1,"a".repeat(64)),definition);
        assertThat(prepared.owner()).isEqualTo(owner);assertThat(prepared.definition()).isEqualTo(definition);
        assertThat(prepared.entryAppId()).isEqualTo(original.appId());assertThat(prepared.operationTenantId()).isEqualTo(11L);
        assertThat(prepared.baselineDigest()).matches("[0-9a-f]{64}");
        verify(repository,never()).insert(any());verify(journal,never()).append(any(),any());
        assertThatThrownBy(()->service.prepare(original,owner,new NativeInstallationReference(901L,1,"b".repeat(64)),
                new AgentPolicyInstallationService.Definition(io.saasforge.agent.core.policy.AgentPolicyCodes.RUNTIME,target,content(9)))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(()->service.prepare(original,new NativeMetadataOwner(owner.scope(),owner.appId()+1,owner.tenantId()),
                new NativeInstallationReference(902L,1,"c".repeat(64)),definition)).isInstanceOf(RuntimeException.class);
    }
    @org.junit.jupiter.api.Test
    void rejectsPolicyCodesThatRuntimeNeverReads() {
        assertThatThrownBy(() -> new AgentPolicyInstallationService.Definition("runtime", AgentPolicyTarget.forApp(), content(6)))
                .isInstanceOf(RuntimeException.class);
    }
    @ParameterizedTest @MethodSource("owners")
    void releaseTargetUsesFullNativeFactsAndHistoricalReadsAllowRetiredTargets(NativeMetadataOwner owner) {
        var policies = mock(AgentPolicyRepository.class);
        var releases = mock(AgentReleaseRepository.class);
        var authority = mock(MetadataOwnerAuthorizationPort.class);
        when(policies.pageExactHistory(any(), any(), anyString(), anyInt(), anyInt())).thenReturn(List.of());
        when(authority.requireAllowed(any(), any(), anyString())).thenAnswer(call ->
                new MetadataOwnerAuthorizationPort.Authorization(call.getArgument(1), owner.tenantId() == null ? null : "target", true));
        var service = new AgentPolicyInstallationService(policies, releases, mock(AgentCapabilityRepository.class),
                hardPolicy(), authority, mock(NativeInstallationJournal.class),
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId());
        var content = new io.saasforge.agent.core.definition.AgentReleaseContent(
                io.saasforge.agent.core.definition.AgentExecutionMode.AGENT_LOOP, "planner-safe",
                Set.of("MULTI_MESSAGE"), "Full instruction",
                io.saasforge.agent.core.thread.AgentDataClassification.INTERNAL,
                io.saasforge.agent.core.thread.AgentDataClassification.INTERNAL,
                new tools.jackson.databind.json.JsonMapper().createObjectNode().put("type", "object"),
                new AgentRetentionPolicy(Duration.ofDays(7), Duration.ofDays(7), Duration.ofDays(7), Duration.ofDays(7)),
                new AgentTimingPolicy(Duration.ofMinutes(5)), Set.of("agent-runtime"), Set.of(PrincipalType.SYS_USER),
                Set.of(io.saasforge.security.AuthenticationMethod.BEARER), 4, 8, 1, 300_000L, 16_000L, 2_000L,
                65_536L, AgentCapabilityRiskLevel.READ_ONLY, AgentApprovalMode.NONE,
                java.util.Map.of("temperature", new java.math.BigDecimal("0.123456789123456789")),
                io.saasforge.agent.core.definition.AgentConversationExperience.empty());
        var active = io.saasforge.agent.core.definition.AgentRelease.stage(300L, scope, 200L, 1,
                content, List.of(), List.of(), "native-release", "a".repeat(64), 1L, Instant.EPOCH)
                .activate(1L, Instant.EPOCH.plusSeconds(1));
        when(releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), active.id())).thenReturn(java.util.Optional.of(active));
        var definition = new AgentPolicyInstallationService.Definition("RUNTIME",
                io.saasforge.agent.core.policy.AgentPolicyTarget.forAgentRelease(active.id()), content(6));
        var before = service.inspect(context(owner.appId()), owner, definition);
        assertThat(before.targetDigest()).matches("[0-9a-f]{64}");
        service.prepare(context(owner.appId()), owner, new NativeInstallationReference(900L, 1, "a".repeat(64)), definition);
        when(releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), active.id())).thenReturn(java.util.Optional.of(active.retire(1L, Instant.EPOCH.plusSeconds(2))));
        assertThat(service.inspect(context(owner.appId()), owner, definition).targetDigest()).isNotEqualTo(before.targetDigest());
        assertThatThrownBy(() -> service.prepare(context(owner.appId()), owner,
                new NativeInstallationReference(900L, 1, "a".repeat(64)), definition)).isInstanceOf(RuntimeException.class);
    }
    static SecurityContext context(long app) {
        return new SecurityContext(new TenantContext(11L,"operations","PLATFORM","Operations",1L),new AppContext(app,"app"+app,"App",1L),
                new SecurityActor(PrincipalType.SYS_USER,1L,"operator","PLATFORM"),Set.of("SUPER_ADMIN"),
                Set.of("agent:policy:read","agent:policy:manage"),List.of(),"policy-installation").withSessionId(77L);
    }
    static PlatformHardPolicy hardPolicy() {
        return new PlatformHardPolicy(true,8,10,3,600_000L,128_000L,16_000L,1_048_576L,
                new AgentRetentionPolicy(Duration.ofDays(30),Duration.ofDays(30),Duration.ofDays(30),Duration.ofDays(30)),
                new AgentTimingPolicy(Duration.ofMinutes(15)),AgentCapabilityRiskLevel.REVERSIBLE_WRITE,AgentApprovalMode.SINGLE);
    }
    static AgentPolicyContent content(int turns) {
        return new AgentPolicyContent(true,turns,8,2,300_000L,64_000L,8_000L,524_288L,AgentCapabilityRiskLevel.BUSINESS_MUTATION,AgentApprovalMode.DUAL);
    }
}
