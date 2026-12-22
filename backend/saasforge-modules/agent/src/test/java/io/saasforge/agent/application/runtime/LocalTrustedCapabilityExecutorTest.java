package io.saasforge.agent.application.runtime;


import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecuted;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.agent.port.runtime.CapabilityRejected;
import io.saasforge.agent.port.runtime.CapabilityResults;
import io.saasforge.agent.port.runtime.LocalTrustedCapabilityHandler;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class LocalTrustedCapabilityExecutorTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final String HASH = "b".repeat(64);
    private static final Long APP_ID = 22L;
    private static final Long TENANT_ID = 11L;
    private static final AgentCapabilityRef TODO_REF = AgentCapabilityRef.of("platform.todo.list-own-open", 1);
    private static final Instant NOW = Instant.parse("2026-08-27T04:05:00Z");

    @Test
    void supportRequiresOneRegisteredLocalHandler() {
        LocalTrustedCapabilityExecutor executor = new LocalTrustedCapabilityExecutor(List.of());

        assertThat(executor.executionTarget()).isEqualTo(AgentCapabilityExecutionTarget.LOCAL_TRUSTED);
        assertThat(executor.supports(capabilityVersion(AgentCapabilityExecutionTarget.LOCAL_TRUSTED))).isFalse();
        var handler = new RecordingHandler(TODO_REF);
        assertThat(new LocalTrustedCapabilityExecutor(List.of(handler)).supports(capabilityVersion(AgentCapabilityExecutionTarget.LOCAL_TRUSTED))).isTrue();
        assertThat(new LocalTrustedCapabilityExecutor(List.of(handler, handler)).supports(capabilityVersion(AgentCapabilityExecutionTarget.LOCAL_TRUSTED))).isFalse();
        assertThat(executor.supports(capabilityVersion(AgentCapabilityExecutionTarget.MCP))).isFalse();
    }

    @Test
    void executeRoutesToSingleSupportingHandlerAndReturnsCanonicalExecutedResult() {
        RecordingHandler handler = new RecordingHandler(TODO_REF);
        LocalTrustedCapabilityExecutor executor = new LocalTrustedCapabilityExecutor(List.of(handler));

        CapabilityDispatchResult result = executor.execute(executionCommand(
                capabilityVersion(AgentCapabilityExecutionTarget.LOCAL_TRUSTED),
                OBJECT_MAPPER.createObjectNode().put("status", "OPEN")
        ));

        assertThat(result).isInstanceOf(CapabilityExecuted.class);
        CapabilityExecuted executed = (CapabilityExecuted) result;
        assertThat(executed.toolCallId()).isEqualTo(3001L);
        assertThat(executed.output().path("handler").asText()).isEqualTo(TODO_REF.capabilityCode());
        assertThat(executed.outputDigest()).isEqualTo(AgentCanonicalJson.sha256Hex(executed.output()));
        assertThat(executed.usage().amounts()).containsEntry(AgentBudgetUnit.TOOL_CALL, BigDecimal.ONE);
        assertThat(handler.commands).hasSize(1);
        assertThat(handler.commands.getFirst().context().appId()).isEqualTo(APP_ID);
        assertThat(handler.commands.getFirst().proposedArguments().path("status").asText()).isEqualTo("OPEN");
    }

    @Test
    void executeRejectsNoHandlerAndAmbiguousHandlersSafely() {
        CapabilityExecutionCommand command = executionCommand(
                capabilityVersion(AgentCapabilityExecutionTarget.LOCAL_TRUSTED),
                OBJECT_MAPPER.createObjectNode()
        );

        assertRejected(new LocalTrustedCapabilityExecutor(List.of()).execute(command),
                "AGENT_LOCAL_TRUSTED_HANDLER_UNAVAILABLE");
        assertRejected(new LocalTrustedCapabilityExecutor(List.of(
                new RecordingHandler(TODO_REF),
                new RecordingHandler(TODO_REF)
        )).execute(command), "AGENT_LOCAL_TRUSTED_HANDLER_AMBIGUOUS");
    }

    @Test
    void capabilityResultsBuildsSafeExecutedAndRejectedResults() {
        JsonNode output = OBJECT_MAPPER.createObjectNode().put("count", 2);

        CapabilityExecuted executed = CapabilityResults.executed(
                3001L,
                output,
                AgentUsageDelta.of(AgentBudgetUnit.OUTPUT_BYTE, BigDecimal.TEN),
                true
        );
        CapabilityRejected rejected = CapabilityResults.rejected(
                3001L,
                "AGENT_TEST_POLICY_DENIED",
                "safe message"
        );

        assertThat(executed.outputDigest()).isEqualTo(AgentCanonicalJson.sha256Hex(output));
        assertThat(executed.toString()).doesNotContain("count");
        assertThat(executed.budgetOverrun()).isTrue();
        assertThat(rejected.policyCode()).isEqualTo("AGENT_TEST_POLICY_DENIED");
        assertThat(rejected.safeMessage()).isEqualTo("safe message");
    }

    private static void assertRejected(CapabilityDispatchResult result, String code) {
        assertThat(result).isInstanceOf(CapabilityRejected.class);
        assertThat(((CapabilityRejected) result).policyCode()).isEqualTo(code);
    }

    private static CapabilityExecutionCommand executionCommand(
            AgentCapabilityVersion capabilityVersion,
            JsonNode arguments
    ) {
        return new CapabilityExecutionCommand(
                securityContext(),
                capabilityVersion,
                1001L,
                2001L,
                3001L,
                4001L,
                arguments,
                "agent-run:22:1001:tool:3001"
        );
    }

    private static SecurityContext securityContext() {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant", "BUSINESS", "Tenant", 1L),
                new AppContext(APP_ID, "platform", "Platform Console", 1L),
                Set.of(TENANT_ID),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of("agent-user"),
                Set.of("agent:todo:read"),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-1",
                AuthenticationMethod.BEARER,
                9001L
        );
    }

    private static AgentCapabilityVersion capabilityVersion(AgentCapabilityExecutionTarget executionTarget) {
        return new AgentCapabilityVersion(
                7001L,
                MetadataOwner.tenant(APP_ID, TENANT_ID),
                6001L,
                TODO_REF,
                AgentCapabilityKind.TOOL,
                executionTarget,
                AgentCapabilityVersionStatus.ACTIVE,
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                AgentDataClassification.INTERNAL,
                Set.of("agent:todo:read"),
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
                0L
        );
    }

    private static final class RecordingHandler implements LocalTrustedCapabilityHandler {

        private final AgentCapabilityRef ref;
        private final List<CapabilityExecutionCommand> commands = new ArrayList<>();

        private RecordingHandler(AgentCapabilityRef ref) {
            this.ref = ref;
        }

        @Override
        public boolean supportsDefinition(io.saasforge.agent.core.capability.AgentCapabilityDeclaration declaration) {
            return ref.capabilityCode().equals(declaration.code());
        }
        @Override
        public String deploymentRevision(io.saasforge.agent.core.capability.AgentCapabilityDeclaration declaration) {
            return io.saasforge.agent.core.capability.AgentCapabilityContentHasher.sha256Hex(declaration.specification());
        }
        @Override
        public boolean supports(AgentCapabilityVersion capabilityVersion) {
            return ref.equals(capabilityVersion.ref());
        }

        @Override
        public CapabilityDispatchResult execute(CapabilityExecutionCommand command) {
            commands.add(command);
            JsonNode output = OBJECT_MAPPER.createObjectNode()
                    .put("handler", command.capabilityVersion().ref().capabilityCode())
                    .put("status", command.proposedArguments().path("status").asText());
            return CapabilityResults.executed(
                    command.toolCallId(),
                    output,
                    AgentUsageDelta.of(AgentBudgetUnit.TOOL_CALL, BigDecimal.ONE)
            );
        }
    }
}
