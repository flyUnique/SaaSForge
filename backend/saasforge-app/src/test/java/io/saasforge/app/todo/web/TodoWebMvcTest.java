package io.saasforge.app.todo.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.security.PrincipalType;
import io.saasforge.todo.application.CompleteTodoCommand;
import io.saasforge.todo.application.TodoPageQuery;
import io.saasforge.todo.application.TodoPage;
import io.saasforge.todo.application.TodoApplicationService;
import io.saasforge.todo.domain.TodoAssigneeType;
import io.saasforge.todo.domain.TodoClosedByType;
import io.saasforge.todo.domain.TodoItem;
import io.saasforge.todo.domain.TodoPriority;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = TodoController.class,
        properties = {
        "saasforge.auth.token-secret=todo-web-test-secret-with-enough-length",
        "saasforge.auth.token-ttl=30m"
        }
)
class TodoWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private TodoApplicationService todoApplicationService;

    @Test
    void listsAdminTodosUsingCurrentSecurityContext() throws Exception {
        when(todoApplicationService.listTodosPage(any()))
                .thenReturn(new TodoPage(List.of(sampleTodo()), 21));

        mockMvc.perform(get("/api/v1/todos").param("pageNo", "2").param("pageSize", "10")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.items[0].id").value("2001"))
                .andExpect(jsonPath("$.data.items[0].title").value("复核付款"));

        ArgumentCaptor<TodoPageQuery> captor = ArgumentCaptor.forClass(TodoPageQuery.class);
        verify(todoApplicationService).listTodosPage(captor.capture());
        assertThat(captor.getValue().context().actor().actorId()).isEqualTo(1001L);
        assertThat(captor.getValue().pageNo()).isEqualTo(2);
        assertThat(captor.getValue().pageSize()).isEqualTo(10);
    }

    @Test
    void completesAdminTodoUsingCurrentSecurityContext() throws Exception {
        when(todoApplicationService.complete(any()))
                .thenReturn(sampleTodo().markDone(
                        TodoClosedByType.SYS_USER,
                        1001L,
                        null,
                        Instant.parse("2026-07-10T10:00:00Z")
                ));

        mockMvc.perform(post("/api/v1/todos/2001/done")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DONE"));

        ArgumentCaptor<CompleteTodoCommand> captor = ArgumentCaptor.forClass(CompleteTodoCommand.class);
        verify(todoApplicationService).complete(captor.capture());
        assertThat(captor.getValue().todoId()).isEqualTo(2001L);
        assertThat(captor.getValue().context().actor().actorType()).isEqualTo(PrincipalType.SYS_USER);
    }

    @Test
    void rejectsInvalidPageSizeBeforeCallingTheService() throws Exception {
        mockMvc.perform(get("/api/v1/todos").param("pageSize", "101")
                        .header("Authorization", bearer()))
                .andExpect(status().isBadRequest());
        org.mockito.Mockito.verifyNoInteractions(todoApplicationService);
    }

    @Test
    void requiresPermissionForEveryTodoAction() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(io.saasforge.security.PermissionDecision.denied("TODO_PERMISSION_DENIED", "missing todo permission"));
        mockMvc.perform(get("/api/v1/todos").header("Authorization", bearer()))
                .andExpect(status().isForbidden());
        for (String action : List.of("read", "done", "cancel")) {
            mockMvc.perform(post("/api/v1/todos/2001/" + action).header("Authorization", bearer()))
                    .andExpect(status().isForbidden());
        }
        org.mockito.Mockito.verifyNoInteractions(todoApplicationService);
    }

    private static TodoItem sampleTodo() {
        return TodoItem.open(
                2001L,
                1L, 1L,
                "复核付款",
                "摘要",
                TodoPriority.HIGH,
                TodoAssigneeType.USER,
                1001L,
                null,
                "ORDER",
                "9001",
                "PaymentConfirmed",
                "evt-1",
                "payment_review",
                "payment_review:evt-1",
                "{}",
                Instant.parse("2026-07-10T08:00:00Z")
        );
    }
}
