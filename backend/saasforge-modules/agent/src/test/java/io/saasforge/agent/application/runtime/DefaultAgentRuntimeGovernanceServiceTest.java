package io.saasforge.agent.application.runtime;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import static org.assertj.core.api.Assertions.assertThat;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.budget.AgentBudgetReservation;
import io.saasforge.agent.core.budget.AgentBudgetReservationStatus;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.agent.core.budget.AgentUsageLedgerEntry;
import io.saasforge.agent.core.capability.AgentCapability;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.context.AgentContextItem;
import io.saasforge.agent.core.context.AgentContextReduction;
import io.saasforge.agent.core.context.AgentContextRole;
import io.saasforge.agent.core.context.AgentContextSource;
import io.saasforge.agent.core.context.AgentContextTrustLevel;
import io.saasforge.agent.core.definition.AgentExecutionMode;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentRunStep;
import io.saasforge.agent.core.run.AgentRunStepStatus;
import io.saasforge.agent.core.run.AgentRunStepType;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.governance.AgentBudgetRepository;
import io.saasforge.agent.port.governance.AgentUsageAggregateQuery;
import io.saasforge.agent.port.governance.AgentUsageAggregateRow;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.runtime.ReleaseAgentModelTurnCommand;
import io.saasforge.agent.port.runtime.SettleAgentModelTurnCommand;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

