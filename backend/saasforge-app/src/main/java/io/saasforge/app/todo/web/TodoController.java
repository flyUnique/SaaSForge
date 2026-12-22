package io.saasforge.app.todo.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.security.PrincipalType;
import io.saasforge.todo.application.CancelTodoCommand;
import io.saasforge.todo.application.CompleteTodoCommand;
import io.saasforge.todo.application.GetTodoQuery;
import io.saasforge.todo.application.TodoPageQuery;
import io.saasforge.todo.application.TodoPage;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.todo.application.MarkTodoReadCommand;
import io.saasforge.todo.application.TodoApplicationService;
import io.saasforge.todo.domain.TodoItem;
import io.saasforge.todo.domain.TodoStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;


@RestController
@RequestMapping("/api/v1/todos")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class TodoController {

    private final TodoApplicationService todoApplicationService;

    public TodoController(TodoApplicationService todoApplicationService) {
        this.todoApplicationService = todoApplicationService;
    }

    @GetMapping
    @RequirePermission(permissionCode = "todo:item:read", resourceCode = "todo:item", scope = DataScopeType.ALL)
    public WebResponse<PageResult<TodoItem>> listTodos(@RequestParam(required = false) TodoStatus status,
            @RequestParam(required = false) Integer pageNo, @RequestParam(required = false) Integer pageSize) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest request = PageRequest.of(pageNo, pageSize);
        TodoPage page = todoApplicationService.listTodosPage(new TodoPageQuery(context, status,
                request.pageNo(), request.pageSize()));
        return WebResponse.success(PageResult.of(page.items(), page.total(), request));
    }

    @GetMapping("/{todoId}")
    @RequirePermission(permissionCode = "todo:item:read", resourceCode = "todo:item", scope = DataScopeType.ALL)
    public WebResponse<TodoItem> getTodo(@PathVariable Long todoId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(todoApplicationService.getTodo(new GetTodoQuery(context, todoId)));
    }

    @PostMapping("/{todoId}/read")
    @RequirePermission(permissionCode = "todo:item:read", resourceCode = "todo:item", scope = DataScopeType.ALL)
    public WebResponse<TodoItem> markRead(@PathVariable Long todoId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(todoApplicationService.markRead(new MarkTodoReadCommand(context, todoId)));
    }

    @PostMapping("/{todoId}/done")
    @RequirePermission(permissionCode = "todo:item:done", resourceCode = "todo:item", scope = DataScopeType.ALL)
    public WebResponse<TodoItem> complete(@PathVariable Long todoId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(todoApplicationService.complete(new CompleteTodoCommand(context, todoId)));
    }

    @PostMapping("/{todoId}/cancel")
    @RequirePermission(permissionCode = "todo:item:cancel", resourceCode = "todo:item", scope = DataScopeType.ALL)
    public WebResponse<TodoItem> cancel(@PathVariable Long todoId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(todoApplicationService.cancel(new CancelTodoCommand(context, todoId)));
    }
}
