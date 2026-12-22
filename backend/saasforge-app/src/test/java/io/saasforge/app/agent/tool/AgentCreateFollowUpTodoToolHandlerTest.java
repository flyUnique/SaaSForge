package io.saasforge.app.agent.tool;


import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.runtime.CapabilityExecuted;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.todo.application.CreateTodoFromEventCommand;
import io.saasforge.todo.application.TodoApplicationService;
import io.saasforge.todo.domain.TodoAssigneeType;
import io.saasforge.todo.domain.TodoItem;
import io.saasforge.todo.domain.TodoPriority;
import io.saasforge.todo.domain.TodoStatus;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentCreateFollowUpTodoToolHandlerTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Long APP_ID = 22L;
    private static final Long TENANT_ID = 11L;
    private static final Long PRINCIPAL_ID = 501L;
    private static final Instant NOW = Instant.parse("2026-08-27T10:20:00Z");
    private static final String HASH = "a".repeat(64);

    @Test
    void supportsOnlyExactLocalTrustedCreateFollowUpCapability() {
        AgentCreateFollowUpTodoToolHandler handler = new AgentCreateFollowUpTodoToolHandler(
                mock(TodoApplicationService.class), "f".repeat(64)
        );

        assertThat(handler.supports(capabilityVersion(
                io.saasforge.agent.core.capability.AgentCapabilityRef.of(AgentCreateFollowUpTodoToolHandler.CAPABILITY_CODE, 1),
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED
        ))).isTrue();
        assertThat(handler.supports(capabilityVersion(
                AgentCapabilityRef.of("platform.todo.list-own-open", 1),
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED
        ))).isFalse();
        assertThat(handler.supports(capabilityVersion(
                io.saasforge.agent.core.capability.AgentCapabilityRef.of(AgentCreateFollowUpTodoToolHandler.CAPABILITY_CODE, 1),
                AgentCapabilityExecutionTarget.MCP
        ))).isFalse();
    }

    @Test
    void createsFollowUpTodoThroughApplicationServiceWithSafeProjectionAndUsage() {
        TodoApplicationService todos = mock(TodoApplicationService.class);
        when(todos.createFromEvent(org.mockito.ArgumentMatchers.any(CreateTodoFromEventCommand.class)))
                .thenReturn(todo());
        AgentCreateFollowUpTodoToolHandler handler = new AgentCreateFollowUpTodoToolHandler(todos, "f".repeat(64));

        CapabilityExecuted result = (CapabilityExecuted) handler.execute(new CapabilityExecutionCommand(
                securityContext(),
                capabilityVersion(
                        io.saasforge.agent.core.capability.AgentCapabilityRef.of(AgentCreateFollowUpTodoToolHandler.CAPABILITY_CODE, 1),
                        AgentCapabilityExecutionTarget.LOCAL_TRUSTED
                ),
                1001L,
                2001L,
                3001L,
                4001L,
                OBJECT_MAPPER.createObjectNode()
                        .put("title", "Call client")
                        .put("summary", "Ask for missing KYC document")
                        .put("bizId", "customer-42"),
                "agent-run:22:1001:tool:3001"
        ));

        ArgumentCaptor<CreateTodoFromEventCommand> command = ArgumentCaptor.forClass(CreateTodoFromEventCommand.class);
        verify(todos).createFromEvent(command.capture());
        assertThat(command.getValue().context()).isEqualTo(securityContext());
        assertThat(command.getValue().eventType()).isEqualTo(AgentCreateFollowUpTodoToolHandler.FOLLOW_UP_EVENT_TYPE);
        assertThat(command.getValue().eventId()).isEqualTo("agent-run:22:1001:tool:3001");
        assertThat(command.getValue().aggregateType()).isEqualTo("AGENT_RUN");
        assertThat(command.getValue().aggregateId()).isEqualTo("1001");
        assertThat(command.getValue().variables()).containsEntry("assigneeUserId", PRINCIPAL_ID.toString());
        assertThat(command.getValue().variables()).containsEntry("title", "Call client");
        assertThat(command.getValue().variables()).containsEntry("summary", "Ask for missing KYC document");
        assertThat(command.getValue().variables()).containsEntry("bizId", "customer-42");

        assertThat(result.toolCallId()).isEqualTo(3001L);
        assertThat(result.output().path("id").asText()).isEqualTo("9001");
        assertThat(result.output().path("status").asText()).isEqualTo(TodoStatus.OPEN.name());
        assertThat(result.output().path("title").asText()).isEqualTo("Call client");
        assertThat(result.output().path("summary").asText()).isEqualTo("Ask for missing KYC document");
        assertThat(result.output().path("assigneeType").asText()).isEqualTo(TodoAssigneeType.USER.name());
        assertThat(result.output().path("bizType").asText()).isEqualTo("AGENT_FOLLOW_UP");
        assertThat(result.output().path("bizId").asText()).isEqualTo("customer-42");
        assertThat(result.usage().amounts()).containsEntry(AgentBudgetUnit.TOOL_CALL, BigDecimal.ONE);
    }

    private static TodoItem todo() {
        return TodoItem.open(9001L, TENANT_ID, 1L, "Call client", "Ask for missing KYC document", TodoPriority.NORMAL, TodoAssigneeType.USER, PRINCIPAL_ID, null, "AGENT_FOLLOW_UP", "customer-42", AgentCreateFollowUpTodoToolHandler.FOLLOW_UP_EVENT_TYPE, "agent-run:22:1001:tool:3001", AgentCreateFollowUpTodoToolHandler.FOLLOW_UP_RULE_CODE, AgentCreateFollowUpTodoToolHandler.FOLLOW_UP_RULE_CODE + ":agent-run:22:1001:tool:3001", "{}", NOW);
    }

    private static AgentCapabilityVersion capabilityVersion(
            AgentCapabilityRef ref,
            AgentCapabilityExecutionTarget executionTarget
    ) {
        var declaration = AgentTodoToolDefinitions.followUp(AgentCreateFollowUpTodoToolHandler.CAPABILITY_CODE, "f".repeat(64));
        return new AgentCapabilityVersion(
                7001L,
                MetadataOwner.tenant(APP_ID, TENANT_ID),
                6001L,
                ref,
                AgentCapabilityKind.TOOL,
                executionTarget,
                AgentCapabilityVersionStatus.ACTIVE,
                declaration.inputSchema(),
                declaration.outputSchema(),
                io.saasforge.agent.core.thread.AgentDataClassification.INTERNAL,
                Set.of("agent:tool-todo:create-follow-up"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                Set.of("agent"),
                AgentCapabilityRiskLevel.BUSINESS_MUTATION,
                AgentApprovalMode.SINGLE,
                AgentCapabilityIdempotencyMode.IDEMPOTENCY_KEY_REQUIRED,
                OBJECT_MAPPER.createObjectNode(),
                OBJECT_MAPPER.createObjectNode(),
                30_000L,
                4096L,
                4096L,
                null,
                HASH,
                PRINCIPAL_ID,
                NOW,
                null,
                null,
                NOW,
                NOW,
                0L
        );
    }

    private static SecurityContext securityContext() {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant", "BUSINESS", "Tenant", 1L),
                new AppContext(APP_ID, "platform", "Platform Console", 1L),
                Set.of(TENANT_ID),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, PRINCIPAL_ID, "Ada", "INTERNAL"),
                Set.of("agent-user"),
                Set.of("agent:tool-todo:create-follow-up"),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-1",
                AuthenticationMethod.BEARER,
                9001L
        );
    }
}
