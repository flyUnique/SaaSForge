package io.saasforge.todo.adapter.persistence.mybatis;

import io.saasforge.todo.domain.TodoAssigneeType;
import io.saasforge.todo.domain.TodoCloseReason;
import io.saasforge.todo.domain.TodoClosedByType;
import io.saasforge.todo.domain.TodoItem;
import io.saasforge.todo.domain.TodoPriority;
import io.saasforge.todo.domain.TodoStatus;

final class TodoEntityConverter {

    private TodoEntityConverter() {
    }

    static TodoItemEntity toEntity(TodoItem item) {
        TodoItemEntity entity = new TodoItemEntity();
        entity.id = item.id();
        entity.tenantId = item.tenantId();
        entity.sourceAppId = item.sourceAppId();
        entity.title = item.title();
        entity.summary = item.summary();
        entity.status = item.status().name();
        entity.priority = item.priority().name();
        entity.assigneeType = item.assigneeType().name();
        entity.assigneeId = item.assigneeId();
        entity.assigneeCode = item.assigneeCode();
        entity.bizType = item.bizType();
        entity.bizId = item.bizId();
        entity.sourceEventType = item.sourceEventType();
        entity.sourceEventId = item.sourceEventId();
        entity.ruleCode = item.ruleCode();
        entity.idempotencyKey = item.idempotencyKey();
        entity.readAt = item.readAt();
        entity.openedAt = item.openedAt();
        entity.closedAt = item.closedAt();
        entity.closedByType = item.closedByType() == null ? null : item.closedByType().name();
        entity.closedById = item.closedById();
        entity.closedExecutionReference = item.closedExecutionReference();
        entity.closeReason = item.closeReason() == null ? null : item.closeReason().name();
        entity.actionPayload = item.actionPayload();
        entity.createdAt = item.createdAt();
        entity.updatedAt = item.updatedAt();
        entity.versionNo = item.versionNo();
        return entity;
    }

    static TodoItem toDomain(TodoItemEntity entity) {
        return new TodoItem(
                entity.id,
                entity.tenantId,
                entity.sourceAppId,
                entity.title,
                entity.summary,
                TodoStatus.valueOf(entity.status),
                TodoPriority.valueOf(entity.priority),
                TodoAssigneeType.valueOf(entity.assigneeType),
                entity.assigneeId,
                entity.assigneeCode,
                entity.bizType,
                entity.bizId,
                entity.sourceEventType,
                entity.sourceEventId,
                entity.ruleCode,
                entity.idempotencyKey,
                entity.readAt,
                entity.openedAt,
                entity.closedAt,
                entity.closedByType == null ? null : TodoClosedByType.valueOf(entity.closedByType),
                entity.closedById,
                entity.closedExecutionReference,
                entity.closeReason == null ? null : TodoCloseReason.valueOf(entity.closeReason),
                entity.actionPayload,
                entity.createdAt,
                entity.updatedAt,
                java.util.Objects.requireNonNull(entity.versionNo, "versionNo must not be null")
        );
    }
}
