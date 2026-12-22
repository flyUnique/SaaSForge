package io.saasforge.todo.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.saasforge.todo.application.TodoPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.todo.domain.TodoItem;
import io.saasforge.todo.domain.TodoStatus;
import io.saasforge.todo.port.TodoRepository;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public class MybatisPlusTodoRepository implements TodoRepository {

    private final TodoItemMapper todoItemMapper;

    public MybatisPlusTodoRepository(TodoItemMapper todoItemMapper) {
        this.todoItemMapper = Objects.requireNonNull(todoItemMapper, "todoItemMapper must not be null");
    }

    @Override
    public void save(TodoItem item) {
        Objects.requireNonNull(item, "item must not be null");
        TodoItemEntity entity = TodoEntityConverter.toEntity(item);
        if (findById(item.tenantId(), item.sourceAppId(), item.id()).isEmpty()) {
            todoItemMapper.insert(entity);
            return;
        }
        int updated = todoItemMapper.update(entity, Wrappers.<TodoItemEntity>update()
                .eq("id", item.id())
                .eq("tenant_id", item.tenantId())
                .eq("source_app_id", item.sourceAppId()));
        if (updated != 1) {
            throw new IllegalStateException("todo was changed concurrently: " + item.id());
        }
    }

    @Override
    public Optional<TodoItem> findById(Long tenantId, Long sourceAppId, Long id) {
        if (tenantId == null || sourceAppId == null || id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(todoItemMapper.selectOne(Wrappers.<TodoItemEntity>query()
                        .eq("tenant_id", tenantId)
                        .eq("source_app_id", sourceAppId)
                        .eq("id", id)))
                .map(TodoEntityConverter::toDomain);
    }

    @Override
    public Optional<TodoItem> findByIdempotencyKey(Long tenantId, Long sourceAppId, String idempotencyKey) {
        if (tenantId == null || sourceAppId == null || idempotencyKey == null || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(todoItemMapper.selectOne(Wrappers.<TodoItemEntity>query()
                        .eq("tenant_id", tenantId)
                        .eq("source_app_id", sourceAppId)
                        .eq("idempotency_key", idempotencyKey)))
                .map(TodoEntityConverter::toDomain);
    }

    @Override
    public List<TodoItem> findOpenByBiz(Long tenantId, Long sourceAppId, String bizType, String bizId) {
        if (tenantId == null || sourceAppId == null || bizType == null || bizId == null) {
            return List.of();
        }
        return todoItemMapper.selectList(Wrappers.<TodoItemEntity>query()
                        .eq("tenant_id", tenantId)
                        .eq("source_app_id", sourceAppId)
                        .eq("biz_type", bizType)
                        .eq("biz_id", bizId)
                        .eq("status", TodoStatus.OPEN.name())
                        .orderByDesc("opened_at"))
                .stream()
                .map(TodoEntityConverter::toDomain)
                .toList();
    }

    @Override
    public TodoPage pageVisible(Long tenantId, Long sourceAppId, Long userId,
            Set<String> roleCodes, Set<Long> orgIds, Long customerId,
            TodoStatus status, int pageNo, int pageSize) {
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("invalid todo page");
        }
        boolean hasRoles = roleCodes != null && !roleCodes.isEmpty();
        boolean hasOrgs = orgIds != null && !orgIds.isEmpty();
        if (tenantId == null || sourceAppId == null
                || userId == null && customerId == null && !hasRoles && !hasOrgs) {
            return new TodoPage(List.of(), 0);
        }
        QueryWrapper<TodoItemEntity> query = Wrappers.<TodoItemEntity>query()
                .eq("tenant_id", tenantId)
                .eq("source_app_id", sourceAppId)
                .eq(status != null, "status", status == null ? null : status.name())
                .and(visible -> {
                    if (userId != null) {
                        visible.or(group -> group.eq("assignee_type", "USER").eq("assignee_id", userId));
                    }
                    if (customerId != null) {
                        visible.or(group -> group.eq("assignee_type", "CUSTOMER").eq("assignee_id", customerId));
                    }
                    if (hasOrgs) {
                        visible.or(group -> group.eq("assignee_type", "ORG").in("assignee_id", orgIds));
                    }
                    if (hasRoles) {
                        visible.or(group -> group.eq("assignee_type", "ROLE").in("assignee_code", roleCodes));
                    }
                })
                .orderByDesc("opened_at", "id");
        Page<TodoItemEntity> page = todoItemMapper.selectPage(new Page<>(pageNo, pageSize), query);
        return new TodoPage(page.getRecords().stream().map(TodoEntityConverter::toDomain).toList(), page.getTotal());
    }

}
