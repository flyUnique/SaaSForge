package io.saasforge.todo.adapter.memory;

import io.saasforge.todo.domain.TodoAssigneeType;
import io.saasforge.todo.application.TodoPage;
import io.saasforge.todo.domain.TodoItem;
import io.saasforge.todo.domain.TodoStatus;
import io.saasforge.todo.port.TodoRepository;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryTodoRepository implements TodoRepository {

    private final Map<Long, TodoItem> byId = new ConcurrentHashMap<>();

    @Override
    public void save(TodoItem item) {
        byId.put(item.id(), item);
    }

    @Override
    public Optional<TodoItem> findById(Long tenantId, Long sourceAppId, Long id) {
        return Optional.ofNullable(byId.get(id))
                .filter(item -> item.tenantId().equals(tenantId) && item.sourceAppId().equals(sourceAppId));
    }

    @Override
    public Optional<TodoItem> findByIdempotencyKey(Long tenantId, Long sourceAppId, String idempotencyKey) {
        return byId.values().stream()
                .filter(item -> item.tenantId().equals(tenantId) && item.sourceAppId().equals(sourceAppId))
                .filter(item -> item.idempotencyKey().equals(idempotencyKey))
                .findFirst();
    }

    @Override
    public List<TodoItem> findOpenByBiz(Long tenantId, Long sourceAppId, String bizType, String bizId) {
        return byId.values().stream()
                .filter(item -> item.tenantId().equals(tenantId) && item.sourceAppId().equals(sourceAppId))
                .filter(item -> item.bizType().equals(bizType))
                .filter(item -> item.bizId().equals(bizId))
                .filter(TodoItem::isOpen)
                .sorted(Comparator.comparing(TodoItem::openedAt).reversed())
                .toList();
    }

    @Override
    public TodoPage pageVisible(Long tenantId, Long sourceAppId, Long userId,
            Set<String> roleCodes, Set<Long> orgIds, Long customerId,
            TodoStatus status, int pageNo, int pageSize) {
        List<TodoItem> visible = byId.values().stream()
                .filter(item -> item.tenantId().equals(tenantId) && item.sourceAppId().equals(sourceAppId))
                .filter(item -> status == null || item.status() == status)
                .filter(item -> visible(item, userId, roleCodes, orgIds, customerId))
                .sorted(Comparator.comparing(TodoItem::openedAt).thenComparing(TodoItem::id).reversed())
                .toList();
        return new TodoPage(visible.stream().skip((long) (pageNo - 1) * pageSize).limit(pageSize).toList(), visible.size());
    }

    private static boolean visible(
            TodoItem item,
            Long userId,
            Set<String> roleCodes,
            Set<Long> orgIds,
            Long customerId
    ) {
        return switch (item.assigneeType()) {
            case USER -> userId != null && userId.equals(item.assigneeId());
            case CUSTOMER -> customerId != null && customerId.equals(item.assigneeId());
            case ORG -> item.assigneeId() != null && orgIds != null && orgIds.contains(item.assigneeId());
            case ROLE -> item.assigneeCode() != null && roleCodes != null && roleCodes.contains(item.assigneeCode());
        };
    }
}
