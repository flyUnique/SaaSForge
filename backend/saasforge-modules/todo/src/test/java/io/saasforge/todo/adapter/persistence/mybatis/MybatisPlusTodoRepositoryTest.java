package io.saasforge.todo.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.saasforge.todo.application.TodoPage;
import io.saasforge.todo.domain.TodoStatus;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MybatisPlusTodoRepositoryTest {

    @Test
    void pagesOneScopedVisibilityQueryRatherThanLoadingAllAssignees() {
        TodoItemMapper mapper = mock(TodoItemMapper.class);
        when(mapper.selectPage(any(Page.class), any())).thenAnswer(invocation -> {
            Page<TodoItemEntity> page = invocation.getArgument(0);
            QueryWrapper<TodoItemEntity> query = invocation.getArgument(1);
            assertThat(page.getCurrent()).isEqualTo(2);
            assertThat(page.getSize()).isEqualTo(20);
            assertThat(query.getCustomSqlSegment()).contains("tenant_id", "source_app_id", "status",
                    "assignee_type", "assignee_id", "assignee_code", "OR", "ORDER BY opened_at DESC,id DESC");
            assertThat(query.getParamNameValuePairs().values()).contains(1L, 2L, 1001L, "OPEN", "USER", "ORG", "ROLE", "OPS", 3001L, "CUSTOMER", 5001L);
            page.setRecords(List.of());
            page.setTotal(41);
            return page;
        });

        TodoPage result = new MybatisPlusTodoRepository(mapper).pageVisible(1L, 2L, 1001L,
                Set.of("OPS"), Set.of(3001L), 5001L, TodoStatus.OPEN, 2, 20);

        assertThat(result.total()).isEqualTo(41);
        assertThat(result.items()).isEmpty();
    }

    @Test
    void absentScopeOrAssigneeDoesNotQueryTheDatabase() {
        TodoItemMapper mapper = mock(TodoItemMapper.class);
        MybatisPlusTodoRepository repository = new MybatisPlusTodoRepository(mapper);
        assertThat(repository.pageVisible(1L, null, 1001L, Set.of(), Set.of(), null, TodoStatus.OPEN, 1, 20).total()).isZero();
        assertThat(repository.pageVisible(1L, 2L, null, Set.of(), Set.of(), null, TodoStatus.OPEN, 1, 20).total()).isZero();
        verifyNoInteractions(mapper);
    }

    @Test
    void pageSizeIsBoundedAtTheRepositoryBoundary() {
        TodoItemMapper mapper = mock(TodoItemMapper.class);
        assertThatThrownBy(() -> new MybatisPlusTodoRepository(mapper).pageVisible(1L, 2L, 1001L,
                Set.of(), Set.of(), null, TodoStatus.OPEN, 1, 101)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(mapper);
    }
}
