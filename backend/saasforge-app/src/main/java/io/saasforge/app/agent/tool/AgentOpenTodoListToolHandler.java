package io.saasforge.app.agent.tool;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.agent.port.runtime.CapabilityResults;
import io.saasforge.agent.port.runtime.LocalTrustedCapabilityBindingProvider;
import io.saasforge.agent.port.runtime.LocalTrustedCapabilityDefinition;
import io.saasforge.todo.application.TodoPageQuery;
import io.saasforge.todo.application.TodoPage;
import io.saasforge.todo.application.TodoApplicationService;
import io.saasforge.todo.domain.TodoItem;
import io.saasforge.todo.domain.TodoStatus;

import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

public final class AgentOpenTodoListToolHandler implements LocalTrustedCapabilityBindingProvider {

    public static final String CAPABILITY_CODE = "platform.todo.list-own-open";

    private static final int DEFAULT_LIMIT = 20;
    private static final int MIN_LIMIT = 1;
    private static final int MAX_LIMIT = 50;

    private final TodoApplicationService todos;
    private final LocalTrustedCapabilityDefinition definition;

    public AgentOpenTodoListToolHandler(TodoApplicationService todos, String deploymentManifestDigest) {
        this.todos = Objects.requireNonNull(todos, "todos must not be null");
        this.definition = AgentTodoToolDefinitions.openList(CAPABILITY_CODE, deploymentManifestDigest);
    }

    @Override
    public LocalTrustedCapabilityDefinition definition() { return definition; }

    @Override
    public boolean supports(AgentCapabilityVersion capabilityVersion) {
        AgentCapabilityVersion requiredCapability = Objects.requireNonNull(
                capabilityVersion,
                "capabilityVersion must not be null"
        );
        return supportsDefinition(new io.saasforge.agent.core.capability.AgentCapabilityDeclaration(
                requiredCapability.ref().capabilityCode(), "Registered local tool", requiredCapability.kind(),
                io.saasforge.agent.core.capability.AgentCapabilitySpecification.from(requiredCapability)));
    }

    @Override
    public boolean supportsReadOnlySample(AgentCapabilityVersion capabilityVersion) {
        return supports(capabilityVersion);
    }

    @Override
    public CapabilityDispatchResult execute(CapabilityExecutionCommand command) {
        CapabilityExecutionCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        int limit = limit(requiredCommand.proposedArguments());
        TodoPage visibleOpenTodos = todos.listTodosPage(new TodoPageQuery(
                requiredCommand.context(), TodoStatus.OPEN, 1, limit));
        ObjectNode output = JsonNodeFactory.instance.objectNode();
        output.put("status", TodoStatus.OPEN.name());
        output.put("count", visibleOpenTodos.total());
        ArrayNode items = output.putArray("items");
        visibleOpenTodos.items().stream()
                .limit(limit)
                .map(AgentOpenTodoListToolHandler::safeItem)
                .forEach(items::add);
        output.put("returnedCount", items.size());
        return CapabilityResults.executed(
                requiredCommand.toolCallId(),
                output,
                AgentUsageDelta.of(AgentBudgetUnit.TOOL_CALL, BigDecimal.ONE)
        );
    }

    private static int limit(JsonNode arguments) {
        JsonNode value = arguments == null ? null : arguments.path("limit");
        if (value == null || value.isMissingNode() || !value.canConvertToInt()) {
            return DEFAULT_LIMIT;
        }
        return Math.max(MIN_LIMIT, Math.min(MAX_LIMIT, value.asInt()));
    }

    private static ObjectNode safeItem(TodoItem item) {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("id", item.id().toString());
        node.put("title", item.title());
        node.put("summary", item.summary());
        node.put("priority", item.priority().name());
        node.put("assigneeType", item.assigneeType().name());
        node.put("bizType", item.bizType());
        node.put("bizId", item.bizId());
        node.put("openedAt", DateTimeFormatter.ISO_INSTANT.format(item.openedAt()));
        node.put("read", item.readAt() != null);
        return node;
    }
}
