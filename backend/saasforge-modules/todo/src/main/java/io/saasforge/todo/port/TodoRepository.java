package io.saasforge.todo.port;

import io.saasforge.todo.domain.TodoItem;
import io.saasforge.todo.application.TodoPage;
import io.saasforge.todo.domain.TodoStatus;

import java.util.List;
import java.util.Optional;

public interface TodoRepository {

    void save(TodoItem item);

    Optional<TodoItem> findById(Long tenantId, Long sourceAppId, Long id);

    Optional<TodoItem> findByIdempotencyKey(Long tenantId, Long sourceAppId, String idempotencyKey);

    List<TodoItem> findOpenByBiz(Long tenantId, Long sourceAppId, String bizType, String bizId);

    TodoPage pageVisible(Long tenantId, Long sourceAppId, Long userId,
            java.util.Set<String> roleCodes, java.util.Set<Long> orgIds, Long customerId,
            TodoStatus status, int pageNo, int pageSize);

}
