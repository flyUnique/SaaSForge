package io.saasforge.todo.application;

import io.saasforge.error.ErrorType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.todo.domain.TodoAssigneeType;
import io.saasforge.todo.domain.TodoCloseReason;
import io.saasforge.todo.domain.TodoClosedByType;
import io.saasforge.todo.domain.TodoItem;
import io.saasforge.todo.domain.TodoStatus;
import io.saasforge.todo.port.TodoRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class TodoApplicationService {

    private static final Logger log = LoggerFactory.getLogger(TodoApplicationService.class);

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([a-zA-Z0-9_]+)\\s*}}");

    private final TodoRepository repository;
    private final TodoRuleRegistry ruleRegistry;
    private final LongSupplier idGenerator;
    private final Clock clock;

    public TodoApplicationService(
            TodoRepository repository,
            TodoRuleRegistry ruleRegistry,
            LongSupplier idGenerator,
            Clock clock
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.ruleRegistry = Objects.requireNonNull(ruleRegistry, "ruleRegistry must not be null");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public TodoItem createFromEvent(CreateTodoFromEventCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        TodoCreateRule rule = ruleRegistry.findCreateRule(command.context().appId(), command.eventType())
                .orElseThrow(() -> new TodoException(ErrorType.NOT_FOUND, "TODO_RULE_NOT_FOUND",
                        "todo rule not found for app: " + command.context().appId()
                                + ", event: " + command.eventType()));

        String idempotencyKey = rule.ruleCode() + ":" + command.eventId();
        return repository.findByIdempotencyKey(command.context().tenantId(), command.context().appId(), idempotencyKey)
                .orElseGet(() -> createNew(command, rule, idempotencyKey));
    }

    public int closeByEvent(CloseTodosByEventCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        if (!ruleRegistry.isCloseEvent(command.context().appId(), command.eventType())) {
            throw new TodoException(ErrorType.NOT_FOUND, "TODO_CLOSE_RULE_NOT_FOUND",
                    "todo close rule not found for app: " + command.context().appId()
                            + ", event: " + command.eventType());
        }

        String bizId = firstNonBlank(
                command.variables().get("bizId"),
                command.aggregateId()
        );
        if (bizId == null || bizId.isBlank()) {
            return 0;
        }

        int closed = 0;
        for (String bizType : ruleRegistry.closeBizTypes(command.context().appId(), command.eventType())) {
            List<TodoItem> openItems = repository.findOpenByBiz(command.context().tenantId(), command.context().appId(), bizType, bizId);
            for (TodoItem item : openItems) {
                TodoItem cancelled = item.markCancelled(
                        TodoCloseReason.AUTO_BIZ,
                        TodoClosedByType.SYSTEM,
                        null,
                        "event:" + command.eventId(),
                        clock.instant()
                );
                if (cancelled != item) {
                    repository.save(cancelled);
                    closed++;
                }
            }
        }
        log.info(
                "todosClosedByEvent tenantId={} appId={} eventType={} eventId={} aggregateId={} bizId={} closedCount={} traceId={}",
                command.context().tenantId(),
                command.context().appId(),
                command.eventType(),
                command.eventId(),
                command.aggregateId(),
                bizId,
                closed,
                command.context().traceId()
        );
        return closed;
    }

    public TodoPage listTodosPage(TodoPageQuery query) {
        SecurityContext context = query.context();
        return repository.pageVisible(context.tenantId(), context.appId(),
                actorIdIf(context, PrincipalType.SYS_USER), context.roleCodes(), context.orgIds(),
                actorIdIf(context, PrincipalType.CUSTOMER),
                query.status() == null ? TodoStatus.OPEN : query.status(), query.pageNo(), query.pageSize());
    }

    public TodoItem getTodo(GetTodoQuery query) {
        return requireVisible(query.context(), query.todoId());
    }

    public TodoItem markRead(MarkTodoReadCommand command) {
        TodoItem item = requireVisible(command.context(), command.todoId());
        TodoItem read = item.markRead(clock.instant());
        if (read != item) {
            repository.save(read);
            log.info(
                    "todoMarkedRead tenantId={} todoId={} assigneeType={} assigneeId={} actorType={} actorId={} traceId={}",
                    read.tenantId(),
                    read.id(),
                    read.assigneeType(),
                    read.assigneeId(),
                    command.context().actor().actorType(),
                    actorId(command.context()),
                    command.context().traceId()
            );
        }
        return read;
    }

    public TodoItem complete(CompleteTodoCommand command) {
        TodoItem item = requireVisible(command.context(), command.todoId());
        TodoItem done = item.markDone(closedByType(command.context()), actorId(command.context()), closureReference(command.context()), clock.instant());
        if (done != item) {
            repository.save(done);
            log.info(
                    "todoCompleted tenantId={} todoId={} bizType={} bizId={} actorType={} actorId={} traceId={}",
                    done.tenantId(),
                    done.id(),
                    done.bizType(),
                    done.bizId(),
                    command.context().actor().actorType(),
                    actorId(command.context()),
                    command.context().traceId()
            );
        }
        return done;
    }

    public TodoItem cancel(CancelTodoCommand command) {
        TodoItem item = requireVisible(command.context(), command.todoId());
        TodoItem cancelled = item.markCancelled(
                TodoCloseReason.MANUAL,
                closedByType(command.context()),
                actorId(command.context()),
                closureReference(command.context()),
                clock.instant()
        );
        if (cancelled != item) {
            repository.save(cancelled);
            log.info(
                    "todoCancelled tenantId={} todoId={} bizType={} bizId={} actorType={} actorId={} traceId={}",
                    cancelled.tenantId(),
                    cancelled.id(),
                    cancelled.bizType(),
                    cancelled.bizId(),
                    command.context().actor().actorType(),
                    actorId(command.context()),
                    command.context().traceId()
            );
        }
        return cancelled;
    }

    private TodoItem createNew(CreateTodoFromEventCommand command, TodoCreateRule rule, String idempotencyKey) {
        Map<String, String> variables = command.variables();
        Long assigneeId = rule.assigneeType() == TodoAssigneeType.ROLE
                ? null
                : rule.assigneeIdResolver().apply(variables);
        String assigneeCode = rule.assigneeType() == TodoAssigneeType.ROLE
                ? rule.assigneeCodeResolver().apply(variables)
                : null;
        String bizId = rule.bizIdResolver().apply(variables);
        if (bizId == null || bizId.isBlank()) {
            bizId = command.aggregateId();
        }

        TodoItem item = TodoItem.open(
                idGenerator.getAsLong(),
                command.context().tenantId(),
                command.context().appId(),
                render(rule.titleTemplate(), variables),
                render(rule.summaryTemplate(), variables),
                rule.priority(),
                rule.assigneeType(),
                assigneeId,
                assigneeCode,
                rule.bizType(),
                bizId,
                command.eventType(),
                command.eventId(),
                rule.ruleCode(),
                idempotencyKey,
                render(rule.actionPayloadTemplate(), variables),
                clock.instant()
        );
        repository.save(item);
        log.info(
                "todoCreated tenantId={} appId={} todoId={} eventType={} eventId={} ruleCode={} assigneeType={} assigneeId={} bizType={} bizId={} traceId={}",
                item.tenantId(),
                command.context().appId(),
                item.id(),
                item.sourceEventType(),
                item.sourceEventId(),
                item.ruleCode(),
                item.assigneeType(),
                item.assigneeId(),
                item.bizType(),
                item.bizId(),
                command.context().traceId()
        );
        return item;
    }

    private TodoItem requireVisible(SecurityContext context, Long todoId) {
        TodoItem item = repository.findById(context.tenantId(), context.appId(), todoId)
                .orElseThrow(() -> notFound(todoId));
        if (!isVisible(context, item)) {
            throw notFound(todoId);
        }
        return item;
    }

    private static boolean isVisible(SecurityContext context, TodoItem item) {
        if (!Objects.equals(context.tenantId(), item.tenantId())
                || !Objects.equals(context.appId(), item.sourceAppId())) {
            return false;
        }
        return switch (item.assigneeType()) {
            case USER -> Objects.equals(item.assigneeId(), actorIdIf(context, PrincipalType.SYS_USER));
            case CUSTOMER -> Objects.equals(item.assigneeId(), actorIdIf(context, PrincipalType.CUSTOMER));
            case ORG -> context.hasOrg(item.assigneeId());
            case ROLE -> item.assigneeCode() != null && context.roleCodes().contains(item.assigneeCode());
        };
    }

    private static TodoClosedByType closedByType(SecurityContext context) {
        return switch (context.actor().actorType()) {
            case CUSTOMER -> TodoClosedByType.CUSTOMER;
            case SYSTEM -> TodoClosedByType.SYSTEM;
            case SYS_USER -> TodoClosedByType.SYS_USER;
            default -> throw new IllegalArgumentException("todo closure requires a supported actor type");
        };
    }

    private static String closureReference(SecurityContext context) {
        return context.actor().actorType() == PrincipalType.SYSTEM ? context.executionReference() : null;
    }

    private static Long actorId(SecurityContext context) {
        return context.actor().actorId();
    }

    private static Long actorIdIf(SecurityContext context, PrincipalType type) {
        return context.actor().actorType() == type ? context.actor().actorId() : null;
    }

    private static TodoException notFound(Long todoId) {
        return new TodoException(ErrorType.NOT_FOUND, "TODO_NOT_FOUND", "todo not found: " + todoId);
    }

    private static String render(String template, Map<String, String> variables) {
        if (template == null || template.isBlank()) {
            return template;
        }
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(1);
            String value = variables.getOrDefault(key, "");
            matcher.appendReplacement(result, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private static String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) {
            return first;
        }
        if (second != null && !second.isBlank()) {
            return second;
        }
        return null;
    }
}
