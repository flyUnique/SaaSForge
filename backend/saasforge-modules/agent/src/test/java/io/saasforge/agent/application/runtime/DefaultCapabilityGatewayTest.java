package io.saasforge.agent.application.runtime;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApproval;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.approval.AgentApprovalStatus;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.agent.core.capability.AgentCapability;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityStatus;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.payload.AgentPayloadContext;
import io.saasforge.agent.core.payload.AgentPayloadContexts;
import io.saasforge.agent.core.run.AgentToolCall;
import io.saasforge.agent.core.run.AgentToolCallStatus;
import io.saasforge.agent.core.run.AgentToolTerminalizationSummary;
import io.saasforge.agent.port.AgentMetrics;
import io.saasforge.agent.port.AgentTraceAttributes;
import io.saasforge.agent.port.AgentTracePort;
import io.saasforge.agent.port.AgentTraceScope;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.core.approval.AgentApprovalDecision;
import io.saasforge.agent.port.runtime.CapabilityApprovalRequired;
import io.saasforge.agent.port.runtime.CapabilityDispatchCommand;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecuted;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.agent.port.runtime.CapabilityInProgress;
import io.saasforge.agent.port.runtime.CapabilityRejected;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class DefaultCapabilityGatewayTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final String HASH = "a".repeat(64);
    private static final Long APP_ID = 22L;
    private static final Long TENANT_ID = 11L;
    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(TENANT_ID, APP_ID);
    private static final AgentCapabilityRef TODO_REF = AgentCapabilityRef.of("platform.todo.list-own-open", 1);
    private static final Instant NOW = Instant.parse("2026-08-27T03:30:00Z");

    @Test
    void versionTargetedCapabilityPoliciesDisableRequireApprovalAndLimitActualDispatches() {
        var disabled = new GovernedFixture(AgentApprovalMode.NONE, AgentCapabilityRiskLevel.READ_ONLY);
        disabled.capabilityPolicy(false, AgentApprovalMode.NONE, 4);
        assertRejected(disabled.gateway.dispatch(disabled.command(3001L)), "AGENT_EXECUTION_DISABLED");
        assertThat(disabled.sideEffects).isEmpty();

        var approval = new GovernedFixture(AgentApprovalMode.NONE, AgentCapabilityRiskLevel.READ_ONLY);
        approval.capabilityPolicy(true, AgentApprovalMode.DUAL, 4);
        assertThat(approval.gateway.dispatch(approval.command(3001L))).isInstanceOf(CapabilityApprovalRequired.class);
        assertThat(approval.approvals.rows.values()).singleElement().satisfies(row ->
                assertThat(row.mode()).isEqualTo(AgentApprovalMode.DUAL));
        assertThat(approval.sideEffects).isEmpty();

        var limited = new GovernedFixture(AgentApprovalMode.NONE, AgentCapabilityRiskLevel.READ_ONLY);
        limited.capabilityPolicy(true, AgentApprovalMode.NONE, 1);
        assertThat(limited.gateway.dispatch(limited.command(3001L))).isInstanceOf(CapabilityExecuted.class);
        assertRejected(limited.gateway.dispatch(limited.command(3002L)), "AGENT_USAGE_LIMIT_EXCEEDED");
        assertThat(limited.sideEffects).containsExactly(3001L);
    }

    @Test
    void overlappingDuplicateCannotTerminalizeOriginalExecutingAttempt() throws Exception {
        var transactionLock = new java.util.concurrent.locks.ReentrantLock();
        TransactionOperations transactions = new TransactionOperations() {
            @Override
            public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
                transactionLock.lock();
                try {
                    return action.doInTransaction(new org.springframework.transaction.support.SimpleTransactionStatus());
                } finally {
                    transactionLock.unlock();
                }
            }
        };
        var fixture = new GovernedFixture(AgentApprovalMode.NONE, AgentCapabilityRiskLevel.BUSINESS_MUTATION, transactions);
        var command = fixture.command(3001L);
        var duplicateThread = new java.util.concurrent.atomic.AtomicReference<Thread>();
        var duplicatePassedInitialRead = new java.util.concurrent.CountDownLatch(1);
        var releaseDuplicate = new java.util.concurrent.CountDownLatch(1);
        var originalExecuting = new java.util.concurrent.CountDownLatch(1);
        var finishOriginal = new java.util.concurrent.CountDownLatch(1);
        fixture.supportsHook = () -> {
            if (Thread.currentThread() == duplicateThread.get()) {
                duplicatePassedInitialRead.countDown();
                await(releaseDuplicate);
            }
        };
        fixture.executeHook = () -> {
            originalExecuting.countDown();
            await(finishOriginal);
        };
        try (var threads = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var duplicate = threads.submit(() -> {
                duplicateThread.set(Thread.currentThread());
                return fixture.gateway.dispatch(command);
            });
            await(duplicatePassedInitialRead);
            var original = threads.submit(() -> {
                try {
                    return (Object) fixture.gateway.dispatch(command);
                } catch (RuntimeException failure) {
                    return failure;
                }
            });
            try {
                await(originalExecuting);
                releaseDuplicate.countDown();
                var duplicateResult = duplicate.get(5, java.util.concurrent.TimeUnit.SECONDS);
                var stateDuringOverlap = fixture.calls.rows.get(3001L).status();
                finishOriginal.countDown();
                var originalResult = original.get(5, java.util.concurrent.TimeUnit.SECONDS);
                assertThat(stateDuringOverlap).isEqualTo(AgentToolCallStatus.EXECUTING);
                assertThat(duplicateResult).isInstanceOf(CapabilityInProgress.class);
                assertThat(originalResult).isInstanceOf(CapabilityExecuted.class);
                assertThat(fixture.calls.rows.get(3001L).status()).isEqualTo(AgentToolCallStatus.SUCCEEDED);
                assertThat(fixture.gateway.dispatch(command)).isInstanceOf(CapabilityExecuted.class);
                assertThat(fixture.sideEffects).containsExactly(3001L);
                assertThat(fixture.budgets.committedAmounts(SCOPE, 1001L).get(AgentBudgetUnit.TOOL_CALL))
                        .isEqualByComparingTo("1");
                assertThat(fixture.budgets.committedAmounts(SCOPE, 1001L).get(AgentBudgetUnit.WRITE_ACTION))
                        .isEqualByComparingTo("1");
            } finally {
                releaseDuplicate.countDown();
                finishOriginal.countDown();
            }
        }
    }

    private static void await(java.util.concurrent.CountDownLatch latch) {
        try {
            if (!latch.await(5, java.util.concurrent.TimeUnit.SECONDS)) {
                throw new IllegalStateException("test interleaving timed out");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("test interrupted", interrupted);
        }
    }

    @Test
    void releaseApprovalFloorGatesCapabilityNoneBeforeAnySideEffect() {
        for (AgentApprovalMode mode : List.of(AgentApprovalMode.SINGLE, AgentApprovalMode.DUAL)) {
            var fixture = new GovernedFixture(mode, AgentCapabilityRiskLevel.READ_ONLY);
            assertThat(fixture.gateway.dispatch(fixture.command(3001L)))
                    .isInstanceOf(CapabilityApprovalRequired.class);
            assertThat(fixture.approvals.rows.values()).singleElement().satisfies(a -> assertThat(a.mode()).isEqualTo(mode));
            assertThat(fixture.sideEffects).isEmpty();
        }
    }

    @Test
    void writeLimitStopsSecondSideEffectEvenWhenExecutorOmitsUsageAndRetryDoesNotReserveTwice() {
        var fixture = new GovernedFixture(AgentApprovalMode.NONE, AgentCapabilityRiskLevel.BUSINESS_MUTATION);
        assertThat(fixture.gateway.dispatch(fixture.command(3001L))).isInstanceOf(CapabilityExecuted.class);
        assertThat(fixture.gateway.dispatch(fixture.command(3001L))).isInstanceOf(CapabilityExecuted.class);
        assertThat(fixture.gateway.dispatch(fixture.command(3002L))).isInstanceOf(CapabilityRejected.class);
        assertThat(fixture.sideEffects).containsExactly(3001L);
        assertThat(fixture.budgets.committedAmounts(SCOPE, 1001L).get(AgentBudgetUnit.WRITE_ACTION))
                .isEqualByComparingTo("1");
    }

    @Test
    void unknownOutcomeKeepsWriteChargeWhenCancellationReleasesPendingReservations() {
        var fixture = new GovernedFixture(AgentApprovalMode.NONE, AgentCapabilityRiskLevel.BUSINESS_MUTATION);
        fixture.failExecutor = true;
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> fixture.gateway.dispatch(fixture.command(3001L)))
                .hasMessage("executor unavailable after dispatch");
        fixture.budgets.releaseAllReservedForRun(SCOPE, 1001L, NOW.plusSeconds(1));
        assertThat(fixture.budgets.committedAmounts(SCOPE, 1001L).get(AgentBudgetUnit.WRITE_ACTION))
                .isEqualByComparingTo("1");
        assertThat(fixture.gateway.dispatch(fixture.command(3001L))).isInstanceOf(CapabilityInProgress.class);
        assertThat(fixture.sideEffects).containsExactly(3001L);
    }

    private static final class GovernedFixture {
        final InMemoryToolCallRepository calls = new InMemoryToolCallRepository();
        final InMemoryApprovalRepository approvals = new InMemoryApprovalRepository();
        final RecordingPayloadPayloadCodec payloadCodec = new RecordingPayloadPayloadCodec();
        final List<Long> sideEffects = new ArrayList<>();
        final DefaultAgentRuntimeGovernanceServiceTest.InMemoryBudgetRepository budgets =
                new DefaultAgentRuntimeGovernanceServiceTest.InMemoryBudgetRepository();
        final DefaultCapabilityGateway gateway;
        final io.saasforge.agent.port.metadata.AgentPolicyRepository policies =
                org.mockito.Mockito.mock(io.saasforge.agent.port.metadata.AgentPolicyRepository.class);
        Runnable supportsHook = () -> { };
        Runnable executeHook = () -> { };
        boolean failExecutor;

        GovernedFixture(AgentApprovalMode approvalMode, AgentCapabilityRiskLevel risk) {
            this(approvalMode, risk, passthroughTransactions());
        }

        GovernedFixture(AgentApprovalMode approvalMode, AgentCapabilityRiskLevel risk, TransactionOperations transactions) {
            var capabilities = new InMemoryCapabilityRepository();
            capabilities.versions.put(TODO_REF, capabilityVersion(MetadataOwner.tenant(APP_ID, TENANT_ID),
                    TODO_REF, AgentCapabilityExecutionTarget.LOCAL_TRUSTED, AgentCapabilityVersionStatus.ACTIVE,
                    Set.of("agent:todo:read"), Set.of(PrincipalType.SYS_USER), Set.of(AuthenticationMethod.BEARER), 4096, 4096));
            var release = org.mockito.Mockito.spy(DefaultAgentRuntimeGovernanceServiceTest.release(List.of(
                    new io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding(7001L, TODO_REF,
                            AgentCapabilityRiskLevel.READ_ONLY, AgentApprovalMode.NONE))));
            var content = org.mockito.Mockito.spy(release.content());
            org.mockito.Mockito.when(content.minimumRiskLevel()).thenReturn(risk);
            org.mockito.Mockito.when(content.minimumApprovalMode()).thenReturn(approvalMode);
            org.mockito.Mockito.when(release.content()).thenReturn(content);
            var releases = org.mockito.Mockito.mock(io.saasforge.agent.port.metadata.AgentReleaseRepository.class);
            org.mockito.Mockito.when(releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(APP_ID, TENANT_ID)), 4001L))
                    .thenReturn(Optional.of(release));
            var resolver = new EffectiveAgentPolicyResolver(policies, DefaultAgentRuntimeGovernanceServiceTest.enabledProperties());
            var runs = org.mockito.Mockito.mock(io.saasforge.agent.port.runtime.AgentRunRepository.class);
            org.mockito.Mockito.when(runs.findByIdForUpdate(SCOPE, 1001L))
                    .thenReturn(Optional.of(DefaultAgentRuntimeGovernanceServiceTest.run()));
            var clock = java.time.Clock.fixed(NOW, java.time.ZoneOffset.UTC);
            var guard = new AgentRuntimeBudgetGuard(budgets, runs, transactions, sequence(9001L), clock);
            CapabilityExecutor executor = new CapabilityExecutor() {
                public AgentCapabilityExecutionTarget executionTarget() { return AgentCapabilityExecutionTarget.LOCAL_TRUSTED; }
                public boolean supports(AgentCapabilityVersion version) { supportsHook.run(); return true; }
                public CapabilityDispatchResult execute(CapabilityExecutionCommand command) {
                    sideEffects.add(command.toolCallId());
                    executeHook.run();
                    if (failExecutor) {
                        throw new IllegalStateException("executor unavailable after dispatch");
                    }
                    JsonNode output = OBJECT_MAPPER.createObjectNode().put("done", true);
                    return new CapabilityExecuted(command.toolCallId(), output,
                            io.saasforge.agent.core.crypto.AgentCanonicalJson.sha256Hex(output), new AgentUsageDelta(Map.of()), false);
                }
            };
            gateway = new DefaultCapabilityGateway(capabilities, List.of(executor), calls, payloadCodec, approvals,
                    sequence(8001L), transactions, clock, AgentMetrics.noop(), AgentTracePort.noop(),
                    resolver, releases, guard);
        }

        void capabilityPolicy(boolean enabled, AgentApprovalMode approval, int maxCalls) {
            var metadata = MetadataOwner.tenant(APP_ID, TENANT_ID);
            var policy = new io.saasforge.agent.core.policy.AgentPolicy(900L, metadata,
                    io.saasforge.agent.core.policy.AgentPolicyTarget.forCapability(7001L), "RUNTIME", 1,
                    new io.saasforge.agent.core.policy.AgentPolicyContent(enabled, 4, maxCalls, 1, 60000, 100, 10, 512,
                            AgentCapabilityRiskLevel.READ_ONLY, approval), HASH,
                    io.saasforge.agent.core.policy.AgentPolicyStatus.ACTIVE, 501L, NOW, 501L, NOW, null, null, 0);
            org.mockito.Mockito.when(policies.findVisibleActiveByTarget(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(metadata),
                    io.saasforge.agent.core.policy.AgentPolicyScope.CAPABILITY, 7001L, "RUNTIME"))
                    .thenReturn(Optional.of(policy));
        }

        CapabilityDispatchCommand command(Long id) {
            JsonNode arguments = OBJECT_MAPPER.createObjectNode().put("action", "write");
            calls.rows.computeIfAbsent(id, ignored -> {
                var payload = payloadCodec.encode(AgentPayloadContexts.toolArguments(SCOPE, id), arguments);
                return AgentToolCall.propose(id, SCOPE, 1001L, 2001L, 7001L, TODO_REF, payload,
                        new AgentPayloadDigest(payload.digest()), AgentCapabilityRiskLevel.READ_ONLY,
                        AgentApprovalMode.NONE, "tool-" + id, NOW);
            });
            return new CapabilityDispatchCommand(securityContext(Set.of("agent:todo:read"), PrincipalType.SYS_USER, AuthenticationMethod.BEARER),
                    1001L, 5001L, 2001L, id, 4001L, TODO_REF.capabilityCode(), 1, arguments, NOW.plusSeconds(120), "tool-" + id);
        }
    }

    @Test
    void routesActiveCapabilityToSingleSupportingExecutorWithTrustedScopeAndPolicyChecks() {
        InMemoryCapabilityRepository capabilities = new InMemoryCapabilityRepository();
        capabilities.versions.put(TODO_REF, capabilityVersion(
                MetadataOwner.tenant(APP_ID, TENANT_ID),
                TODO_REF,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                AgentCapabilityVersionStatus.ACTIVE,
                Set.of("agent:todo:read"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                4096L,
                4096L
        ));
        RecordingExecutor executor = new RecordingExecutor(
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                TODO_REF
        );
        DefaultCapabilityGateway gateway = new DefaultCapabilityGateway(capabilities, List.of(executor));

        CapabilityDispatchResult result = gateway.dispatch(dispatchCommand(
                securityContext(Set.of("agent:todo:read"), PrincipalType.SYS_USER, AuthenticationMethod.BEARER),
                TODO_REF,
                OBJECT_MAPPER.createObjectNode().put("status", "OPEN")
        ));

        assertThat(result).isInstanceOf(CapabilityExecuted.class);
        CapabilityExecuted executed = (CapabilityExecuted) result;
        assertThat(executed.toolCallId()).isEqualTo(3001L);
        assertThat(executed.output().path("executor").asText()).isEqualTo("LOCAL_TRUSTED");
        assertThat(executor.commands).hasSize(1);
        CapabilityExecutionCommand execution = executor.commands.getFirst();
        assertThat(execution.context().appId()).isEqualTo(APP_ID);
        assertThat(execution.context().tenantId()).isEqualTo(TENANT_ID);
        assertThat(execution.capabilityVersion().ref()).isEqualTo(TODO_REF);
        assertThat(execution.proposedArguments().path("status").asText()).isEqualTo("OPEN");
    }

    @Test
    void persistsExecutedAndRejectedToolCallFactsForRunnerAcceptance() {
        InMemoryCapabilityRepository capabilities = new InMemoryCapabilityRepository();
        capabilities.versions.put(TODO_REF, capabilityVersion(
                MetadataOwner.tenant(APP_ID, TENANT_ID),
                TODO_REF,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                AgentCapabilityVersionStatus.ACTIVE,
                Set.of("agent:todo:read"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                4096L,
                4096L
        ));
        InMemoryToolCallRepository toolCalls = new InMemoryToolCallRepository();
        RecordingPayloadPayloadCodec payloadPayloadCodec = new RecordingPayloadPayloadCodec();
        JsonNode arguments = OBJECT_MAPPER.createObjectNode().put("status", "OPEN");
        toolCalls.rows.put(3001L, proposedToolCall(payloadPayloadCodec, arguments));
        DefaultCapabilityGateway gateway = new DefaultCapabilityGateway(
                capabilities,
                List.of(new RecordingExecutor(AgentCapabilityExecutionTarget.LOCAL_TRUSTED, TODO_REF)),
                toolCalls,
                payloadPayloadCodec,
                java.time.Clock.fixed(NOW, java.time.ZoneOffset.UTC)
        );

        CapabilityDispatchResult executedResult = gateway.dispatch(dispatchCommand(
                securityContext(Set.of("agent:todo:read"), PrincipalType.SYS_USER, AuthenticationMethod.BEARER),
                TODO_REF,
                arguments
        ));

        assertThat(executedResult).isInstanceOf(CapabilityExecuted.class);
        AgentToolCall succeeded = toolCalls.rows.get(3001L);
        assertThat(succeeded.status()).isEqualTo(AgentToolCallStatus.SUCCEEDED);
        assertThat(succeeded.executionReceipt()).isEqualTo("agent-run:22:1001:tool:3001");
        assertThat(succeeded.resultFingerprint().digest())
                .isEqualTo(((CapabilityExecuted) executedResult).outputDigest());
        assertThat(payloadPayloadCodec.decode(
                AgentPayloadContexts.toolResult(SCOPE, succeeded.id()),
                succeeded.storedResult()
        )).isEqualTo(((CapabilityExecuted) executedResult).output());

        toolCalls.rows.put(3001L, proposedToolCall(payloadPayloadCodec, arguments));
        CapabilityDispatchResult rejectedResult = gateway.dispatch(dispatchCommand(
                securityContext(Set.of(), PrincipalType.SYS_USER, AuthenticationMethod.BEARER),
                TODO_REF,
                arguments
        ));

        assertRejected(rejectedResult, "AGENT_CAPABILITY_PERMISSION_DENIED");
        AgentToolCall failed = toolCalls.rows.get(3001L);
        assertThat(failed.status()).isEqualTo(AgentToolCallStatus.FAILED);
        assertThat(failed.safeErrorCode()).isEqualTo("AGENT_CAPABILITY_PERMISSION_DENIED");
    }

    @Test
    void gatesApprovalRequiredCapabilityBeforeExecutorAndExecutesOnlyAfterApprovalResume() {
        InMemoryCapabilityRepository capabilities = new InMemoryCapabilityRepository();
        capabilities.versions.put(TODO_REF, capabilityVersion(
                MetadataOwner.tenant(APP_ID, TENANT_ID),
                TODO_REF,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                AgentCapabilityVersionStatus.ACTIVE,
                Set.of("agent:todo:write"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                4096L,
                4096L,
                AgentCapabilityRiskLevel.BUSINESS_MUTATION,
                AgentApprovalMode.SINGLE
        ));
        InMemoryToolCallRepository toolCalls = new InMemoryToolCallRepository();
        InMemoryApprovalRepository approvals = new InMemoryApprovalRepository();
        RecordingPayloadPayloadCodec payloadPayloadCodec = new RecordingPayloadPayloadCodec();
        RecordingExecutor executor = new RecordingExecutor(
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                TODO_REF
        );
        JsonNode arguments = OBJECT_MAPPER.createObjectNode()
                .put("title", "Call client")
                .put("bizId", "client-42");
        toolCalls.rows.put(3001L, proposedToolCall(
                payloadPayloadCodec,
                arguments,
                AgentCapabilityRiskLevel.BUSINESS_MUTATION,
                AgentApprovalMode.SINGLE
        ));
        DefaultCapabilityGateway gateway = new DefaultCapabilityGateway(
                capabilities,
                List.of(executor),
                toolCalls,
                payloadPayloadCodec,
                approvals,
                sequence(8001L),
                passthroughTransactions(),
                java.time.Clock.fixed(NOW, java.time.ZoneOffset.UTC),
                AgentMetrics.noop(),
                AgentTracePort.noop()
        );

        CapabilityDispatchResult waiting = gateway.dispatch(dispatchCommand(
                securityContext(Set.of("agent:todo:write"), PrincipalType.SYS_USER, AuthenticationMethod.BEARER),
                TODO_REF,
                arguments,
                NOW.plusSeconds(120)
        ));

        assertThat(waiting).isInstanceOf(CapabilityApprovalRequired.class);
        CapabilityApprovalRequired approvalRequired = (CapabilityApprovalRequired) waiting;
        assertThat(approvalRequired.toolCallId()).isEqualTo(3001L);
        assertThat(approvalRequired.approvalId()).isEqualTo(8001L);
        assertThat(approvalRequired.expiresAt()).isEqualTo(NOW.plusSeconds(120));
        assertThat(executor.commands).isEmpty();
        AgentToolCall waitingToolCall = toolCalls.rows.get(3001L);
        assertThat(waitingToolCall.status()).isEqualTo(AgentToolCallStatus.WAITING_APPROVAL);
        assertThat(waitingToolCall.approvalId()).isEqualTo(8001L);
        AgentApproval approval = approvals.rows.get(8001L);
        assertThat(approval.status()).isEqualTo(AgentApprovalStatus.PENDING);
        assertThat(approval.mode()).isEqualTo(AgentApprovalMode.SINGLE);
        assertThat(approval.riskLevel()).isEqualTo(AgentCapabilityRiskLevel.BUSINESS_MUTATION);
        assertThat(payloadPayloadCodec.decode(
                AgentPayloadContexts.approvalFrozenArguments(SCOPE, 8001L),
                approval.storedFrozenArguments()
        )).isEqualTo(arguments);

        toolCalls.rows.put(3001L, waitingToolCall.approve(NOW.plusSeconds(1)));

        CapabilityDispatchResult executed = gateway.dispatch(dispatchCommand(
                securityContext(Set.of("agent:todo:write"), PrincipalType.SYS_USER, AuthenticationMethod.BEARER),
                TODO_REF,
                arguments,
                NOW.plusSeconds(120)
        ));

        assertThat(executed).isInstanceOf(CapabilityExecuted.class);
        assertThat(executor.commands).hasSize(1);
        assertThat(toolCalls.rows.get(3001L).status()).isEqualTo(AgentToolCallStatus.SUCCEEDED);
    }

    @Test
    void dispatchRecordsToolMetricAndTraceScopeWithoutPayloadContent() {
        InMemoryCapabilityRepository capabilities = new InMemoryCapabilityRepository();
        capabilities.versions.put(TODO_REF, capabilityVersion(
                MetadataOwner.tenant(APP_ID, TENANT_ID),
                TODO_REF,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                AgentCapabilityVersionStatus.ACTIVE,
                Set.of("agent:todo:read"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                4096L,
                4096L
        ));
        RecordingMetrics metrics = new RecordingMetrics();
        RecordingTracePort traces = new RecordingTracePort();
        DefaultCapabilityGateway gateway = new DefaultCapabilityGateway(
                capabilities,
                List.of(new RecordingExecutor(AgentCapabilityExecutionTarget.LOCAL_TRUSTED, TODO_REF)),
                null,
                null,
                java.time.Clock.fixed(NOW, java.time.ZoneOffset.UTC),
                metrics,
                traces
        );

        CapabilityDispatchResult result = gateway.dispatch(dispatchCommand(
                securityContext(Set.of("agent:todo:read"), PrincipalType.SYS_USER, AuthenticationMethod.BEARER),
                TODO_REF,
                OBJECT_MAPPER.createObjectNode().put("secret", "do-not-trace")
        ));

        assertThat(result).isInstanceOf(CapabilityExecuted.class);
        assertThat(metrics.toolCalls).containsExactly(new ToolMetric(TODO_REF.capabilityCode(), "success", Duration.ZERO));
        assertThat(traces.starts).hasSize(1);
        TraceStart start = traces.starts.getFirst();
        assertThat(start.operation()).isEqualTo("tool.call");
        assertThat(start.attributes().appId()).isEqualTo(APP_ID);
        assertThat(start.attributes().tenantId()).isEqualTo(TENANT_ID);
        assertThat(start.attributes().traceId()).isEqualTo("trace-1");
        assertThat(start.attributes().runId()).isEqualTo("1001");
        assertThat(start.attributes().capabilityCode()).isEqualTo(TODO_REF.capabilityCode());
        assertThat(start.attributes().toString()).doesNotContain("do-not-trace");
        assertThat(start.scope().succeeded).isTrue();
        assertThat(start.scope().closed).isTrue();
    }

    @Test
    void rejectsMissingInactivePermissionPrincipalAuthenticationAndExecutorUnavailableCasesSafely() {
        InMemoryCapabilityRepository capabilities = new InMemoryCapabilityRepository();
        capabilities.versions.put(TODO_REF, capabilityVersion(
                MetadataOwner.tenant(APP_ID, TENANT_ID),
                TODO_REF,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                AgentCapabilityVersionStatus.ACTIVE,
                Set.of("agent:todo:read"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                4096L,
                4096L
        ));
        DefaultCapabilityGateway gateway = new DefaultCapabilityGateway(capabilities, List.of());

        assertRejected(gateway.dispatch(dispatchCommand(
                securityContext(Set.of(), PrincipalType.SYS_USER, AuthenticationMethod.BEARER),
                TODO_REF,
                OBJECT_MAPPER.createObjectNode()
        )), "AGENT_CAPABILITY_PERMISSION_DENIED");
        assertRejected(gateway.dispatch(dispatchCommand(
                securityContext(Set.of("agent:todo:read"), PrincipalType.CUSTOMER, AuthenticationMethod.BEARER),
                TODO_REF,
                OBJECT_MAPPER.createObjectNode()
        )), "AGENT_CAPABILITY_PRINCIPAL_DENIED");
        assertRejected(gateway.dispatch(dispatchCommand(
                securityContext(Set.of("agent:todo:read"), PrincipalType.SYS_USER, AuthenticationMethod.API_KEY),
                TODO_REF,
                OBJECT_MAPPER.createObjectNode()
        )), "AGENT_CAPABILITY_AUTH_DENIED");
        assertRejected(gateway.dispatch(dispatchCommand(
                securityContext(Set.of("agent:todo:read"), PrincipalType.SYS_USER, AuthenticationMethod.BEARER),
                TODO_REF,
                OBJECT_MAPPER.createObjectNode()
        )), "AGENT_CAPABILITY_EXECUTOR_UNAVAILABLE");
        assertRejected(gateway.dispatch(dispatchCommand(
                securityContext(Set.of("agent:todo:read"), PrincipalType.SYS_USER, AuthenticationMethod.BEARER),
                AgentCapabilityRef.of("missing.tool", 1),
                OBJECT_MAPPER.createObjectNode()
        )), "AGENT_CAPABILITY_NOT_FOUND");

        capabilities.versions.put(TODO_REF, capabilityVersion(
                MetadataOwner.tenant(APP_ID, TENANT_ID),
                TODO_REF,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                AgentCapabilityVersionStatus.RETIRED,
                Set.of("agent:todo:read"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                4096L,
                4096L
        ));
        assertRejected(gateway.dispatch(dispatchCommand(
                securityContext(Set.of("agent:todo:read"), PrincipalType.SYS_USER, AuthenticationMethod.BEARER),
                TODO_REF,
                OBJECT_MAPPER.createObjectNode()
        )), "AGENT_CAPABILITY_NOT_ACTIVE");
    }

    @Test
    void rejectsOversizedInputOutputDigestMismatchAndAmbiguousExecutors() {
        InMemoryCapabilityRepository capabilities = new InMemoryCapabilityRepository();
        capabilities.versions.put(TODO_REF, capabilityVersion(
                MetadataOwner.tenant(APP_ID, TENANT_ID),
                TODO_REF,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                AgentCapabilityVersionStatus.ACTIVE,
                Set.of("agent:todo:read"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                8L,
                12L
        ));
        DefaultCapabilityGateway sizeGateway = new DefaultCapabilityGateway(
                capabilities,
                List.of(new RecordingExecutor(AgentCapabilityExecutionTarget.LOCAL_TRUSTED, TODO_REF))
        );

        assertRejected(sizeGateway.dispatch(dispatchCommand(
                securityContext(Set.of("agent:todo:read"), PrincipalType.SYS_USER, AuthenticationMethod.BEARER),
                TODO_REF,
                OBJECT_MAPPER.createObjectNode().put("payload", "too-large")
        )), "AGENT_CAPABILITY_INPUT_TOO_LARGE");

        capabilities.versions.put(TODO_REF, capabilityVersion(
                MetadataOwner.tenant(APP_ID, TENANT_ID),
                TODO_REF,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                AgentCapabilityVersionStatus.ACTIVE,
                Set.of("agent:todo:read"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                4096L,
                12L
        ));
        assertRejected(sizeGateway.dispatch(dispatchCommand(
                securityContext(Set.of("agent:todo:read"), PrincipalType.SYS_USER, AuthenticationMethod.BEARER),
                TODO_REF,
                OBJECT_MAPPER.createObjectNode()
        )), "AGENT_CAPABILITY_OUTPUT_TOO_LARGE");

        capabilities.versions.put(TODO_REF, capabilityVersion(
                MetadataOwner.tenant(APP_ID, TENANT_ID),
                TODO_REF,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                AgentCapabilityVersionStatus.ACTIVE,
                Set.of("agent:todo:read"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                4096L,
                4096L
        ));
        RecordingExecutor badDigest = new RecordingExecutor(
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                TODO_REF,
                HASH
        );
        DefaultCapabilityGateway digestGateway = new DefaultCapabilityGateway(capabilities, List.of(badDigest));
        assertRejected(digestGateway.dispatch(dispatchCommand(
                securityContext(Set.of("agent:todo:read"), PrincipalType.SYS_USER, AuthenticationMethod.BEARER),
                TODO_REF,
                OBJECT_MAPPER.createObjectNode()
        )), "AGENT_CAPABILITY_OUTPUT_DIGEST_MISMATCH");

        DefaultCapabilityGateway ambiguousGateway = new DefaultCapabilityGateway(capabilities, List.of(
                new RecordingExecutor(AgentCapabilityExecutionTarget.LOCAL_TRUSTED, TODO_REF),
                new RecordingExecutor(AgentCapabilityExecutionTarget.LOCAL_TRUSTED, TODO_REF)
        ));
        assertRejected(ambiguousGateway.dispatch(dispatchCommand(
                securityContext(Set.of("agent:todo:read"), PrincipalType.SYS_USER, AuthenticationMethod.BEARER),
                TODO_REF,
                OBJECT_MAPPER.createObjectNode()
        )), "AGENT_CAPABILITY_EXECUTOR_AMBIGUOUS");
    }

    private static void assertRejected(CapabilityDispatchResult result, String code) {
        assertThat(result).isInstanceOf(CapabilityRejected.class);
        assertThat(((CapabilityRejected) result).policyCode()).isEqualTo(code);
    }

    private static CapabilityDispatchCommand dispatchCommand(
            SecurityContext context,
            AgentCapabilityRef ref,
            JsonNode arguments
    ) {
        return dispatchCommand(context, ref, arguments, NOW.plusSeconds(60));
    }

    private static CapabilityDispatchCommand dispatchCommand(
            SecurityContext context,
            AgentCapabilityRef ref,
            JsonNode arguments,
            Instant approvalExpiresAt
    ) {
        return new CapabilityDispatchCommand(
                context,
                1001L,
                5001L,
                2001L,
                3001L,
                4001L,
                ref.capabilityCode(),
                ref.capabilityVersion(),
                arguments,
                approvalExpiresAt,
                "agent-run:22:1001:tool:3001"
        );
    }

    private static SecurityContext securityContext(
            Set<String> permissions,
            PrincipalType principalType,
            AuthenticationMethod authMethod
    ) {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant", "BUSINESS", "Tenant", 1L),
                new AppContext(APP_ID, "platform", "Platform Console", 1L),
                Set.of(TENANT_ID),
                new io.saasforge.security.SecurityActor(principalType, 501L, "Ada", principalType == io.saasforge.security.PrincipalType.SYS_USER ? "INTERNAL" : null),
                Set.of("agent-user"),
                permissions,
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-1",
                authMethod,
                9001L
        );
    }

    private static AgentToolCall proposedToolCall(
            RecordingPayloadPayloadCodec payloadPayloadCodec,
            JsonNode arguments
    ) {
        return proposedToolCall(
                payloadPayloadCodec,
                arguments,
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE
        );
    }

    private static AgentToolCall proposedToolCall(
            RecordingPayloadPayloadCodec payloadPayloadCodec,
            JsonNode arguments,
            AgentCapabilityRiskLevel riskLevel,
            AgentApprovalMode minimumApprovalMode
    ) {
        AgentStoredPayload storedArguments = payloadPayloadCodec.encode(
                AgentPayloadContexts.toolArguments(SCOPE, 3001L),
                arguments
        );
        return AgentToolCall.propose(
                3001L,
                SCOPE,
                1001L,
                2001L,
                7001L,
                TODO_REF,
                storedArguments,
                new AgentPayloadDigest(storedArguments.digest()),
                riskLevel,
                minimumApprovalMode,
                "agent-run:22:1001:tool:3001",
                NOW
        );
    }

    private static AgentCapabilityVersion capabilityVersion(
            MetadataOwner scope,
            AgentCapabilityRef ref,
            AgentCapabilityExecutionTarget executionTarget,
            AgentCapabilityVersionStatus status,
            Set<String> requiredPermissions,
            Set<PrincipalType> allowedPrincipalTypes,
            Set<AuthenticationMethod> allowedAuthenticationMethods,
            long maxInputBytes,
            long maxOutputBytes
    ) {
        return capabilityVersion(
                scope,
                ref,
                executionTarget,
                status,
                requiredPermissions,
                allowedPrincipalTypes,
                allowedAuthenticationMethods,
                maxInputBytes,
                maxOutputBytes,
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE
        );
    }

    private static AgentCapabilityVersion capabilityVersion(
            MetadataOwner scope,
            AgentCapabilityRef ref,
            AgentCapabilityExecutionTarget executionTarget,
            AgentCapabilityVersionStatus status,
            Set<String> requiredPermissions,
            Set<PrincipalType> allowedPrincipalTypes,
            Set<AuthenticationMethod> allowedAuthenticationMethods,
            long maxInputBytes,
            long maxOutputBytes,
            AgentCapabilityRiskLevel riskLevel,
            AgentApprovalMode minimumApprovalMode
    ) {
        return new AgentCapabilityVersion(
                7001L,
                scope,
                6001L,
                ref,
                AgentCapabilityKind.TOOL,
                executionTarget,
                status,
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                io.saasforge.agent.core.thread.AgentDataClassification.INTERNAL,
                requiredPermissions,
                allowedPrincipalTypes,
                allowedAuthenticationMethods,
                Set.of("agent"),
                riskLevel,
                minimumApprovalMode,
                AgentCapabilityIdempotencyMode.IDEMPOTENCY_KEY_REQUIRED,
                OBJECT_MAPPER.createObjectNode(),
                OBJECT_MAPPER.createObjectNode(),
                30_000L,
                maxInputBytes,
                maxOutputBytes,
                null,
                HASH,
                501L,
                NOW,
                status == AgentCapabilityVersionStatus.RETIRED ? 501L : null,
                status == AgentCapabilityVersionStatus.RETIRED ? NOW.plusSeconds(60) : null,
                NOW,
                NOW,
                0L
        );
    }

    private static Supplier<Long> sequence(Long first) {
        return new Supplier<>() {
            private long next = first;

            @Override
            public Long get() {
                return next++;
            }
        };
    }

    private static TransactionOperations passthroughTransactions() {
        return new TransactionOperations() {
            @Override
            public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
                return action.doInTransaction(null);
            }
        };
    }

    private record ToolMetric(String capabilityCode, String outcome, Duration duration) {
    }

    private record TraceStart(String operation, AgentTraceAttributes attributes, RecordingTraceScope scope) {
    }

    private static final class RecordingMetrics implements AgentMetrics {

        private final List<ToolMetric> toolCalls = new ArrayList<>();

        @Override
        public void recordRunTransition(String status, String outcome) {
        }

        @Override
        public void recordModelTurn(
                String providerCode,
                String outcome,
                long promptTokens,
                long completionTokens,
                Duration duration
        ) {
        }

        @Override
        public void recordToolCall(String capabilityCode, String outcome, Duration duration) {
            toolCalls.add(new ToolMetric(capabilityCode, outcome, duration));
        }

        @Override
        public void recordApproval(String action, String outcome) {
        }

        @Override
        public void recordPolicyMutation(String action, String outcome) {
        }
    }

    private static final class RecordingTracePort implements AgentTracePort {

        private final List<TraceStart> starts = new ArrayList<>();

        @Override
        public AgentTraceScope start(String operation, AgentTraceAttributes attributes) {
            RecordingTraceScope scope = new RecordingTraceScope();
            starts.add(new TraceStart(operation, attributes, scope));
            return scope;
        }
    }

    private static final class RecordingTraceScope implements AgentTraceScope {

        private boolean succeeded;
        private boolean failed;
        private boolean closed;

        @Override
        public void succeed() {
            succeeded = true;
        }

        @Override
        public void fail(String safeCode) {
            failed = true;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private static final class RecordingExecutor implements CapabilityExecutor {

        private final AgentCapabilityExecutionTarget target;
        private final AgentCapabilityRef ref;
        private final String fixedDigest;
        private final List<CapabilityExecutionCommand> commands = new ArrayList<>();

        private RecordingExecutor(AgentCapabilityExecutionTarget target, AgentCapabilityRef ref) {
            this(target, ref, null);
        }

        private RecordingExecutor(AgentCapabilityExecutionTarget target, AgentCapabilityRef ref, String fixedDigest) {
            this.target = target;
            this.ref = ref;
            this.fixedDigest = fixedDigest;
        }

        @Override
        public AgentCapabilityExecutionTarget executionTarget() {
            return target;
        }

        @Override
        public boolean supports(AgentCapabilityVersion capabilityVersion) {
            return ref.equals(capabilityVersion.ref());
        }

        @Override
        public CapabilityDispatchResult execute(CapabilityExecutionCommand command) {
            commands.add(command);
            JsonNode output = OBJECT_MAPPER.createObjectNode()
                    .put("executor", target.name())
                    .put("capability", command.capabilityVersion().ref().capabilityCode());
            return new CapabilityExecuted(
                    command.toolCallId(),
                    output,
                    fixedDigest == null ? io.saasforge.agent.core.crypto.AgentCanonicalJson.sha256Hex(output) : fixedDigest,
                    AgentUsageDelta.of(AgentBudgetUnit.TOOL_CALL, BigDecimal.ONE),
                    false
            );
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


        private final Map<AgentCapabilityRef, AgentCapabilityVersion> versions = new LinkedHashMap<>();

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
            versions.put(version.ref(), version);
        }

        @Override
        public Optional<AgentCapabilityVersion> findVisibleVersionById(AgentMetadataLookup scope, Long id) {
            return versions.values().stream()
                    .filter(version -> version.id().equals(id))
                    .filter(version -> visible(scope, version.scope()))
                    .findFirst();
        }

        @Override
        public Optional<AgentCapabilityVersion> findVisibleVersionByRef(AgentMetadataLookup scope, AgentCapabilityRef ref) {
            return Optional.ofNullable(versions.get(ref))
                    .filter(version -> visible(scope, version.scope()));
        }

        @Override
        public List<AgentCapabilityVersion> findVisibleVersionsByIds(
                AgentMetadataLookup accessScope,
                List<Long> capabilityVersionIds
        ) {
            return versions.values().stream()
                    .filter(version -> capabilityVersionIds.contains(version.id()))
                    .filter(version -> visible(accessScope, version.scope()))
                    .toList();
        }

        @Override
        public List<AgentCapabilityVersion> listVisiblePublishedVersions(
                AgentMetadataLookup accessScope,
                long afterIdExclusive,
                int limit
        ) {
            return versions.values().stream()
                    .filter(version -> version.id() > afterIdExclusive)
                    .filter(version -> visible(accessScope, version.scope()))
                    .limit(limit)
                    .toList();
        }

        @Override
        public boolean updateVersionStatusIfVersionMatches(AgentCapabilityVersion next, long expectedVersionNo) {
            versions.put(next.ref(), next);
            return true;
        }

        private static boolean visible(AgentMetadataLookup accessScope, MetadataOwner rowScope) {
            return accessScope.appId().equals(rowScope.appId())
                    && (rowScope.tenantId() == null || rowScope.tenantId().equals(accessScope.tenantId()));
        }
    }

    private static final class InMemoryToolCallRepository implements AgentToolCallRepository {

        private final Map<Long, AgentToolCall> rows = new LinkedHashMap<>();

        @Override
        public void insert(AgentToolCall toolCall) {
            rows.put(toolCall.id(), toolCall);
        }

        @Override
        public Optional<AgentToolCall> findById(AgentRuntimeScope scope, Long toolCallId) {
            return Optional.ofNullable(rows.get(toolCallId))
                    .filter(toolCall -> toolCall.scope().equals(scope));
        }

        @Override
        public List<AgentToolCall> findPendingByRunId(AgentRuntimeScope scope, Long runId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<AgentToolCall> findByRunId(AgentRuntimeScope scope, Long runId, long afterIdExclusive, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<AgentToolCall> findTerminalByIdempotencyKey(
                AgentRuntimeScope scope,
                Long runId,
                String idempotencyKey
        ) {
            return rows.values().stream()
                    .filter(toolCall -> toolCall.scope().equals(scope))
                    .filter(toolCall -> toolCall.runId().equals(runId))
                    .filter(toolCall -> toolCall.idempotencyKey().equals(idempotencyKey))
                    .filter(toolCall -> toolCall.status() == AgentToolCallStatus.SUCCEEDED
                            || toolCall.status() == AgentToolCallStatus.FAILED
                            || toolCall.status() == AgentToolCallStatus.REJECTED)
                    .findFirst();
        }

        @Override
        public boolean updateIfVersionMatches(AgentToolCall next, long expectedVersionNo) {
            AgentToolCall current = rows.get(next.id());
            if (current == null || current.versionNo() != expectedVersionNo) {
                return false;
            }
            rows.put(next.id(), next);
            return true;
        }

        @Override
        public AgentToolTerminalizationSummary terminalizeAllActiveForRun(
                AgentRuntimeScope scope,
                Long runId,
                Instant terminalAt,
                String safeReasonCode
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.util.Optional<io.saasforge.agent.core.run.AgentToolCall> findBySdkToolCallId(
                    io.saasforge.agent.core.scope.AgentRuntimeScope scope, Long runId, String sdkToolCallId) {
                throw new UnsupportedOperationException("AGENT_NATIVE_TOOL_RECEIPTS_UNAVAILABLE");
            }

        @Override
        public boolean hasUncertainCall(io.saasforge.agent.core.scope.AgentRuntimeScope scope, Long runId) {
                throw new UnsupportedOperationException("AGENT_NATIVE_TOOL_RECEIPTS_UNAVAILABLE");
            }

        @Override
        public java.util.Optional<io.saasforge.agent.core.run.AgentToolCall> findByIdForUpdate(io.saasforge.agent.core.scope.AgentRuntimeScope scope, Long toolCallId) {
                return findById(scope, toolCallId);
            }
    }

    private static final class InMemoryApprovalRepository implements AgentApprovalRepository {

        private final Map<Long, AgentApproval> rows = new LinkedHashMap<>();

        @Override
        public void insert(AgentApproval approval) {
            rows.put(approval.id(), approval);
        }

        @Override
        public Optional<AgentApproval> findById(AgentRuntimeScope scope, Long approvalId) {
            return Optional.ofNullable(rows.get(approvalId))
                    .filter(approval -> approval.scope().equals(scope));
        }

        @Override
        public Optional<AgentApproval> findByIdForUpdate(AgentRuntimeScope scope, Long approvalId) {
            return findById(scope, approvalId);
        }

        @Override
        public List<AgentApproval> findPendingByRunId(AgentRuntimeScope scope, Long runId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<AgentApproval> listPending(AgentRuntimeScope scope, long afterIdExclusive, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<io.saasforge.agent.port.governance.AgentApprovalExpiryCandidate> listDueCandidates(
                Instant now,
                Instant afterExpiresAt,
                long afterIdExclusive,
                int limit
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int cancelAllPendingForRun(AgentRuntimeScope scope, Long runId, Instant cancelledAt) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void insertDecision(AgentApprovalDecision decision) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<AgentApprovalDecision> findDecisionByEventId(AgentRuntimeScope scope, String decisionEventId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<AgentApprovalDecision> findDecisions(AgentRuntimeScope scope, Long approvalId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean updateIfVersionMatches(AgentApproval next, long expectedVersionNo) {
            AgentApproval current = rows.get(next.id());
            if (current == null || current.versionNo() != expectedVersionNo) {
                return false;
            }
            rows.put(next.id(), next);
            return true;
        }
    }

    private static final class RecordingPayloadPayloadCodec implements AgentPayloadCodec {

        private final Map<String, JsonNode> plaintextByDigest = new HashMap<>();

        @Override
        public AgentStoredPayload encode(AgentPayloadContext context, JsonNode plaintext) {
            AgentPayloadDigest fingerprint = fingerprint(context, plaintext);
            plaintextByDigest.put(fingerprint.digest(), plaintext.deepCopy());
            return new AgentStoredPayload("{}", fingerprint.digest());
        }

        @Override
        public AgentPayloadDigest fingerprint(AgentPayloadContext context, JsonNode plaintext) {
            JsonNode payload = OBJECT_MAPPER.createObjectNode()
                                        .set("payload", plaintext);
            return new AgentPayloadDigest(io.saasforge.agent.core.crypto.AgentCanonicalJson.sha256Hex(payload));
        }

        @Override
        public JsonNode decode(AgentPayloadContext context, AgentStoredPayload storedPayload) {
            return plaintextByDigest.get(storedPayload.digest()).deepCopy();
        }
    }
}
