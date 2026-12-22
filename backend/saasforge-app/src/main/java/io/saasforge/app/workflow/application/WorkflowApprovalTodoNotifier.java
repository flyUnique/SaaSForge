package io.saasforge.app.workflow.application;

import io.saasforge.todo.domain.TodoAssigneeType;
import io.saasforge.todo.domain.TodoCloseReason;
import io.saasforge.todo.domain.TodoClosedByType;
import io.saasforge.todo.domain.TodoItem;
import io.saasforge.todo.domain.TodoPriority;
import io.saasforge.todo.port.TodoRepository;
import io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotification;
import io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;

public final class WorkflowApprovalTodoNotifier implements WorkflowApprovalTaskNotifier {

    private static final String BIZ_TYPE = "workflow_approval";
    private static final String RULE_CODE = "workflow_approval";

    private final TodoRepository todoRepository;
    private final LongSupplier idSupplier;
    private final Clock clock;

    public WorkflowApprovalTodoNotifier(TodoRepository todoRepository, LongSupplier idSupplier, Clock clock) {
        this.todoRepository = Objects.requireNonNull(todoRepository, "todoRepository must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public void onApprovalTaskCreated(WorkflowApprovalTaskNotification notification) {
        WorkflowApprovalTaskNotification requiredNotification = Objects.requireNonNull(
                notification,
                "notification must not be null"
        );
        for (String candidateKey : requiredNotification.candidateKeys()) {
            todoAssignee(candidateKey)
                    .ifPresent(assignee -> createTodoIfAbsent(requiredNotification, candidateKey, assignee));
        }
    }

    @Override
    public void onApprovalTaskCompleted(WorkflowApprovalTaskNotification notification) {
        closeOpenTodos(notification);
    }

    @Override
    public void onApprovalTaskCancelled(WorkflowApprovalTaskNotification notification) {
        closeOpenTodos(notification);
    }

    @Override
    public void onApprovalTaskTimedOut(WorkflowApprovalTaskNotification notification) {
        closeOpenTodos(notification);
    }

    private void createTodoIfAbsent(
            WorkflowApprovalTaskNotification notification,
            String candidateKey,
            TodoAssignee assignee
    ) {
        String idempotencyKey = idempotencyKey(notification, candidateKey);
        if (todoRepository.findByIdempotencyKey(notification.tenantId(), notification.sourceAppId(), idempotencyKey).isPresent()) {
            return;
        }
        Instant now = clock.instant();
        TodoItem item = TodoItem.open(
                idSupplier.getAsLong(),
                notification.tenantId(),
                notification.sourceAppId(),
                "Workflow approval required",
                notification.nodeName(),
                TodoPriority.NORMAL,
                assignee.assigneeType(),
                assignee.assigneeId(),
                assignee.assigneeCode(),
                BIZ_TYPE,
                String.valueOf(notification.approvalTaskId()),
                "WORKFLOW_APPROVAL_TASK_CREATED",
                String.valueOf(notification.approvalTaskId()),
                RULE_CODE,
                idempotencyKey,
                actionPayload(notification),
                now
        );
        todoRepository.save(item);
    }

    private void closeOpenTodos(WorkflowApprovalTaskNotification notification) {
        WorkflowApprovalTaskNotification requiredNotification = Objects.requireNonNull(
                notification,
                "notification must not be null"
        );
        Instant now = clock.instant();
        for (TodoItem item : todoRepository.findOpenByBiz(
                requiredNotification.tenantId(),
                requiredNotification.sourceAppId(),
                BIZ_TYPE,
                String.valueOf(requiredNotification.approvalTaskId())
        )) {
            todoRepository.save(item.markCancelled(TodoCloseReason.AUTO_BIZ, TodoClosedByType.SYSTEM, null, "workflow_approval:" + requiredNotification.approvalTaskId(), now));
        }
    }

    private String idempotencyKey(WorkflowApprovalTaskNotification notification, String candidateKey) {
        return "workflow-approval-todo:"
                + notification.tenantId()
                + ":"
                + notification.approvalTaskId()
                + ":"
                + candidateKey;
    }

    private String actionPayload(WorkflowApprovalTaskNotification notification) {
        return "{\"runId\":\""
                + notification.workflowInstanceId()
                + "\",\"nodeRunId\":\""
                + notification.nodeRunId()
                + "\",\"approvalTaskId\":\""
                + notification.approvalTaskId()
                + "\"}";
    }

    private Optional<TodoAssignee> todoAssignee(String candidateKey) {
        if (candidateKey == null || candidateKey.isBlank()) {
            return Optional.empty();
        }
        int separator = candidateKey.indexOf(':');
        if (separator <= 0 || separator == candidateKey.length() - 1) {
            return Optional.empty();
        }
        String type = candidateKey.substring(0, separator);
        String value = candidateKey.substring(separator + 1);
        return switch (type) {
            case "SYS_USER", "USER" -> parseLong(value)
                    .map(userId -> new TodoAssignee(TodoAssigneeType.USER, userId, null));
            case "ROLE" -> Optional.of(new TodoAssignee(TodoAssigneeType.ROLE, null, value));
            case "ORG" -> parseLong(value)
                    .map(orgId -> new TodoAssignee(TodoAssigneeType.ORG, orgId, null));
            case "CUSTOMER" -> parseLong(value)
                    .map(customerId -> new TodoAssignee(TodoAssigneeType.CUSTOMER, customerId, null));
            default -> Optional.empty();
        };
    }

    private Optional<Long> parseLong(String value) {
        try {
            return Optional.of(Long.parseLong(value));
        } catch (NumberFormatException ex) {
            return Optional.empty();
        }
    }

    private record TodoAssignee(
            TodoAssigneeType assigneeType,
            Long assigneeId,
            String assigneeCode
    ) {
    }
}
