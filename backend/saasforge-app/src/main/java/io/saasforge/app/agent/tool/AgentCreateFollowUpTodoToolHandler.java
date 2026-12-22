package io.saasforge.app.agent.tool;

import tools.jackson.databind.JsonNode;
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
import io.saasforge.security.PrincipalType;
import io.saasforge.todo.application.CreateTodoFromEventCommand;
import io.saasforge.todo.application.TodoApplicationService;
import io.saasforge.todo.domain.TodoItem;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class AgentCreateFollowUpTodoToolHandler implements LocalTrustedCapabilityBindingProvider {

    public static final String CAPABILITY_CODE = "platform.todo.create-follow-up";
    public static final String FOLLOW_UP_EVENT_TYPE = "AgentFollowUpRequested";
    public static final String FOLLOW_UP_RULE_CODE = "agent_follow_up";
    public static final String BIZ_TYPE = "AGENT_FOLLOW_UP";

    private static final String AGGREGATE_TYPE = "AGENT_RUN";

    private final TodoApplicationService todos;
    private final LocalTrustedCapabilityDefinition definition;

    public AgentCreateFollowUpTodoToolHandler(TodoApplicationService todos, String deploymentManifestDigest) {
        this.todos = Objects.requireNonNull(todos, "todos must not be null");
        this.definition = AgentTodoToolDefinitions.followUp(CAPABILITY_CODE, deploymentManifestDigest);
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
    public CapabilityDispatchResult execute(CapabilityExecutionCommand command) {
        CapabilityExecutionCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        JsonNode arguments = requiredCommand.proposedArguments();
        Map<String, String> variables = new LinkedHashMap<>();
        variables.put("assigneeUserId", assigneeUserId(requiredCommand));
        variables.put("title", requiredText(arguments, "title"));
        putOptional(variables, "summary", optionalText(arguments, "summary"));
        putOptional(variables, "bizId", optionalText(arguments, "bizId"));

        TodoItem item = todos.createFromEvent(new CreateTodoFromEventCommand(
                requiredCommand.context(),
                requiredCommand.idempotencyKey(),
                FOLLOW_UP_EVENT_TYPE,
                AGGREGATE_TYPE,
                requiredCommand.runId().toString(),
                variables
        ));

        return CapabilityResults.executed(
                requiredCommand.toolCallId(),
                safeItem(item),
                AgentUsageDelta.of(AgentBudgetUnit.TOOL_CALL, BigDecimal.ONE)
        );
    }

    private static String assigneeUserId(CapabilityExecutionCommand command) {
        if (command.context().actor().actorType() != PrincipalType.SYS_USER) {
            throw new IllegalArgumentException("agent follow-up todo requires SYS_USER principal");
        }
        return command.context().actor().actorId().toString();
    }

    private static void putOptional(Map<String, String> variables, String key, String value) {
        if (value != null) {
            variables.put(key, value);
        }
    }

    private static String requiredText(JsonNode arguments, String fieldName) {
        String value = optionalText(arguments, fieldName);
        if (value == null) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }

    private static String optionalText(JsonNode arguments, String fieldName) {
        JsonNode value = arguments == null ? null : arguments.path(fieldName);
        if (value == null || value.isMissingNode() || value.isNull()) {
            return null;
        }
        String text = value.asText();
        if (text == null || text.isBlank()) {
            return null;
        }
        return text.strip();
    }

    private static ObjectNode safeItem(TodoItem item) {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("id", item.id().toString());
        node.put("status", item.status().name());
        node.put("title", item.title());
        node.put("summary", item.summary());
        node.put("assigneeType", item.assigneeType().name());
        node.put("bizType", item.bizType());
        node.put("bizId", item.bizId());
        return node;
    }
}