class DefaultAgentRuntimeGovernanceServiceTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Long APP_ID = 22L;
    private static final Long TENANT_ID = 11L;
    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(TENANT_ID, APP_ID);
    private static final MetadataOwner METADATA_SCOPE =
            MetadataOwner.tenant(APP_ID, TENANT_ID);
    private static final Long RUN_ID = 1001L;
    private static final Long STEP_ID = 2001L;
    private static final AgentCapabilityRef READ_REF =
            AgentCapabilityRef.of("platform.todo.list-own-open", 1);
    private static final AgentCapabilityRef WRITE_REF =
            AgentCapabilityRef.of("platform.todo.create", 1);
    private static final String HASH = "a".repeat(64);
    private static final Instant NOW = Instant.parse("2026-08-27T04:10:00Z");

    static io.saasforge.agent.config.AgentProperties enabledProperties() {
        var properties = new io.saasforge.agent.config.AgentProperties();
        properties.getPlatformHardPolicy().setExecutionEnabled(true);
        return properties;
    }

    @Test
    void versionScopedPoliciesRemainIsolatedAcrossApps() {
        Fixture fixture = Fixture.create();
        var policies =
                org.mockito.Mockito.mock(
                        io.saasforge.agent.port.metadata.AgentPolicyRepository.class);
        var resolver = new EffectiveAgentPolicyResolver(policies, enabledProperties());
        var capability = capabilityVersion(7001L, READ_REF, Set.of("agent:todo:read"));
        assertThat(capability.capabilityId()).isEqualTo(6001L);
        var disabled =
                new io.saasforge.agent.core.policy.AgentPolicy(
                        901L,
                        METADATA_SCOPE,
                        io.saasforge.agent.core.policy.AgentPolicyTarget.forCapability(
                                capability.id()),
                        "RUNTIME",
                        1,
                        new io.saasforge.agent.core.policy.AgentPolicyContent(
                                false,
                                4,
                                4,
                                1,
                                60000,
                                100,
                                10,
                                512,
                                AgentCapabilityRiskLevel.READ_ONLY,
                                AgentApprovalMode.NONE),
                        HASH,
                        io.saasforge.agent.core.policy.AgentPolicyStatus.ACTIVE,
                        501L,
                        NOW,
                        501L,
                        NOW,
                        null,
                        null,
                        0);
        org.mockito.Mockito.when(
                        policies.findVisibleActiveByTarget(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(METADATA_SCOPE),
                                io.saasforge.agent.core.policy.AgentPolicyScope.CAPABILITY,
                                capability.id(),
                                "RUNTIME"))
                .thenReturn(Optional.of(disabled));
        var otherMetadata = MetadataOwner.tenant(23L, TENANT_ID);
        var otherCapability =
                org.mockito.Mockito.spy(
                        capabilityVersion(7101L, READ_REF, Set.of("agent:todo:read")));
        org.mockito.Mockito.when(otherCapability.scope()).thenReturn(otherMetadata);
        var otherRelease = org.mockito.Mockito.spy(release(List.of()));
        org.mockito.Mockito.when(otherRelease.scope()).thenReturn(otherMetadata);
        var stricter =
                new io.saasforge.agent.core.policy.AgentPolicy(
                        902L,
                        otherMetadata,
                        io.saasforge.agent.core.policy.AgentPolicyTarget.forCapability(
                                otherCapability.id()),
                        "RUNTIME",
                        1,
                        new io.saasforge.agent.core.policy.AgentPolicyContent(
                                true,
                                4,
                                1,
                                1,
                                60000,
                                100,
                                10,
                                512,
                                AgentCapabilityRiskLevel.BUSINESS_MUTATION,
                                AgentApprovalMode.DUAL),
                        HASH,
                        io.saasforge.agent.core.policy.AgentPolicyStatus.ACTIVE,
                        501L,
                        NOW,
                        501L,
                        NOW,
                        null,
                        null,
                        0);
        org.mockito.Mockito.when(
                        policies.findVisibleActiveByTarget(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(otherMetadata),
                                io.saasforge.agent.core.policy.AgentPolicyScope.CAPABILITY,
                                otherCapability.id(),
                                "RUNTIME"))
                .thenReturn(Optional.of(stricter));
        assertThat(resolver.resolve(SCOPE, release(List.of()), capability).executionEnabled())
                .isFalse();
        var otherEffective =
                resolver.resolve(
                        new AgentRuntimeScope(TENANT_ID, 23L), otherRelease, otherCapability);
        assertThat(otherEffective.executionEnabled()).isTrue();
        assertThat(otherEffective.minimumApprovalMode()).isEqualTo(AgentApprovalMode.DUAL);
        assertThat(otherEffective.minimumRiskLevel())
                .isEqualTo(AgentCapabilityRiskLevel.BUSINESS_MUTATION);
        assertThat(otherEffective.maxToolCalls()).isEqualTo(1);
    }

    @Test
    void finalOnlyAdmissionRejectsExistingUncertaintyButAllowsItsOrdinaryReservedRetries() {
        Fixture fixture = Fixture.create();
        fixture.reserve("dispatch-turn");
        var admission =
                new ReleaseAgentModelTurnCommand(
                        securityContext(Set.of()),
                        SCOPE,
                        RUN_ID,
                        STEP_ID,
                        "dispatch-turn",
                        "AI_USAGE_UNKNOWN",
                        "dispatch");
        assertThat(fixture.service.admitModelTurnDispatch(admission, false)).isTrue();
        assertThat(fixture.service.admitModelTurnDispatch(admission, false)).isTrue();
        assertThat(fixture.budgets.reservations)
                .allMatch(r -> r.status().name().equals("RESERVED"));
        assertThat(fixture.service.admitModelTurnDispatch(admission, true)).isTrue();
        assertThat(fixture.service.admitModelTurnDispatch(admission, false)).isFalse();
        assertThat(fixture.service.admitModelTurnDispatch(admission, true)).isFalse();
        fixture.service.releaseModelTurn(admission);
        assertThat(fixture.budgets.reservations)
                .allMatch(r -> r.status().name().equals("UNCERTAIN"));
        assertThat(fixture.budgets.usage).isEmpty();
    }

    @Test
    void uncertainStreamingReservationSurvivesReleaseAndCannotBeRearmed() {
        Fixture fixture = Fixture.create();
        fixture.reserve("stream-turn");
        var hold =
                new ReleaseAgentModelTurnCommand(
                        securityContext(Set.of()),
                        SCOPE,
                        RUN_ID,
                        STEP_ID,
                        "stream-turn",
                        "AI_USAGE_UNKNOWN",
                        "stream-hold");
        fixture.service.holdUncertainModelTurn(hold);
        fixture.service.releaseModelTurn(hold);
        assertThat(fixture.budgets.reservations)
                .allMatch(r -> r.status().name().equals("UNCERTAIN"));
        assertThat(fixture.budgets.usage).isEmpty();
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> fixture.budgets.reservations.getFirst().renew(BigDecimal.ONE))
                .isInstanceOf(IllegalStateException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> fixture.service.holdUncertainModelTurn(hold))
                .isInstanceOf(AgentRuntimePolicyException.class);
        fixture.service.settleModelTurn(
                new SettleAgentModelTurnCommand(
                        securityContext(Set.of()),
                        SCOPE,
                        RUN_ID,
                        STEP_ID,
                        "stream-turn",
                        9001L,
                        new AgentUsageDelta(Map.of(AgentBudgetUnit.MODEL_TURN, BigDecimal.ONE)),
                        "stream-use",
                        Set.of(AgentBudgetUnit.MODEL_TURN)));
        assertThat(
                        fixture.budgets.reservations.stream()
                                .filter(r -> r.budgetUnit() == AgentBudgetUnit.INPUT_TOKEN))
                .allMatch(r -> r.status().name().equals("UNCERTAIN"));
        assertThat(fixture.budgets.usage)
                .singleElement()
                .satisfies(
                        entry ->
                                assertThat(entry.budgetUnit())
                                        .isEqualTo(AgentBudgetUnit.MODEL_TURN));
        var known =
                new SettleAgentModelTurnCommand(
                        securityContext(Set.of()),
                        SCOPE,
                        RUN_ID,
                        STEP_ID,
                        "stream-turn",
                        9001L,
                        new AgentUsageDelta(
                                Map.of(
                                        AgentBudgetUnit.INPUT_TOKEN,
                                        BigDecimal.TEN,
                                        AgentBudgetUnit.OUTPUT_TOKEN,
                                        BigDecimal.ONE)),
                        "stream-use",
                        Set.of(AgentBudgetUnit.INPUT_TOKEN, AgentBudgetUnit.OUTPUT_TOKEN));
        fixture.service.settleModelTurn(known);
        fixture.service.settleModelTurn(known);
        fixture.service.settleModelTurn(
                new SettleAgentModelTurnCommand(
                        securityContext(Set.of()),
                        SCOPE,
                        RUN_ID,
                        STEP_ID,
                        "stream-turn",
                        9001L,
                        AgentUsageDelta.empty(),
                        "stream-use",
                        Set.of(AgentBudgetUnit.OUTPUT_BYTE)));
        assertThat(
                        fixture.budgets.reservations.stream()
                                .filter(r -> r.budgetUnit() == AgentBudgetUnit.OUTPUT_BYTE))
                .allMatch(
                        r ->
                                r.status() == AgentBudgetReservationStatus.SETTLED
                                        && r.consumedAmount().signum() == 0);
        assertThat(fixture.budgets.usage).hasSize(3);
        assertThat(
                        fixture.budgets.reservations.stream()
                                .filter(r -> r.budgetUnit() == AgentBudgetUnit.INPUT_TOKEN)
                                .findFirst()
                                .orElseThrow()
                                .consumedAmount())
                .isEqualByComparingTo(BigDecimal.TEN);
    }

    @Test
    void policiesAreIntersectedAndDynamicallyReloadedForTheSameTenantInTwoApps() {
        var policies =
                org.mockito.Mockito.mock(
                        io.saasforge.agent.port.metadata.AgentPolicyRepository.class);
        var resolver = new EffectiveAgentPolicyResolver(policies, enabledProperties());
        var disabled =
                new io.saasforge.agent.core.policy.AgentPolicy(
                        901L,
                        METADATA_SCOPE,
                        io.saasforge.agent.core.policy.AgentPolicyTarget.forTenant(),
                        "RUNTIME",
                        1,
                        new io.saasforge.agent.core.policy.AgentPolicyContent(
                                false,
                                2,
                                2,
                                1,
                                1000,
                                50,
                                5,
                                100,
                                AgentCapabilityRiskLevel.BUSINESS_MUTATION,
                                AgentApprovalMode.DUAL),
                        HASH,
                        io.saasforge.agent.core.policy.AgentPolicyStatus.ACTIVE,
                        501L,
                        NOW,
                        501L,
                        NOW,
                        null,
                        null,
                        0);
        org.mockito.Mockito.when(
                        policies.findVisibleActiveByTarget(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(METADATA_SCOPE),
                                io.saasforge.agent.core.policy.AgentPolicyScope.TENANT,
                                null,
                                "RUNTIME"))
                .thenReturn(Optional.of(disabled));
        var effective = resolver.resolve(SCOPE, release(List.of()), null);
        assertThat(effective.executionEnabled()).isFalse();
        assertThat(effective.maxOutputTokens()).isEqualTo(5);
        assertThat(effective.minimumApprovalMode()).isEqualTo(AgentApprovalMode.DUAL);
        org.mockito.Mockito.when(
                        policies.findVisibleActiveByTarget(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(METADATA_SCOPE),
                                io.saasforge.agent.core.policy.AgentPolicyScope.TENANT,
                                null,
                                "RUNTIME"))
                .thenReturn(Optional.empty());
        assertThat(resolver.resolve(SCOPE, release(List.of()), null).executionEnabled()).isTrue();
        org.mockito.Mockito.when(
                        policies.findVisibleActiveByTarget(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(METADATA_SCOPE),
                                io.saasforge.agent.core.policy.AgentPolicyScope.TENANT,
                                null,
                                "RUNTIME"))
                .thenReturn(Optional.of(disabled));
        var otherRelease = org.mockito.Mockito.mock(AgentRelease.class);
        org.mockito.Mockito.when(otherRelease.id()).thenReturn(6001L);
        org.mockito.Mockito.when(otherRelease.scope())
                .thenReturn(MetadataOwner.tenant(23L, TENANT_ID));
        org.mockito.Mockito.when(otherRelease.content()).thenReturn(release(List.of()).content());
        assertThat(
                        resolver.resolve(new AgentRuntimeScope(TENANT_ID, 23L), otherRelease, null)
                                .maxOutputTokens())
                .isEqualTo(10);
    }

    @Test
    void settleModelTurnSettlesReservationsWritesUsageAndReportsOverrunsIdempotently() {
        Fixture fixture = Fixture.create();
        fixture.capabilities.insertVersion(
                capabilityVersion(7001L, READ_REF, Set.of("agent:todo:read")));
        fixture.reserve("agent-run:22:1001:model:2001");
        Map<AgentBudgetUnit, BigDecimal> amounts = new EnumMap<>(AgentBudgetUnit.class);
        amounts.put(AgentBudgetUnit.MODEL_TURN, BigDecimal.ONE);
        amounts.put(AgentBudgetUnit.INPUT_TOKEN, BigDecimal.valueOf(20));
        amounts.put(AgentBudgetUnit.OUTPUT_TOKEN, BigDecimal.valueOf(15));

        var settlement =
                fixture.service.settleModelTurn(
                        new SettleAgentModelTurnCommand(
                                securityContext(Set.of("agent:todo:read")),
                                SCOPE,
                                RUN_ID,
                                STEP_ID,
                                "agent-run:22:1001:model:2001",
                                9001L,
                                new AgentUsageDelta(amounts),
                                "agent-run:22:1001:model:2001:invocation:9001"));
        var repeated =
                fixture.service.settleModelTurn(
                        new SettleAgentModelTurnCommand(
                                securityContext(Set.of("agent:todo:read")),
                                SCOPE,
                                RUN_ID,
                                STEP_ID,
                                "agent-run:22:1001:model:2001",
                                9001L,
                                new AgentUsageDelta(amounts),
                                "agent-run:22:1001:model:2001:invocation:9001"));

        assertThat(settlement.overrunUnits()).containsExactly(AgentBudgetUnit.OUTPUT_TOKEN);
        assertThat(repeated.overrunUnits()).containsExactly(AgentBudgetUnit.OUTPUT_TOKEN);
        assertThat(fixture.budgets.reservations)
                .allMatch(
                        reservation ->
                                reservation.status() == AgentBudgetReservationStatus.SETTLED);
        assertThat(fixture.budgets.usage).hasSize(3);
        assertThat(fixture.budgets.usage)
                .extracting(AgentUsageLedgerEntry::budgetUnit)
                .containsExactlyInAnyOrder(
                        AgentBudgetUnit.MODEL_TURN,
                        AgentBudgetUnit.INPUT_TOKEN,
                        AgentBudgetUnit.OUTPUT_TOKEN);
    }

    @Test
    void releaseModelTurnReleasesOnlyStillReservedReservations() {
        Fixture fixture = Fixture.create();
        fixture.capabilities.insertVersion(
                capabilityVersion(7001L, READ_REF, Set.of("agent:todo:read")));
        fixture.reserve("agent-run:22:1001:model:2001");

        fixture.service.releaseModelTurn(
                new ReleaseAgentModelTurnCommand(
                        securityContext(Set.of("agent:todo:read")),
                        SCOPE,
                        RUN_ID,
                        STEP_ID,
                        "agent-run:22:1001:model:2001",
                        "AGENT_MODEL_RETRYABLE",
                        "agent-run:22:1001:model:2001:release"));
        fixture.service.releaseModelTurn(
                new ReleaseAgentModelTurnCommand(
                        securityContext(Set.of("agent:todo:read")),
                        SCOPE,
                        RUN_ID,
                        STEP_ID,
                        "agent-run:22:1001:model:2001",
                        "AGENT_MODEL_RETRYABLE",
                        "agent-run:22:1001:model:2001:release"));

        assertThat(fixture.budgets.reservations)
                .allMatch(
                        reservation ->
                                reservation.status() == AgentBudgetReservationStatus.RELEASED);
        assertThat(fixture.budgets.usage).isEmpty();
    }

    private static AgentContextItem contextItem(
            String key,
            AgentContextRole role,
            String content,
            long orderKey,
            Long toolCallId,
            String toolName) {
        return contextItem(
                key,
                role == AgentContextRole.TOOL
                        ? AgentContextSource.TOOL_RESULT
                        : AgentContextSource.THREAD_MESSAGE,
                role,
                content,
                orderKey,
                toolCallId,
                toolName);
    }

    private static AgentContextItem contextItem(
            String key,
            AgentContextSource source,
            AgentContextRole role,
            String content,
            long orderKey,
            Long toolCallId,
            String toolName) {
        return new AgentContextItem(
                key,
                source,
                trustLevel(source, role),
                AgentDataClassification.INTERNAL,
                AgentContextReduction.FULL,
                role,
                content,
                HASH,
                null,
                toolCallId,
                toolName,
                orderKey);
    }

    private static AgentContextTrustLevel trustLevel(
            AgentContextSource source, AgentContextRole role) {
        if (role == AgentContextRole.TOOL) {
            return AgentContextTrustLevel.TOOL_RESULT_UNTRUSTED;
        }
        if (source == AgentContextSource.SYSTEM_INSTRUCTION
                || source == AgentContextSource.SKILL_RELEASE) {
            return AgentContextTrustLevel.RELEASE_PUBLISHED;
        }
        if (role == AgentContextRole.ASSISTANT) {
            return AgentContextTrustLevel.ASSISTANT_OUTPUT;
        }
        return AgentContextTrustLevel.USER_INPUT;
    }

    static AgentRun run() {
        return AgentRun.rehydrate(
                RUN_ID,
                SCOPE,
                5001L,
                6001L,
                4001L,
                3001L,
                "run-key",
                HASH,
                AgentRunStatus.RUNNING,
                snapshot(),
                NOW,
                NOW.plusSeconds(600),
                NOW,
                null,
                null,
                null,
                0L,
                0L);
    }

    private static AgentRunStep modelStep() {
        return AgentRunStep.rehydrate(
                STEP_ID,
                SCOPE,
                RUN_ID,
                1,
                AgentRunStepType.MODEL,
                AgentRunStepStatus.RUNNING,
                "agent-run:22:1001:model:2001",
                NOW,
                NOW,
                null,
                null,
                0L);
    }

    private static AgentRunIdentitySnapshot snapshot() {
        return new AgentRunIdentitySnapshot(
                APP_ID,
                "platform",
                "Platform Console",
                1L,
                TENANT_ID,
                PrincipalType.SYS_USER,
                501L,
                AuthenticationMethod.BEARER,
                9001L,
                "trace-1",
                HASH,
                HASH,
                HASH,
                HASH);
    }

    static AgentRelease release(List<AgentReleaseCapabilityBinding> bindings) {
        return AgentRelease.rehydrate(
                6001L,
                METADATA_SCOPE,
                5001L,
                1,
                AgentReleaseStatus.ACTIVE,
                new AgentReleaseContent(
                        AgentExecutionMode.AGENT_LOOP,
                        "agent-default",
                        Set.of(AiProviderCapability.MULTI_MESSAGE),
                        "Be precise.",
                        AgentDataClassification.CONFIDENTIAL,
                        AgentDataClassification.INTERNAL,
                        OBJECT_MAPPER
                                .createObjectNode()
                                .put("type", "object")
                                .set("properties", OBJECT_MAPPER.createObjectNode()),
                        new AgentRetentionPolicy(
                                Duration.ofDays(30),
                                Duration.ofDays(7),
                                Duration.ofDays(7),
                                Duration.ofDays(7)),
                        new AgentTimingPolicy(Duration.ofMinutes(10)),
                        Set.of("agent"),
                        Set.of(PrincipalType.SYS_USER),
                        Set.of(AuthenticationMethod.BEARER),
                        4,
                        4,
                        1,
                        60_000L,
                        100L,
                        10L,
                        512L,
                        AgentCapabilityRiskLevel.READ_ONLY,
                        AgentApprovalMode.NONE),
                bindings,
                "release-key",
                HASH,
                HASH,
                501L,
                NOW,
                501L,
                NOW,
                null,
                null,
                0L);
    }

    private static AgentCapabilityVersion capabilityVersion(
            Long id, AgentCapabilityRef ref, Set<String> requiredPermissions) {
        return capabilityVersion(
                id,
                ref,
                requiredPermissions,
                OBJECT_MAPPER.createObjectNode().put("type", "object"));
    }

    private static AgentCapabilityVersion capabilityVersion(
            Long id,
            AgentCapabilityRef ref,
            Set<String> requiredPermissions,
            JsonNode inputSchema) {
        return new AgentCapabilityVersion(
                id,
                METADATA_SCOPE,
                id - 1000L,
                ref,
                AgentCapabilityKind.TOOL,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                AgentCapabilityVersionStatus.ACTIVE,
                inputSchema,
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                AgentDataClassification.INTERNAL,
                requiredPermissions,
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                Set.of("agent"),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE,
                AgentCapabilityIdempotencyMode.IDEMPOTENCY_KEY_REQUIRED,
                OBJECT_MAPPER.createObjectNode(),
                OBJECT_MAPPER.createObjectNode(),
                30_000L,
                4096L,
                4096L,
                null,
                HASH,
                501L,
                NOW,
                null,
                null,
                NOW,
                NOW,
                0L);
    }

    private static SecurityContext securityContext(Set<String> permissions) {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant", "BUSINESS", "Tenant", 1L),
                new AppContext(APP_ID, "platform", "Platform Console", 1L),
                Set.of(TENANT_ID),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of("agent-user"),
                permissions,
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-1",
                AuthenticationMethod.BEARER,
                9001L);
    }

    private static final class Fixture {

        private final InMemoryCapabilityRepository capabilities =
                new InMemoryCapabilityRepository();
        private final InMemoryBudgetRepository budgets = new InMemoryBudgetRepository();
        private final CountingTransactionOperations transactions =
                new CountingTransactionOperations();
        private final DefaultAgentRuntimeGovernanceService service =
                new DefaultAgentRuntimeGovernanceService(
                        budgets,
                        transactions,
                        new IncrementingIdSupplier(8001L),
                        Clock.fixed(NOW, ZoneOffset.UTC));

        private void reserve(String key) {
            Map<AgentBudgetUnit, BigDecimal> amounts =
                    Map.of(
                            AgentBudgetUnit.MODEL_TURN, BigDecimal.ONE,
                            AgentBudgetUnit.INPUT_TOKEN, BigDecimal.valueOf(100),
                            AgentBudgetUnit.OUTPUT_TOKEN, BigDecimal.TEN,
                            AgentBudgetUnit.OUTPUT_BYTE, BigDecimal.valueOf(512),
                            AgentBudgetUnit.WALL_CLOCK_MILLISECOND, BigDecimal.valueOf(60000));
            long id = 8100;
            for (var entry : amounts.entrySet()) {
                budgets.insertReservation(
                        AgentBudgetReservation.reserve(
                                ++id,
                                SCOPE,
                                RUN_ID,
                                io.saasforge.agent.core.budget.AgentBudgetReservationScope
                                        .MODEL_TURN,
                                STEP_ID,
                                key,
                                entry.getKey(),
                                entry.getValue(),
                                NOW));
            }
        }

        private static Fixture create() {
            return new Fixture();
        }
    }

    private static final class IncrementingIdSupplier implements Supplier<Long> {

        private long next;

        private IncrementingIdSupplier(long first) {
            this.next = first;
        }

        @Override
        public Long get() {
            return next++;
        }
    }

    private static final class CountingTransactionOperations implements TransactionOperations {

        private int invocations;

        @Override
        public <T> T execute(TransactionCallback<T> action) throws TransactionException {
            invocations++;
            return action.doInTransaction(new SimpleTransactionStatus());
        }
    }

    private static final class InMemoryCapabilityRepository implements AgentCapabilityRepository {
        @Override public java.util.List<io.saasforge.agent.port.metadata.AgentActiveVersionReference> activeVersionReferences(io.saasforge.metadata.MetadataOwner owner, Long versionId) {
            throw new AssertionError("This fixture does not provide native restoration reference admission");
        }
        @Override public boolean hasActiveReferences(io.saasforge.metadata.MetadataOwner owner, Long versionId) {
                throw new UnsupportedOperationException("Native reference lookup is not used by this fixture");
            }
            public io.saasforge.metadata.installation.NativePublicationHistory findPublicationHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId) { throw new UnsupportedOperationException("Native publication history not used by this fixture"); }
        @Override public void lockExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId) { throw new UnsupportedOperationException("Native history lock not used by this fixture"); }

        @Override public java.util.List<io.saasforge.agent.core.capability.AgentCapabilityVersion> pageExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId, int offset, int limit) { throw new UnsupportedOperationException("History not used by this fixture"); }
        @Override public long countExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId) { throw new UnsupportedOperationException("History not used by this fixture"); }
        @Override public java.util.Optional<io.saasforge.agent.core.capability.AgentCapabilityVersion> findExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId, Long id) { throw new UnsupportedOperationException("History not used by this fixture"); }


        private final Map<Long, AgentCapabilityVersion> versionsById = new LinkedHashMap<>();

        @Override
        public void insert(AgentCapability capability) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<AgentCapability> findExactById(MetadataOwner owner, Long id) {
            throw new UnsupportedOperationException("Exact native source history is not used by this runtime fixture");
        }

        public Optional<AgentCapability> findExactByCode(MetadataOwner owner, String code) {
            return findVisibleByCode(AgentMetadataLookup.forOwner(owner), code).filter(row -> row.scope().equals(owner));
        }

        public Optional<AgentCapability> findVisibleByCode(AgentMetadataLookup scope, String code) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean updateIfVersionMatches(AgentCapability capability, long expectedVersionNo) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void insertVersion(AgentCapabilityVersion version) {
            versionsById.put(version.id(), version);
        }

        @Override
        public Optional<AgentCapabilityVersion> findVisibleVersionById(AgentMetadataLookup scope, Long id) {
            return Optional.ofNullable(versionsById.get(id))
                    .filter(version -> visible(scope, version.scope()));
        }

        @Override
        public Optional<AgentCapabilityVersion> findVisibleVersionByRef(
                AgentMetadataLookup scope, AgentCapabilityRef ref) {
            return versionsById.values().stream()
                    .filter(version -> version.ref().equals(ref))
                    .filter(version -> visible(scope, version.scope()))
                    .findFirst();
        }

        @Override
        public List<AgentCapabilityVersion> findVisibleVersionsByIds(
                AgentMetadataLookup accessScope, List<Long> capabilityVersionIds) {
            return capabilityVersionIds.stream()
                    .map(versionsById::get)
                    .filter(version -> version != null && visible(accessScope, version.scope()))
                    .toList();
        }

        @Override
        public List<AgentCapabilityVersion> listVisiblePublishedVersions(
                AgentMetadataLookup accessScope, long afterIdExclusive, int limit) {
            return versionsById.values().stream()
                    .filter(version -> version.id() > afterIdExclusive)
                    .filter(version -> visible(accessScope, version.scope()))
                    .limit(limit)
                    .toList();
        }

        @Override
        public boolean updateVersionStatusIfVersionMatches(
                AgentCapabilityVersion next, long expectedVersionNo) {
            versionsById.put(next.id(), next);
            return true;
        }

        private static boolean visible(
                AgentMetadataLookup accessScope, MetadataOwner rowScope) {
            return accessScope.appId().equals(rowScope.appId())
                    && (rowScope.tenantId() == null
                            || rowScope.tenantId().equals(accessScope.tenantId()));
        }
    }

    static final class InMemoryBudgetRepository implements AgentBudgetRepository {

        private final List<AgentBudgetReservation> reservations = new ArrayList<>();
        private final List<AgentUsageLedgerEntry> usage = new ArrayList<>();

        @Override
        public Map<AgentBudgetUnit, BigDecimal> committedAmounts(
                AgentRuntimeScope scope, Long runId) {
            Map<AgentBudgetUnit, BigDecimal> totals = new EnumMap<>(AgentBudgetUnit.class);
            reservations.stream()
                    .filter(r -> r.scope().equals(scope) && r.runId().equals(runId))
                    .filter(r -> r.status() != AgentBudgetReservationStatus.RELEASED)
                    .forEach(
                            r ->
                                    totals.merge(
                                            r.budgetUnit(),
                                            (r.status() == AgentBudgetReservationStatus.RESERVED
                                                            || r.status()
                                                                    == AgentBudgetReservationStatus
                                                                            .UNCERTAIN)
                                                    ? r.reservedAmount()
                                                    : r.consumedAmount(),
                                            BigDecimal::add));
            return totals;
        }

        @Override
        public void insertReservation(AgentBudgetReservation reservation) {
            reservations.add(reservation);
        }

        @Override
        public List<AgentBudgetReservation> findReservationGroupForUpdate(
                AgentRuntimeScope scope, Long runId, String reservationGroupKey) {
            return reservations.stream()
                    .filter(reservation -> reservation.scope().equals(scope))
                    .filter(reservation -> reservation.runId().equals(runId))
                    .filter(
                            reservation ->
                                    reservation.reservationGroupKey().equals(reservationGroupKey))
                    .toList();
        }

        @Override
        public Optional<AgentBudgetReservation> findReservationForUpdate(
                AgentRuntimeScope scope, Long reservationId) {
            return reservations.stream()
                    .filter(reservation -> reservation.scope().equals(scope))
                    .filter(reservation -> reservation.id().equals(reservationId))
                    .findFirst();
        }

        @Override
        public boolean updateReservationIfVersionMatches(
                AgentBudgetReservation next, long expectedVersionNo) {
            for (int index = 0; index < reservations.size(); index++) {
                AgentBudgetReservation current = reservations.get(index);
                if (current.id().equals(next.id()) && current.versionNo() == expectedVersionNo) {
                    reservations.set(index, next);
                    return true;
                }
            }
            return false;
        }

        @Override
        public void appendUsage(AgentUsageLedgerEntry entry) {
            if (usage.stream()
                    .noneMatch(existing -> existing.usageCode().equals(entry.usageCode()))) {
                usage.add(entry);
            }
        }

        @Override
        public int releaseAllReservedForRun(
                AgentRuntimeScope scope, Long runId, Instant releasedAt) {
            int changed = 0;
            for (int index = 0; index < reservations.size(); index++) {
                AgentBudgetReservation current = reservations.get(index);
                if (current.scope().equals(scope)
                        && current.runId().equals(runId)
                        && current.status() == AgentBudgetReservationStatus.RESERVED) {
                    reservations.set(index, current.release(releasedAt));
                    changed++;
                }
            }
            return changed;
        }

        @Override
        public List<AgentUsageLedgerEntry> listUsageByRun(
                AgentRuntimeScope scope, Long runId, long afterId, int limit) {
            return usage.stream()
                    .filter(entry -> entry.scope().equals(scope))
                    .filter(entry -> entry.runId().equals(runId))
                    .filter(entry -> entry.id() > afterId)
                    .limit(limit)
                    .toList();
        }

        @Override
        public List<AgentUsageAggregateRow> summarizeUsage(
                AgentRuntimeScope scope, AgentUsageAggregateQuery query) {
            return List.of();
        }
    }
}
