package io.saasforge.agent.application.runtime;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApproval;
import io.saasforge.agent.core.approval.AgentApprovalDecision;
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
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.payload.AgentPayloadContext;
import io.saasforge.agent.core.payload.AgentPayloadContexts;
import io.saasforge.agent.core.run.AgentToolCall;
import io.saasforge.agent.core.run.AgentToolCallStatus;
import io.saasforge.agent.core.run.AgentToolTerminalizationSummary;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.AgentMetrics;
import io.saasforge.agent.port.AgentTraceAttributes;
import io.saasforge.agent.port.AgentTracePort;
import io.saasforge.agent.port.AgentTraceScope;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.port.runtime.CapabilityApprovalRequired;
import io.saasforge.agent.port.runtime.CapabilityDispatchCommand;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecuted;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.agent.port.runtime.CapabilityRejected;
import io.saasforge.agent.port.runtime.ExpectedCapabilityBinding;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DefaultCapabilityGatewayBindingTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Instant NOW = Instant.parse("2026-08-31T02:30:00Z");
    private static final Long APP_ID = 22L;
    private static final Long TENANT_ID = 101L;
    private static final AgentRuntimeScope RUNTIME_SCOPE = new AgentRuntimeScope(TENANT_ID, APP_ID);
    private static final AgentCapabilityRef REF = AgentCapabilityRef.of("agent.test.echo", 1);
    private static final String HASH = "a".repeat(64);
    private static final String OTHER_HASH = "b".repeat(64);
    private static final String BINDING_MISMATCH = "AGENT_CAPABILITY_BINDING_MISMATCH";

    @Test
    void ordinaryDispatchSelectsCapabilityOnceAndPassesTheSameObjectToExecutor() {
        AgentCapabilityVersion selected = capabilityVersion(
                7001L,
                6001L,
                MetadataOwner.tenant(APP_ID, TENANT_ID),
                REF,
                HASH,
                AgentCapabilityVersionStatus.ACTIVE,
                Set.of("agent:test:execute")
        );
        RecordingCapabilityRepository capabilities = new RecordingCapabilityRepository(selected);
        RecordingExecutor executor = new RecordingExecutor(AgentCapabilityExecutionTarget.LOCAL_TRUSTED);
        DefaultCapabilityGateway gateway = new DefaultCapabilityGateway(capabilities, List.of(executor));

        CapabilityDispatchResult result = gateway.dispatch(dispatchCommand(
                securityContext(TENANT_ID, APP_ID, Set.of("agent:test:execute")),
                REF,
                OBJECT_MAPPER.createObjectNode().put("message", "hello")
        ));

        assertThat(result).isInstanceOf(CapabilityExecuted.class);
        assertThat(capabilities.findVersionByRefCalls).containsExactly(
                new CapabilityLookup(new AgentMetadataLookup(APP_ID, TENANT_ID), REF)
        );
        assertThat(executor.supportedCapabilities).containsExactly(selected);
        assertThat(executor.commands).hasSize(1);
        assertThat(executor.commands.getFirst().capabilityVersion()).isSameAs(selected);
        assertThat(executor.commands.getFirst().proposedArguments().path("message").asText()).isEqualTo("hello");
    }

    @Test
    void ordinaryDispatchPropagatesExecutorExceptionIdentityAndClosesTraceAsGatewayFailure() {
        AgentCapabilityVersion selected = capabilityVersion(
                7001L,
                6001L,
                MetadataOwner.tenant(APP_ID, TENANT_ID),
                REF,
                HASH,
                AgentCapabilityVersionStatus.ACTIVE,
                Set.of("agent:test:execute")
        );
        RecordingCapabilityRepository capabilities = new RecordingCapabilityRepository(selected);
        RuntimeException failure = new IllegalStateException("executor-storage-failure");
        RecordingExecutor executor = new RecordingExecutor(AgentCapabilityExecutionTarget.LOCAL_TRUSTED);
        executor.failure = failure;
        RecordingMetrics metrics = new RecordingMetrics();
        RecordingTracePort tracePort = new RecordingTracePort();
        DefaultCapabilityGateway gateway = new DefaultCapabilityGateway(
                capabilities,
                List.of(executor),
                null,
                null,
                Clock.fixed(NOW, ZoneOffset.UTC),
                metrics,
                tracePort
        );

        assertThatThrownBy(() -> gateway.dispatch(dispatchCommand(
                securityContext(TENANT_ID, APP_ID, Set.of("agent:test:execute")),
                REF,
                OBJECT_MAPPER.createObjectNode()
        ))).isSameAs(failure);

        assertThat(capabilities.findVersionByRefCalls).hasSize(1);
        assertThat(executor.commands).isEmpty();
        assertThat(metrics.toolCalls).containsExactly(new ToolMetric(REF.capabilityCode(), "failure", Duration.ZERO));
        assertThat(tracePort.starts).hasSize(1);
        RecordingTraceScope scope = tracePort.starts.getFirst().scope();
        assertThat(scope.failedCodes).containsExactly("AGENT_CAPABILITY_GATEWAY_FAILURE");
        assertThat(scope.closed).isTrue();
    }

    @Test
    void checkedDispatchExecutesOnlyWhenExpectedBindingMatchesTheSelectedCapability() {
        AgentCapabilityVersion selected = capabilityVersion(
                7001L,
                6001L,
                MetadataOwner.app(APP_ID),
                REF,
                HASH,
                AgentCapabilityVersionStatus.ACTIVE,
                Set.of("agent:test:execute")
        );
        RecordingCapabilityRepository capabilities = new RecordingCapabilityRepository(selected);
        RecordingExecutor executor = new RecordingExecutor(AgentCapabilityExecutionTarget.LOCAL_TRUSTED);
        DefaultCapabilityGateway gateway = new DefaultCapabilityGateway(capabilities, List.of(executor));

        CapabilityDispatchResult result = gateway.dispatch(dispatchCommand(
                securityContext(TENANT_ID, APP_ID, Set.of("agent:test:execute")),
                REF,
                OBJECT_MAPPER.createObjectNode()
        ), bindingOf(selected));

        assertThat(result).isInstanceOf(CapabilityExecuted.class);
        assertThat(capabilities.findVersionByRefCalls).containsExactly(
                new CapabilityLookup(new AgentMetadataLookup(APP_ID, TENANT_ID), REF)
        );
        assertThat(executor.supportedCapabilities).containsExactly(selected);
        assertThat(executor.commands).hasSize(1);
        assertThat(executor.commands.getFirst().capabilityVersion()).isSameAs(selected);
    }

    @Test
    void checkedDispatchRejectsBindingMismatchWithoutPolicyApprovalExecutorOrToolCallMutation() {
        JsonNode arguments = OBJECT_MAPPER.createObjectNode().put("message", "hello");
        AgentCapabilityVersion selected = capabilityVersion(
                7001L,
                6001L,
                MetadataOwner.tenant(APP_ID, TENANT_ID),
                REF,
                HASH,
                AgentCapabilityVersionStatus.ACTIVE,
                Set.of("agent:test:execute")
        );
        RecordingCapabilityRepository capabilities = new RecordingCapabilityRepository(selected);
        RecordingExecutor executor = new RecordingExecutor(AgentCapabilityExecutionTarget.LOCAL_TRUSTED);
        RecordingToolCallRepository toolCalls = new RecordingToolCallRepository();
        RecordingApprovalRepository approvals = new RecordingApprovalRepository();
        RecordingPayloadPayloadCodec payloadPayloadCodec = new RecordingPayloadPayloadCodec();
        AgentToolCall existing = proposedToolCall(payloadPayloadCodec, arguments, selected);
        toolCalls.rows.put(4001L, existing);
        RecordingMetrics metrics = new RecordingMetrics();
        RecordingTracePort tracePort = new RecordingTracePort();
        DefaultCapabilityGateway gateway = new DefaultCapabilityGateway(
                capabilities,
                List.of(executor),
                toolCalls,
                payloadPayloadCodec,
                approvals,
                sequence(8001L),
                passthroughTransactions(),
                Clock.fixed(NOW, ZoneOffset.UTC),
                metrics,
                tracePort
        );

        CapabilityDispatchResult result = gateway.dispatch(dispatchCommand(
                securityContext(TENANT_ID, APP_ID, Set.of()),
                REF,
                arguments
        ), bindingWithHash(selected, OTHER_HASH));

        assertRejected(result, BINDING_MISMATCH);
        assertThat(capabilities.findVersionByRefCalls).containsExactly(
                new CapabilityLookup(new AgentMetadataLookup(APP_ID, TENANT_ID), REF)
        );
        assertThat(executor.supportedCapabilities).isEmpty();
        assertThat(executor.commands).isEmpty();
        assertThat(toolCalls.findByIdCalls).isZero();
        assertThat(toolCalls.updateCalls).isZero();
        assertThat(toolCalls.rows.get(4001L)).isSameAs(existing);
        assertThat(approvals.findByIdCalls).isZero();
        assertThat(approvals.insertCalls).isZero();
        assertThat(metrics.toolCalls).containsExactly(new ToolMetric(REF.capabilityCode(), "rejected", Duration.ZERO));
        assertThat(tracePort.starts.getFirst().scope().failedCodes).containsExactly(BINDING_MISMATCH);
        assertThat(tracePort.starts.getFirst().scope().closed).isTrue();
    }

    @Test
    void checkedDispatchRejectsEveryExpectedBindingIdentityFieldMismatchBeforePolicyAndExecutor() {
        AgentCapabilityVersion selected = capabilityVersion(
                7001L,
                6001L,
                MetadataOwner.tenant(APP_ID, TENANT_ID),
                REF,
                HASH,
                AgentCapabilityVersionStatus.ACTIVE,
                Set.of("agent:test:execute")
        );
        AgentCapabilityRef otherRef = AgentCapabilityRef.of("agent.test.other", 2);
        List<BindingMismatchCase> cases = List.of(
                new BindingMismatchCase("app id", new ExpectedCapabilityBinding(
                        ExpectedCapabilityBinding.AGENT_CAPABILITY_FAMILY,
                        ExpectedCapabilityBinding.AGENT_CAPABILITY_BINDING_VERSION,
                        APP_ID + 1,
                        TENANT_ID,
                        selected.capabilityId(),
                        selected.id(),
                        selected.ref().capabilityCode(),
                        selected.ref().capabilityVersion(),
                        selected.contentHash()
                )),
                new BindingMismatchCase("tenant id", new ExpectedCapabilityBinding(
                        ExpectedCapabilityBinding.AGENT_CAPABILITY_FAMILY,
                        ExpectedCapabilityBinding.AGENT_CAPABILITY_BINDING_VERSION,
                        APP_ID,
                        TENANT_ID + 1,
                        selected.capabilityId(),
                        selected.id(),
                        selected.ref().capabilityCode(),
                        selected.ref().capabilityVersion(),
                        selected.contentHash()
                )),
                new BindingMismatchCase("capability id", new ExpectedCapabilityBinding(
                        ExpectedCapabilityBinding.AGENT_CAPABILITY_FAMILY,
                        ExpectedCapabilityBinding.AGENT_CAPABILITY_BINDING_VERSION,
                        APP_ID,
                        TENANT_ID,
                        selected.capabilityId() + 1,
                        selected.id(),
                        selected.ref().capabilityCode(),
                        selected.ref().capabilityVersion(),
                        selected.contentHash()
                )),
                new BindingMismatchCase("capability version id", new ExpectedCapabilityBinding(
                        ExpectedCapabilityBinding.AGENT_CAPABILITY_FAMILY,
                        ExpectedCapabilityBinding.AGENT_CAPABILITY_BINDING_VERSION,
                        APP_ID,
                        TENANT_ID,
                        selected.capabilityId(),
                        selected.id() + 1,
                        selected.ref().capabilityCode(),
                        selected.ref().capabilityVersion(),
                        selected.contentHash()
                )),
                new BindingMismatchCase("capability code", new ExpectedCapabilityBinding(
                        ExpectedCapabilityBinding.AGENT_CAPABILITY_FAMILY,
                        ExpectedCapabilityBinding.AGENT_CAPABILITY_BINDING_VERSION,
                        APP_ID,
                        TENANT_ID,
                        selected.capabilityId(),
                        selected.id(),
                        otherRef.capabilityCode(),
                        selected.ref().capabilityVersion(),
                        selected.contentHash()
                )),
                new BindingMismatchCase("capability version", new ExpectedCapabilityBinding(
                        ExpectedCapabilityBinding.AGENT_CAPABILITY_FAMILY,
                        ExpectedCapabilityBinding.AGENT_CAPABILITY_BINDING_VERSION,
                        APP_ID,
                        TENANT_ID,
                        selected.capabilityId(),
                        selected.id(),
                        selected.ref().capabilityCode(),
                        otherRef.capabilityVersion(),
                        selected.contentHash()
                )),
                new BindingMismatchCase("content hash", bindingWithHash(selected, OTHER_HASH))
        );

        for (BindingMismatchCase testCase : cases) {
            RecordingCapabilityRepository capabilities = new RecordingCapabilityRepository(selected);
            RecordingExecutor executor = new RecordingExecutor(AgentCapabilityExecutionTarget.LOCAL_TRUSTED);
            DefaultCapabilityGateway gateway = new DefaultCapabilityGateway(capabilities, List.of(executor));

            CapabilityDispatchResult result = gateway.dispatch(dispatchCommand(
                    securityContext(TENANT_ID, APP_ID, Set.of()),
                    REF,
                    OBJECT_MAPPER.createObjectNode()
            ), testCase.expected());

            assertThat(result)
                    .as(testCase.label())
                    .isInstanceOfSatisfying(
                            CapabilityRejected.class,
                            rejected -> {
                                assertThat(rejected.policyCode()).isEqualTo(BINDING_MISMATCH);
                                assertThat(rejected.safeMessage()).isEqualTo(BINDING_MISMATCH);
                            }
                    );
            assertThat(capabilities.findVersionByRefCalls)
                    .as(testCase.label())
                    .containsExactly(new CapabilityLookup(new AgentMetadataLookup(APP_ID, TENANT_ID), REF));
            assertThat(executor.supportedCapabilities).as(testCase.label()).isEmpty();
            assertThat(executor.commands).as(testCase.label()).isEmpty();
        }
    }

    @Test
    void checkedDispatchRejectsRepositoryReturnedCapabilityOutsideRequestedScopeOrRefBeforeExecutor() {
        AgentCapabilityRef otherRef = AgentCapabilityRef.of("agent.test.other", 1);
        List<ReturnedCapabilityCase> cases = List.of(
                new ReturnedCapabilityCase("wrong app", capabilityVersion(
                        7001L,
                        6001L,
                        MetadataOwner.tenant(APP_ID + 1, TENANT_ID),
                        REF,
                        HASH,
                        AgentCapabilityVersionStatus.ACTIVE,
                        Set.of("agent:test:execute")
                )),
                new ReturnedCapabilityCase("wrong tenant", capabilityVersion(
                        7001L,
                        6001L,
                        MetadataOwner.tenant(APP_ID, TENANT_ID + 1),
                        REF,
                        HASH,
                        AgentCapabilityVersionStatus.ACTIVE,
                        Set.of("agent:test:execute")
                )),
                new ReturnedCapabilityCase("wrong ref", capabilityVersion(
                        7001L,
                        6001L,
                        MetadataOwner.tenant(APP_ID, TENANT_ID),
                        otherRef,
                        HASH,
                        AgentCapabilityVersionStatus.ACTIVE,
                        Set.of("agent:test:execute")
                ))
        );

        for (ReturnedCapabilityCase testCase : cases) {
            RecordingCapabilityRepository capabilities = new RecordingCapabilityRepository(
                    false,
                    testCase.capability()
            );
            RecordingExecutor executor = new RecordingExecutor(AgentCapabilityExecutionTarget.LOCAL_TRUSTED);
            DefaultCapabilityGateway gateway = new DefaultCapabilityGateway(capabilities, List.of(executor));

            CapabilityDispatchResult result = gateway.dispatch(dispatchCommand(
                    securityContext(TENANT_ID, APP_ID, Set.of()),
                    REF,
                    OBJECT_MAPPER.createObjectNode()
            ), bindingOf(testCase.capability()));

            assertThat(result)
                    .as(testCase.label())
                    .isInstanceOfSatisfying(
                            CapabilityRejected.class,
                            rejected -> {
                                assertThat(rejected.policyCode()).isEqualTo(BINDING_MISMATCH);
                                assertThat(rejected.safeMessage()).isEqualTo(BINDING_MISMATCH);
                            }
                    );
            assertThat(capabilities.findVersionByRefCalls)
                    .as(testCase.label())
                    .containsExactly(new CapabilityLookup(new AgentMetadataLookup(APP_ID, TENANT_ID), REF));
            assertThat(executor.supportedCapabilities).as(testCase.label()).isEmpty();
            assertThat(executor.commands).as(testCase.label()).isEmpty();
        }
    }

    @Test
    void checkedDispatchRetainsDynamicStatusChecksAfterExactBindingMatch() {
        AgentCapabilityVersion retired = capabilityVersion(
                7001L,
                6001L,
                MetadataOwner.tenant(APP_ID, TENANT_ID),
                REF,
                HASH,
                AgentCapabilityVersionStatus.RETIRED,
                Set.of("agent:test:execute")
        );
        RecordingCapabilityRepository capabilities = new RecordingCapabilityRepository(retired);
        RecordingExecutor executor = new RecordingExecutor(AgentCapabilityExecutionTarget.LOCAL_TRUSTED);
        DefaultCapabilityGateway gateway = new DefaultCapabilityGateway(capabilities, List.of(executor));

        CapabilityDispatchResult result = gateway.dispatch(dispatchCommand(
                securityContext(TENANT_ID, APP_ID, Set.of("agent:test:execute")),
                REF,
                OBJECT_MAPPER.createObjectNode()
        ), bindingOf(retired));

        assertRejected(result, "AGENT_CAPABILITY_NOT_ACTIVE");
        assertThat(executor.supportedCapabilities).isEmpty();
        assertThat(executor.commands).isEmpty();
    }

    @Test
    void checkedDispatchLeavesWaitingApprovalUntouchedOnMismatchAndResumesAfterExactBindingRestored() {
        JsonNode arguments = OBJECT_MAPPER.createObjectNode().put("message", "needs approval");
        AgentCapabilityVersion selected = capabilityVersion(
                7001L,
                6001L,
                MetadataOwner.tenant(APP_ID, TENANT_ID),
                REF,
                HASH,
                AgentCapabilityVersionStatus.ACTIVE,
                Set.of("agent:test:execute"),
                AgentCapabilityRiskLevel.BUSINESS_MUTATION,
                AgentApprovalMode.SINGLE
        );
        RecordingCapabilityRepository capabilities = new RecordingCapabilityRepository(selected);
        RecordingExecutor executor = new RecordingExecutor(AgentCapabilityExecutionTarget.LOCAL_TRUSTED);
        RecordingToolCallRepository toolCalls = new RecordingToolCallRepository();
        RecordingApprovalRepository approvals = new RecordingApprovalRepository();
        RecordingPayloadPayloadCodec payloadPayloadCodec = new RecordingPayloadPayloadCodec();
        toolCalls.rows.put(4001L, proposedToolCall(payloadPayloadCodec, arguments, selected));
        DefaultCapabilityGateway gateway = new DefaultCapabilityGateway(
                capabilities,
                List.of(executor),
                toolCalls,
                payloadPayloadCodec,
                approvals,
                sequence(8001L),
                passthroughTransactions(),
                Clock.fixed(NOW, ZoneOffset.UTC),
                AgentMetrics.noop(),
                AgentTracePort.noop()
        );

        CapabilityDispatchResult waiting = gateway.dispatch(dispatchCommand(
                securityContext(TENANT_ID, APP_ID, Set.of("agent:test:execute")),
                REF,
                arguments,
                NOW.plusSeconds(180)
        ), bindingOf(selected));

        assertThat(waiting).isInstanceOfSatisfying(
                CapabilityApprovalRequired.class,
                approvalRequired -> assertThat(approvalRequired.approvalId()).isEqualTo(8001L)
        );
        AgentToolCall waitingToolCall = toolCalls.rows.get(4001L);
        assertThat(waitingToolCall.status()).isEqualTo(AgentToolCallStatus.WAITING_APPROVAL);
        assertThat(approvals.rows).containsKey(8001L);
        assertThat(executor.commands).isEmpty();
        toolCalls.resetCounters();
        approvals.resetCounters();
        capabilities.replace(capabilityVersion(
                7001L,
                6001L,
                MetadataOwner.tenant(APP_ID, TENANT_ID),
                REF,
                OTHER_HASH,
                AgentCapabilityVersionStatus.ACTIVE,
                Set.of("agent:test:execute"),
                AgentCapabilityRiskLevel.BUSINESS_MUTATION,
                AgentApprovalMode.SINGLE
        ));

        CapabilityDispatchResult mismatch = gateway.dispatch(dispatchCommand(
                securityContext(TENANT_ID, APP_ID, Set.of("agent:test:execute")),
                REF,
                arguments,
                NOW.plusSeconds(180)
        ), bindingOf(selected));

        assertRejected(mismatch, BINDING_MISMATCH);
        assertThat(toolCalls.findByIdCalls).isZero();
        assertThat(toolCalls.updateCalls).isZero();
        assertThat(toolCalls.rows.get(4001L)).isSameAs(waitingToolCall);
        assertThat(approvals.findByIdCalls).isZero();
        assertThat(approvals.insertCalls).isZero();

        toolCalls.rows.put(4001L, waitingToolCall.approve(NOW.plusSeconds(1)));
        toolCalls.resetCounters();
        approvals.resetCounters();
        capabilities.replace(selected);

        CapabilityDispatchResult executed = gateway.dispatch(dispatchCommand(
                securityContext(TENANT_ID, APP_ID, Set.of("agent:test:execute")),
                REF,
                arguments,
                NOW.plusSeconds(180)
        ), bindingOf(selected));

        assertThat(executed).isInstanceOf(CapabilityExecuted.class);
        assertThat(executor.commands).hasSize(1);
        assertThat(executor.commands.getFirst().capabilityVersion()).isSameAs(selected);
        assertThat(toolCalls.rows.get(4001L).status()).isEqualTo(AgentToolCallStatus.SUCCEEDED);
        assertThat(approvals.findByIdCalls).isZero();
        assertThat(approvals.insertCalls).isZero();
    }

    @Test
    void checkedDispatchMismatchLeavesExistingTerminalToolCallFactUntouched() {
        JsonNode arguments = OBJECT_MAPPER.createObjectNode().put("message", "already failed");
        AgentCapabilityVersion selected = capabilityVersion(
                7001L,
                6001L,
                MetadataOwner.tenant(APP_ID, TENANT_ID),
                REF,
                HASH,
                AgentCapabilityVersionStatus.ACTIVE,
                Set.of("agent:test:execute")
        );
        RecordingCapabilityRepository capabilities = new RecordingCapabilityRepository(selected);
        RecordingToolCallRepository toolCalls = new RecordingToolCallRepository();
        RecordingPayloadPayloadCodec payloadPayloadCodec = new RecordingPayloadPayloadCodec();
        AgentToolCall failed = proposedToolCall(payloadPayloadCodec, arguments, selected)
                .startExecution("agent-run:22:1001:tool:4001", NOW)
                .fail("PREVIOUS_FAILURE", null, NOW.plusSeconds(1));
        toolCalls.rows.put(4001L, failed);
        DefaultCapabilityGateway gateway = new DefaultCapabilityGateway(
                capabilities,
                List.of(new RecordingExecutor(AgentCapabilityExecutionTarget.LOCAL_TRUSTED)),
                toolCalls,
                payloadPayloadCodec,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        CapabilityDispatchResult result = gateway.dispatch(dispatchCommand(
                securityContext(TENANT_ID, APP_ID, Set.of("agent:test:execute")),
                REF,
                arguments
        ), bindingWithHash(selected, OTHER_HASH));

        assertRejected(result, BINDING_MISMATCH);
        assertThat(toolCalls.findByIdCalls).isZero();
        assertThat(toolCalls.updateCalls).isZero();
        assertThat(toolCalls.rows.get(4001L)).isSameAs(failed);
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
                2001L,
                3001L,
                4001L,
                5001L,
                ref.capabilityCode(),
                ref.capabilityVersion(),
                arguments,
                approvalExpiresAt,
                "agent-run:22:1001:tool:4001"
        );
    }

    private static SecurityContext securityContext(Long tenantId, Long appId, Set<String> permissions) {
        return new SecurityContext(
                new TenantContext(tenantId, "tenant-" + tenantId, "BUSINESS", "Tenant " + tenantId, 1L),
                new AppContext(appId, "app-" + appId, "App " + appId, 1L),
                Set.of(tenantId),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of("agent-user"),
                permissions,
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-1",
                AuthenticationMethod.BEARER,
                9001L
        );
    }

    private static AgentCapabilityVersion capabilityVersion(
            Long id,
            Long capabilityId,
            MetadataOwner scope,
            AgentCapabilityRef ref,
            String contentHash,
            AgentCapabilityVersionStatus status,
            Set<String> requiredPermissions
    ) {
        return capabilityVersion(
                id,
                capabilityId,
                scope,
                ref,
                contentHash,
                status,
                requiredPermissions,
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE
        );
    }

    private static AgentCapabilityVersion capabilityVersion(
            Long id,
            Long capabilityId,
            MetadataOwner scope,
            AgentCapabilityRef ref,
            String contentHash,
            AgentCapabilityVersionStatus status,
            Set<String> requiredPermissions,
            AgentCapabilityRiskLevel riskLevel,
            AgentApprovalMode minimumApprovalMode
    ) {
        return new AgentCapabilityVersion(
                id,
                scope,
                capabilityId,
                ref,
                AgentCapabilityKind.TOOL,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                status,
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                AgentDataClassification.INTERNAL,
                requiredPermissions,
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                Set.of("agent"),
                riskLevel,
                minimumApprovalMode,
                AgentCapabilityIdempotencyMode.IDEMPOTENCY_KEY_REQUIRED,
                OBJECT_MAPPER.createObjectNode(),
                OBJECT_MAPPER.createObjectNode(),
                30_000L,
                4096L,
                4096L,
                null,
                contentHash,
                501L,
                NOW,
                status == AgentCapabilityVersionStatus.RETIRED ? 501L : null,
                status == AgentCapabilityVersionStatus.RETIRED ? NOW.plusSeconds(60) : null,
                NOW,
                NOW,
                0L
        );
    }

    private static ExpectedCapabilityBinding bindingOf(AgentCapabilityVersion capability) {
        return bindingWithHash(capability, capability.contentHash());
    }

    private static ExpectedCapabilityBinding bindingWithHash(AgentCapabilityVersion capability, String contentHash) {
        return new ExpectedCapabilityBinding(
                ExpectedCapabilityBinding.AGENT_CAPABILITY_FAMILY,
                ExpectedCapabilityBinding.AGENT_CAPABILITY_BINDING_VERSION,
                capability.scope().appId(),
                capability.scope().tenantId(),
                capability.capabilityId(),
                capability.id(),
                capability.ref().capabilityCode(),
                capability.ref().capabilityVersion(),
                contentHash
        );
    }

    private static AgentToolCall proposedToolCall(
            RecordingPayloadPayloadCodec payloadPayloadCodec,
            JsonNode arguments,
            AgentCapabilityVersion capability
    ) {
        AgentStoredPayload storedArguments = payloadPayloadCodec.encode(
                AgentPayloadContexts.toolArguments(RUNTIME_SCOPE, 4001L),
                arguments
        );
        return AgentToolCall.propose(
                4001L,
                RUNTIME_SCOPE,
                1001L,
                3001L,
                capability.id(),
                capability.ref(),
                storedArguments,
                new AgentPayloadDigest(storedArguments.digest()),
                capability.riskLevel(),
                capability.minimumApprovalMode(),
                "agent-run:22:1001:tool:4001",
                NOW
        );
    }

    private static void assertRejected(CapabilityDispatchResult result, String code) {
        assertThat(result).isInstanceOfSatisfying(
                CapabilityRejected.class,
                rejected -> {
                    assertThat(rejected.policyCode()).isEqualTo(code);
                    assertThat(rejected.safeMessage()).isEqualTo(code);
                }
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

    private record CapabilityLookup(AgentMetadataLookup scope, AgentCapabilityRef ref) {
    }

    private record ToolMetric(String capabilityCode, String outcome, Duration duration) {
    }

    private record BindingMismatchCase(String label, ExpectedCapabilityBinding expected) {
    }

    private record ReturnedCapabilityCase(String label, AgentCapabilityVersion capability) {
    }

    private record TraceStart(String operation, AgentTraceAttributes attributes, RecordingTraceScope scope) {
    }

    private static final class RecordingCapabilityRepository implements AgentCapabilityRepository {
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


        private final List<AgentCapabilityVersion> versions = new ArrayList<>();
        private final List<CapabilityLookup> findVersionByRefCalls = new ArrayList<>();
        private final boolean enforceAccessScope;

        private RecordingCapabilityRepository(AgentCapabilityVersion... versions) {
            this(true, versions);
        }

        private RecordingCapabilityRepository(boolean enforceAccessScope, AgentCapabilityVersion... versions) {
            this.enforceAccessScope = enforceAccessScope;
            this.versions.addAll(List.of(versions));
        }

        private void replace(AgentCapabilityVersion version) {
            versions.removeIf(existing -> existing.ref().equals(version.ref()));
            versions.add(version);
        }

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
            versions.add(version);
        }

        @Override
        public Optional<AgentCapabilityVersion> findVisibleVersionById(AgentMetadataLookup scope, Long id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<AgentCapabilityVersion> findVisibleVersionByRef(AgentMetadataLookup scope, AgentCapabilityRef ref) {
            findVersionByRefCalls.add(new CapabilityLookup(scope, ref));
            return versions.stream()
                    .filter(version -> !enforceAccessScope || version.ref().equals(ref))
                    .filter(version -> !enforceAccessScope || isVisible(scope, version.scope()))
                    .findFirst();
        }

        @Override
        public List<AgentCapabilityVersion> findVisibleVersionsByIds(
                AgentMetadataLookup accessScope,
                List<Long> capabilityVersionIds
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<AgentCapabilityVersion> listVisiblePublishedVersions(
                AgentMetadataLookup accessScope,
                long afterIdExclusive,
                int limit
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean updateVersionStatusIfVersionMatches(AgentCapabilityVersion next, long expectedVersionNo) {
            throw new UnsupportedOperationException();
        }

        private static boolean isVisible(AgentMetadataLookup accessScope, MetadataOwner rowScope) {
            return accessScope.appId().equals(rowScope.appId())
                    && (rowScope.tenantId() == null || rowScope.tenantId().equals(accessScope.tenantId()));
        }
    }

    private static final class RecordingExecutor implements CapabilityExecutor {

        private final AgentCapabilityExecutionTarget target;
        private final List<AgentCapabilityVersion> supportedCapabilities = new ArrayList<>();
        private final List<CapabilityExecutionCommand> commands = new ArrayList<>();
        private RuntimeException failure;

        private RecordingExecutor(AgentCapabilityExecutionTarget target) {
            this.target = target;
        }

        @Override
        public AgentCapabilityExecutionTarget executionTarget() {
            return target;
        }

        @Override
        public boolean supports(AgentCapabilityVersion capabilityVersion) {
            supportedCapabilities.add(capabilityVersion);
            return true;
        }

        @Override
        public CapabilityDispatchResult execute(CapabilityExecutionCommand command) {
            if (failure != null) {
                throw failure;
            }
            commands.add(command);
            JsonNode output = OBJECT_MAPPER.createObjectNode()
                    .put("capabilityVersionId", command.capabilityVersion().id())
                    .put("arguments", command.proposedArguments().toString());
            return new CapabilityExecuted(
                    command.toolCallId(),
                    output,
                    AgentCanonicalJson.sha256Hex(output),
                    AgentUsageDelta.of(AgentBudgetUnit.TOOL_CALL, BigDecimal.ONE),
                    false
            );
        }
    }

    private static final class RecordingToolCallRepository implements AgentToolCallRepository {

        private final Map<Long, AgentToolCall> rows = new LinkedHashMap<>();
        private int findByIdCalls;
        private int updateCalls;

        @Override
        public void insert(AgentToolCall toolCall) {
            rows.put(toolCall.id(), toolCall);
        }

        @Override
        public Optional<AgentToolCall> findById(AgentRuntimeScope scope, Long toolCallId) {
            findByIdCalls++;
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
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean updateIfVersionMatches(AgentToolCall next, long expectedVersionNo) {
            updateCalls++;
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

        private void resetCounters() {
            findByIdCalls = 0;
            updateCalls = 0;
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

    private static final class RecordingApprovalRepository implements AgentApprovalRepository {

        private final Map<Long, AgentApproval> rows = new LinkedHashMap<>();
        private int findByIdCalls;
        private int insertCalls;
        private int updateCalls;

        @Override
        public void insert(AgentApproval approval) {
            insertCalls++;
            rows.put(approval.id(), approval);
        }

        @Override
        public Optional<AgentApproval> findById(AgentRuntimeScope scope, Long approvalId) {
            findByIdCalls++;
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
            updateCalls++;
            AgentApproval current = rows.get(next.id());
            if (current == null || current.versionNo() != expectedVersionNo) {
                return false;
            }
            rows.put(next.id(), next);
            return true;
        }

        private void resetCounters() {
            findByIdCalls = 0;
            insertCalls = 0;
            updateCalls = 0;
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
            return new AgentPayloadDigest(AgentCanonicalJson.sha256Hex(payload));
        }

        @Override
        public JsonNode decode(AgentPayloadContext context, AgentStoredPayload storedPayload) {
            return plaintextByDigest.get(storedPayload.digest()).deepCopy();
        }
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

        private final List<String> failedCodes = new ArrayList<>();
        private boolean closed;

        @Override
        public void succeed() {
        }

        @Override
        public void fail(String safeCode) {
            failedCodes.add(safeCode);
        }

        @Override
        public void close() {
            closed = true;
        }
    }
}
