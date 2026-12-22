package io.saasforge.app.agent.tool;


import tools.jackson.databind.JsonNode;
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
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecuted;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.todo.application.TodoPageQuery;
import io.saasforge.todo.application.TodoPage;
import io.saasforge.todo.application.TodoApplicationService;
import io.saasforge.todo.domain.TodoAssigneeType;
import io.saasforge.todo.domain.TodoItem;
import io.saasforge.todo.domain.TodoPriority;
import io.saasforge.todo.domain.TodoStatus;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentOpenTodoListToolHandlerTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Long APP_ID = 22L;
    private static final Long TENANT_ID = 11L;
    private static final AgentCapabilityRef TODO_REF = AgentCapabilityRef.of("platform.todo.list-own-open", 1);
    private static final Instant NOW = Instant.parse("2026-08-27T04:00:00Z");

    @Test
    void supportsOnlyExactLocalTrustedTodoCapability() {
        AgentOpenTodoListToolHandler handler = new AgentOpenTodoListToolHandler(mock(TodoApplicationService.class), "f".repeat(64));

        assertThat(handler.supports(capabilityVersion(TODO_REF, AgentCapabilityExecutionTarget.LOCAL_TRUSTED)))
                .isTrue();
        assertThat(handler.supportsReadOnlySample(capabilityVersion(TODO_REF, AgentCapabilityExecutionTarget.LOCAL_TRUSTED)))
                .isTrue();
        assertThat(handler.supports(capabilityVersion(
                AgentCapabilityRef.of("platform.todo.list-own-open", 2),
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED
        ))).isTrue();
        assertThat(handler.supports(capabilityVersion(TODO_REF, AgentCapabilityExecutionTarget.MCP)))
                .isFalse();
    }

    @Test
    void listsVisibleOpenTodosWithSafeProjectionAndBoundedLimit() {
        TodoApplicationService todos = mock(TodoApplicationService.class);
        List<TodoItem> items = new ArrayList<>();
        items.add(todo(101L, "Incorporation review", "Review client documents", TodoPriority.HIGH, false));
        items.add(todo(102L, "Annual return", "Prepare NAR1", TodoPriority.NORMAL, true));
        items.add(todo(103L, "Hidden by limit", "Should not be returned", TodoPriority.LOW, false));
        when(todos.listTodosPage(any(TodoPageQuery.class))).thenReturn(new TodoPage(items, items.size()));
        AgentOpenTodoListToolHandler handler = new AgentOpenTodoListToolHandler(todos, "f".repeat(64));
        SecurityContext context = securityContext();

        CapabilityDispatchResult result = handler.execute(new CapabilityExecutionCommand(
                context,
                capabilityVersion(TODO_REF, AgentCapabilityExecutionTarget.LOCAL_TRUSTED),
                1001L,
                2001L,
                3001L,
                4001L,
                OBJECT_MAPPER.createObjectNode().put("limit", 2),
                "agent-run:22:1001:tool:3001"
        ));

        ArgumentCaptor<TodoPageQuery> query = ArgumentCaptor.forClass(TodoPageQuery.class);
        verify(todos).listTodosPage(query.capture());
        assertThat(query.getValue().context()).isSameAs(context);
        assertThat(query.getValue().status()).isEqualTo(TodoStatus.OPEN);
        assertThat(query.getValue().pageNo()).isEqualTo(1);
        assertThat(query.getValue().pageSize()).isEqualTo(2);
        assertThat(result).isInstanceOf(CapabilityExecuted.class);
        CapabilityExecuted executed = (CapabilityExecuted) result;
        assertThat(executed.toolCallId()).isEqualTo(3001L);
        assertThat(executed.outputDigest()).isEqualTo(AgentCanonicalJson.sha256Hex(executed.output()));
        assertThat(executed.usage().amounts()).containsEntry(AgentBudgetUnit.TOOL_CALL, BigDecimal.ONE);
        JsonNode output = executed.output();
        assertThat(output.path("status").asText()).isEqualTo("OPEN");
        assertThat(output.path("count").asInt()).isEqualTo(3);
        assertThat(output.path("returnedCount").asInt()).isEqualTo(2);
        assertThat(output.path("items")).hasSize(2);
        assertThat(output.path("items").get(0).path("id").asText()).isEqualTo("101");
        assertThat(output.path("items").get(0).path("priority").asText()).isEqualTo("HIGH");
        assertThat(output.path("items").get(0).path("read").asBoolean()).isFalse();
        assertThat(output.path("items").get(1).path("id").asText()).isEqualTo("102");
        assertThat(output.path("items").get(1).path("read").asBoolean()).isTrue();
        assertThat(output.toString())
                .doesNotContain("actionPayload")
                .doesNotContain("secret-token");
    }

    @Test
    void clampsLimitToSafeDefaultBounds() {
        TodoApplicationService todos = mock(TodoApplicationService.class);
        List<TodoItem> items = new ArrayList<>();
        for (long id = 1; id <= 55; id++) {
            items.add(todo(id, "Todo " + id, "Summary " + id, TodoPriority.NORMAL, false));
        }
        when(todos.listTodosPage(any(TodoPageQuery.class))).thenReturn(new TodoPage(items, items.size()));
        AgentOpenTodoListToolHandler handler = new AgentOpenTodoListToolHandler(todos, "f".repeat(64));

        CapabilityExecuted executed = (CapabilityExecuted) handler.execute(new CapabilityExecutionCommand(
                securityContext(),
                capabilityVersion(TODO_REF, AgentCapabilityExecutionTarget.LOCAL_TRUSTED),
                1001L,
                2001L,
                3001L,
                4001L,
                OBJECT_MAPPER.createObjectNode().put("limit", 999),
                "agent-run:22:1001:tool:3001"
        ));

        assertThat(executed.output().path("count").asInt()).isEqualTo(55);
        assertThat(executed.output().path("returnedCount").asInt()).isEqualTo(50);
        assertThat(executed.output().path("items")).hasSize(50);
    }

    private static TodoItem todo(
            Long id,
            String title,
            String summary,
            TodoPriority priority,
            boolean read
    ) {
        TodoItem item = TodoItem.open(id, TENANT_ID, 1L, title, summary, priority, TodoAssigneeType.USER, 501L, null, "company_registration_order", "ORD-" + id, "order.event", "evt-" + id, "rule-" + id, "todo-" + id, "{\"token\":\"secret-token\"}", NOW.plusSeconds(id));
        return read ? item.markRead(NOW.plusSeconds(id + 1)) : item;
    }

    private static AgentCapabilityVersion capabilityVersion(
            AgentCapabilityRef ref,
            AgentCapabilityExecutionTarget executionTarget
    ) {
        var declaration = AgentTodoToolDefinitions.openList(AgentOpenTodoListToolHandler.CAPABILITY_CODE, "f".repeat(64));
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
                AgentDataClassification.INTERNAL,
                Set.of("agent:tool-todo:read-open"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                Set.of("agent"),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE,
                AgentCapabilityIdempotencyMode.IDEMPOTENT,
                OBJECT_MAPPER.createObjectNode(),
                OBJECT_MAPPER.createObjectNode(),
                5_000L,
                1_024L,
                65_536L,
                null,
                "b".repeat(64),
                501L,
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
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of("agent-user"),
                Set.of("agent:tool-todo:read-open"),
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
