package io.saasforge.todo.domain;

import java.time.Instant;
import java.util.Objects;

public record TodoItem(
        Long id,
        Long tenantId,
        Long sourceAppId,
        String title,
        String summary,
        TodoStatus status,
        TodoPriority priority,
        TodoAssigneeType assigneeType,
        Long assigneeId,
        String assigneeCode,
        String bizType,
        String bizId,
        String sourceEventType,
        String sourceEventId,
        String ruleCode,
        String idempotencyKey,
        Instant readAt,
        Instant openedAt,
        Instant closedAt,
        TodoClosedByType closedByType,
        Long closedById,
        String closedExecutionReference,
        TodoCloseReason closeReason,
        String actionPayload,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {

    public TodoItem {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        if (tenantId <= 0 || sourceAppId <= 0) {
            throw new IllegalArgumentException("tenantId and sourceAppId must be positive");
        }
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(priority, "priority must not be null");
        Objects.requireNonNull(assigneeType, "assigneeType must not be null");
        Objects.requireNonNull(openedAt, "openedAt must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        requireText(title, "title must not be blank");
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        requireText(idempotencyKey, "idempotencyKey must not be blank");
        summary = blankToNull(summary);
        assigneeCode = blankToNull(assigneeCode);
        sourceEventType = blankToNull(sourceEventType);
        sourceEventId = blankToNull(sourceEventId);
        ruleCode = blankToNull(ruleCode);
        closedExecutionReference = blankToNull(closedExecutionReference);
        validateClosure(status, closedAt, closedByType, closedById, closedExecutionReference, closeReason);
        actionPayload = actionPayload == null || actionPayload.isBlank() ? "{}" : actionPayload;
        validateAssignee(assigneeType, assigneeId, assigneeCode);
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
    }

    public static TodoItem open(
            Long id,
            Long tenantId,
            Long sourceAppId,
            String title,
            String summary,
            TodoPriority priority,
            TodoAssigneeType assigneeType,
            Long assigneeId,
            String assigneeCode,
            String bizType,
            String bizId,
            String sourceEventType,
            String sourceEventId,
            String ruleCode,
            String idempotencyKey,
            String actionPayload,
            Instant now
    ) {
        return new TodoItem(
                id,
                tenantId,
                sourceAppId,
                title,
                summary,
                TodoStatus.OPEN,
                priority == null ? TodoPriority.NORMAL : priority,
                assigneeType,
                assigneeId,
                assigneeCode,
                bizType,
                bizId,
                sourceEventType,
                sourceEventId,
                ruleCode,
                idempotencyKey,
                null,
                now,
                null,
                null,
                null,
                null,
                null,
                actionPayload,
                now,
                now,
                0L
        );
    }

    public boolean isOpen() {
        return status == TodoStatus.OPEN;
    }

    public boolean isTerminal() {
        return status == TodoStatus.DONE || status == TodoStatus.CANCELLED;
    }

    public TodoItem markRead(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        if (readAt != null) {
            return this;
        }
        return copy(
                status,
                now,
                closedAt,
                closedByType,
                closedById,
                closedExecutionReference,
                closeReason,
                now
        );
    }

    public TodoItem markDone(TodoClosedByType closedByType, Long closedById, String executionReference, Instant now) {
        return close(TodoStatus.DONE, TodoCloseReason.MANUAL, closedByType, closedById, executionReference, now);
    }

    public TodoItem markCancelled(TodoCloseReason reason, TodoClosedByType closedByType, Long closedById, String executionReference, Instant now) {
        return close(TodoStatus.CANCELLED, reason, closedByType, closedById, executionReference, now);
    }

    private TodoItem close(
            TodoStatus targetStatus,
            TodoCloseReason reason,
            TodoClosedByType closedByType,
            Long closedById,
            String executionReference,
            Instant now
    ) {
        Objects.requireNonNull(targetStatus, "targetStatus must not be null");
        Objects.requireNonNull(reason, "reason must not be null");
        Objects.requireNonNull(closedByType, "closedByType must not be null");
        Objects.requireNonNull(now, "now must not be null");
        if (isTerminal()) {
            return this;
        }
        return copy(targetStatus, readAt, now, closedByType, closedById, executionReference, reason, now);
    }

    private TodoItem copy(
            TodoStatus status,
            Instant readAt,
            Instant closedAt,
            TodoClosedByType closedByType,
            Long closedById,
            String closedExecutionReference,
            TodoCloseReason closeReason,
            Instant updatedAt
    ) {
        return new TodoItem(
                id,
                tenantId,
                sourceAppId,
                title,
                summary,
                status,
                priority,
                assigneeType,
                assigneeId,
                assigneeCode,
                bizType,
                bizId,
                sourceEventType,
                sourceEventId,
                ruleCode,
                idempotencyKey,
                readAt,
                openedAt,
                closedAt,
                closedByType,
                closedById,
                closedExecutionReference,
                closeReason,
                actionPayload,
                createdAt,
                updatedAt,
                versionNo
        );
    }

    private static void validateClosure(TodoStatus status, Instant closedAt, TodoClosedByType closedByType,
            Long closedById, String executionReference, TodoCloseReason closeReason) {
        if (status == TodoStatus.OPEN) {
            if (closedAt != null || closedByType != null || closedById != null || executionReference != null || closeReason != null) {
                throw new IllegalArgumentException("open todo must not have closure facts");
            }
            return;
        }
        if (closedAt == null || closedByType == null || closeReason == null) {
            throw new IllegalArgumentException("closed todo requires closure facts");
        }
        if (closedByType == TodoClosedByType.SYSTEM) {
            if (closedById != null || executionReference == null) {
                throw new IllegalArgumentException("system closure requires a real execution reference and no invented actor id");
            }
        } else if (closedById == null || closedById <= 0 || executionReference != null) {
            throw new IllegalArgumentException("registered closure requires a positive actor id");
        }
    }

    private static void validateAssignee(TodoAssigneeType type, Long assigneeId, String assigneeCode) {
        if (type == TodoAssigneeType.ROLE) {
            if (assigneeCode == null || assigneeCode.isBlank()) {
                throw new IllegalArgumentException("assigneeCode must not be blank for ROLE");
            }
            return;
        }
        if (assigneeId == null) {
            throw new IllegalArgumentException("assigneeId must not be null for " + type);
        }
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
