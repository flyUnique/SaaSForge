package io.saasforge.agent.port.runtime;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.context.AgentContextItem;
import io.saasforge.agent.core.context.AgentContextReduction;
import io.saasforge.agent.core.context.AgentContextRole;
import io.saasforge.agent.core.context.AgentContextSource;
import io.saasforge.agent.core.context.AgentContextTrustLevel;
import io.saasforge.agent.core.payload.AgentPayloadContext;
import io.saasforge.agent.core.payload.AgentPayloadContexts;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

class AgentRuntimePortContractTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(11L, 22L);
    private static final String DIGEST = "a".repeat(64);
    private static final Instant NOW = Instant.parse("2026-08-27T03:30:00Z");

    @Test
    void usageDeltaDefensivelyCopiesAndRejectsNegativeAmounts() {
        Map<AgentBudgetUnit, BigDecimal> amounts = new EnumMap<>(AgentBudgetUnit.class);
        amounts.put(AgentBudgetUnit.INPUT_TOKEN, BigDecimal.TEN);

        AgentUsageDelta delta = new AgentUsageDelta(amounts);
        amounts.put(AgentBudgetUnit.INPUT_TOKEN, BigDecimal.ONE);

        assertThat(delta.amounts()).containsEntry(AgentBudgetUnit.INPUT_TOKEN, BigDecimal.TEN);
        assertThat(delta.amounts()).doesNotContainValue(BigDecimal.ZERO);
        assertThat(AgentUsageDelta.empty().amounts()).isEmpty();
        assertThat(AgentUsageDelta.of(AgentBudgetUnit.OUTPUT_TOKEN, BigDecimal.ZERO).amounts())
                .isEmpty();
        assertThatThrownBy(
                        () ->
                                AgentUsageDelta.of(
                                        AgentBudgetUnit.OUTPUT_TOKEN, BigDecimal.valueOf(-1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("amount");
    }

    @Test
    void contextItemRedactsContentAndCarriesFilterableMetadata() {
        AgentContextItem item =
                new AgentContextItem(
                        "message:1",
                        AgentContextSource.THREAD_MESSAGE,
                        AgentContextTrustLevel.USER_INPUT,
                        AgentDataClassification.CONFIDENTIAL,
                        AgentContextReduction.FULL,
                        AgentContextRole.USER,
                        "plain user secret",
                        DIGEST,
                        null,
                        null,
                        null,
                        1L);

        assertThat(item.content()).isEqualTo("plain user secret");
        assertThat(item.toString())
                .contains("itemKey=message:1", "source=THREAD_MESSAGE", "digest=" + DIGEST);
        assertThat(item.toString()).doesNotContain("plain user secret");
        assertThatThrownBy(
                        () ->
                                new AgentContextItem(
                                        "tool:1",
                                        AgentContextSource.TOOL_RESULT,
                                        AgentContextTrustLevel.TOOL_RESULT_UNTRUSTED,
                                        AgentDataClassification.INTERNAL,
                                        AgentContextReduction.FULL,
                                        AgentContextRole.TOOL,
                                        "content",
                                        DIGEST,
                                        null,
                                        99L,
                                        null,
                                        2L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("toolName");
    }

    @Test
    void sensitivePayloadContextsCentralizeRuntimeAad() {
        AgentPayloadContext message =
                AgentPayloadContexts.messageContent(SCOPE, 101L);
        AgentPayloadContext toolArguments =
                AgentPayloadContexts.toolArguments(SCOPE, 201L);
        AgentPayloadContext toolResult =
                AgentPayloadContexts.toolResult(SCOPE, 201L);
        AgentPayloadContext approval =
                AgentPayloadContexts.approvalFrozenArguments(SCOPE, 301L);

        assertThat(message.aggregateType()).isEqualTo("MESSAGE");
        assertThat(message.purpose()).isEqualTo("CONTENT");
        assertThat(toolArguments.aggregateType()).isEqualTo("TOOL_CALL");
        assertThat(toolArguments.purpose()).isEqualTo("ARGUMENTS");
        assertThat(toolResult.purpose()).isEqualTo("RESULT");
        assertThat(approval.aggregateType()).isEqualTo("APPROVAL");
        assertThat(approval.purpose()).isEqualTo("FROZEN_ARGUMENTS");
    }

    @Test
    void capabilityCommandsAndResultsDeepCopyJsonAndRedactToString() {
        JsonNode arguments = OBJECT_MAPPER.createObjectNode().put("secret", "raw-arguments");
        CapabilityDispatchCommand command =
                new CapabilityDispatchCommand(
                        securityContext(),
                        1001L,
                        5001L,
                        2001L,
                        3001L,
                        4001L,
                        "platform.todo.create",
                        1,
                        arguments,
                        NOW.plusSeconds(60),
                        "agent-run:22:1001:tool:3001");
        ((tools.jackson.databind.node.ObjectNode) arguments).put("secret", "mutated");

        assertThat(command.proposedArguments().get("secret").asText()).isEqualTo("raw-arguments");
        assertThat(command.toString()).doesNotContain("raw-arguments");

        JsonNode output = OBJECT_MAPPER.createObjectNode().put("secret", "raw-output");
        CapabilityExecuted executed =
                new CapabilityExecuted(
                        3001L,
                        output,
                        DIGEST,
                        AgentUsageDelta.of(AgentBudgetUnit.TOOL_CALL, BigDecimal.ONE),
                        false);
        ((tools.jackson.databind.node.ObjectNode) output).put("secret", "mutated");

        assertThat(executed.output().get("secret").asText()).isEqualTo("raw-output");
        assertThat(executed.toString()).doesNotContain("raw-output");
        assertThat(
                        CapabilityResults.executed(
                                        3001L, executed.output(), AgentUsageDelta.empty())
                                .outputDigest())
                .isEqualTo(
                        io.saasforge.agent.core.crypto.AgentCanonicalJson.sha256Hex(
                                executed.output()));
        assertThat(
                        new CapabilityApprovalRequired(
                                        3001L, 5001L, Instant.parse("2026-08-26T12:00:00Z"))
                                .toolCallId())
                .isEqualTo(3001L);
        assertThat(
                        new CapabilityRejected(3001L, "AGENT_CAPABILITY_REJECTED", "not allowed")
                                .policyCode())
                .isEqualTo("AGENT_CAPABILITY_REJECTED");
        assertThat(CapabilityResults.rejected(3001L, "AGENT_CAPABILITY_REJECTED").safeMessage())
                .isEqualTo("AGENT_CAPABILITY_REJECTED");
    }

    @Test
    void capabilityExecutionCommandCarriesResolvedVersionAndRedactsArguments() {
        JsonNode arguments = OBJECT_MAPPER.createObjectNode().put("secret", "raw-arguments");
        CapabilityExecutionCommand command =
                new CapabilityExecutionCommand(
                        securityContext(),
                        capabilityVersion("platform.todo.create", 1),
                        1001L,
                        2001L,
                        3001L,
                        4001L,
                        arguments,
                        "agent-run:22:1001:tool:3001");
        ((tools.jackson.databind.node.ObjectNode) arguments).put("secret", "mutated");

        assertThat(command.capabilityVersion().ref())
                .isEqualTo(AgentCapabilityRef.of("platform.todo.create", 1));
        assertThat(command.proposedArguments().get("secret").asText()).isEqualTo("raw-arguments");
        assertThat(command.toString()).contains("LOCAL_TRUSTED");
        assertThat(command.toString()).doesNotContain("raw-arguments");
    }

    @Test
    void runtimePortMethodSignaturesAreStable() throws Exception {
        assertMethod(
                AgentRuntimeGovernancePort.class,
                "reserveNativeModelCall",
                AgentNativeModelReservation.class,
                ReserveAgentNativeModelCall.class);
        assertMethod(
                AgentRuntimeGovernancePort.class,
                "settleModelTurn",
                AgentUsageSettlement.class,
                SettleAgentModelTurnCommand.class);
        assertMethod(
                AgentRuntimeGovernancePort.class,
                "releaseModelTurn",
                void.class,
                ReleaseAgentModelTurnCommand.class);
        assertMethod(
                CapabilityGateway.class,
                "dispatch",
                CapabilityDispatchResult.class,
                CapabilityDispatchCommand.class);
        assertMethod(
                CapabilityExecutor.class, "executionTarget", AgentCapabilityExecutionTarget.class);
        assertMethod(
                CapabilityExecutor.class, "supports", boolean.class, AgentCapabilityVersion.class);
        assertMethod(
                CapabilityExecutor.class,
                "execute",
                CapabilityDispatchResult.class,
                CapabilityExecutionCommand.class);
        assertMethod(
                LocalTrustedCapabilityHandler.class,
                "supports",
                boolean.class,
                AgentCapabilityVersion.class);
        assertMethod(
                LocalTrustedCapabilityHandler.class,
                "execute",
                CapabilityDispatchResult.class,
                CapabilityExecutionCommand.class);
    }

    private static AgentCapabilityVersion capabilityVersion(String code, int version) {
        return new AgentCapabilityVersion(
                7001L,
                io.saasforge.metadata.MetadataOwner.tenant(22L, 11L),
                6001L,
                AgentCapabilityRef.of(code, version),
                io.saasforge.agent.core.capability.AgentCapabilityKind.TOOL,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                io.saasforge.agent.core.capability.AgentCapabilityVersionStatus.ACTIVE,
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                AgentDataClassification.INTERNAL,
                Set.of("agent:run"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                Set.of("agent"),
                io.saasforge.agent.core.capability.AgentCapabilityRiskLevel.READ_ONLY,
                io.saasforge.agent.core.approval.AgentApprovalMode.NONE,
                io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode
                        .IDEMPOTENCY_KEY_REQUIRED,
                OBJECT_MAPPER.createObjectNode(),
                OBJECT_MAPPER.createObjectNode(),
                30_000L,
                4096L,
                4096L,
                null,
                DIGEST,
                501L,
                Instant.parse("2026-08-26T12:00:00Z"),
                null,
                null,
                Instant.parse("2026-08-26T12:00:00Z"),
                Instant.parse("2026-08-26T12:00:00Z"),
                0L);
    }

    private static SecurityContext securityContext() {
        return new SecurityContext(
                new TenantContext(11L, "tenant", "BUSINESS", "Tenant", 1L),
                new AppContext(22L, "platform", "Platform Console", 1L),
                Set.of(11L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of("agent-admin"),
                Set.of("agent:run"),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-1",
                AuthenticationMethod.BEARER,
                9001L);
    }

    private static void assertMethod(
            Class<?> type, String name, Class<?> returnType, Class<?>... parameterTypes)
            throws NoSuchMethodException {
        Method method = type.getMethod(name, parameterTypes);
        assertThat(method.getReturnType()).isEqualTo(returnType);
    }
}
