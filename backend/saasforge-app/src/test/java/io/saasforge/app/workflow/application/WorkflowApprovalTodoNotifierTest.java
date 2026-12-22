package io.saasforge.app.workflow.application;

import io.saasforge.todo.domain.TodoAssigneeType;
import io.saasforge.todo.domain.TodoCloseReason;
import io.saasforge.todo.domain.TodoClosedByType;
import io.saasforge.todo.domain.TodoItem;
import io.saasforge.todo.domain.TodoStatus;
import io.saasforge.todo.port.TodoRepository;
import io.saasforge.workflow.core.runtime.WorkflowApprovalTaskStatus;
import io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotification;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class WorkflowApprovalTodoNotifierTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-08-26T03:00:00Z"), ZoneOffset.UTC);

    @Test
    void createsOneTodoPerApprovalCandidateAndKeepsCreationIdempotent() {
        TestTodoRepository repository = new TestTodoRepository();
        WorkflowApprovalTodoNotifier notifier = new WorkflowApprovalTodoNotifier(
                repository,
                new AtomicLong(9000L)::incrementAndGet,
                CLOCK
        );
        WorkflowApprovalTaskNotification notification = notification(
                WorkflowApprovalTaskStatus.ACTIVE,
                List.of("SYS_USER:1001", "ROLE:OPS")
        );

        notifier.onApprovalTaskCreated(notification);
        notifier.onApprovalTaskCreated(notification);

        assertThat(repository.items())
                .hasSize(2)
                .satisfiesExactly(
                        todo -> {
                            assertThat(todo.assigneeType()).isEqualTo(TodoAssigneeType.USER);
                            assertThat(todo.assigneeId()).isEqualTo(1001L);
                            assertThat(todo.assigneeCode()).isNull();
                            assertThat(todo.idempotencyKey())
                                    .isEqualTo("workflow-approval-todo:2:5001:SYS_USER:1001");
                        },
                        todo -> {
                            assertThat(todo.assigneeType()).isEqualTo(TodoAssigneeType.ROLE);
                            assertThat(todo.assigneeId()).isNull();
                            assertThat(todo.assigneeCode()).isEqualTo("OPS");
                            assertThat(todo.idempotencyKey())
                                    .isEqualTo("workflow-approval-todo:2:5001:ROLE:OPS");
                        }
                );
        assertThat(repository.items())
                .allSatisfy(todo -> {
                    assertThat(todo.status()).isEqualTo(TodoStatus.OPEN);
                    assertThat(todo.bizType()).isEqualTo("workflow_approval");
                    assertThat(todo.bizId()).isEqualTo("5001");
                    assertThat(todo.actionPayload()).contains("\"runId\":\"8001\"");
                    assertThat(todo.actionPayload()).contains("\"nodeRunId\":\"9001\"");
                    assertThat(todo.actionPayload()).contains("\"approvalTaskId\":\"5001\"");
                });
    }

    @Test
    void closesOpenApprovalTodosWhenApprovalCompletesOrTimesOut() {
        TestTodoRepository repository = new TestTodoRepository();
        WorkflowApprovalTodoNotifier notifier = new WorkflowApprovalTodoNotifier(
                repository,
                new AtomicLong(9100L)::incrementAndGet,
                CLOCK
        );
        WorkflowApprovalTaskNotification notification = notification(
                WorkflowApprovalTaskStatus.ACTIVE,
                List.of("ORG:2001")
        );
        notifier.onApprovalTaskCreated(notification);

        notifier.onApprovalTaskCompleted(notification(WorkflowApprovalTaskStatus.COMPLETED, List.of("ORG:2001")));
        notifier.onApprovalTaskTimedOut(notification(WorkflowApprovalTaskStatus.TIMED_OUT, List.of("ORG:2001")));

        assertThat(repository.findOpenByBiz(notification.tenantId(), notification.sourceAppId(), "workflow_approval", "5001")).isEmpty();
        assertThat(repository.items())
                .singleElement()
                .satisfies(todo -> {
                    assertThat(todo.status()).isEqualTo(TodoStatus.CANCELLED);
                    assertThat(todo.closeReason()).isEqualTo(TodoCloseReason.AUTO_BIZ);
                    assertThat(todo.closedByType()).isEqualTo(TodoClosedByType.SYSTEM);
                    assertThat(todo.closedById()).isNull();
                });
    }

    private static WorkflowApprovalTaskNotification notification(
            WorkflowApprovalTaskStatus status,
            List<String> candidateKeys
    ) {
        return new WorkflowApprovalTaskNotification(
                1L,
                2L,
                8001L,
                "approval_flow",
                1,
                9001L,
                "approval",
                "Approval",
                5001L,
                status,
                candidateKeys,
                Map.of("candidates", candidateKeys),
                Instant.parse("2026-08-26T04:00:00Z")
        );
    }

    private static final class TestTodoRepository implements TodoRepository {

        private final List<TodoItem> items = new ArrayList<>();

        @Override
        public synchronized void save(TodoItem item) {
            items.removeIf(existing -> existing.id().equals(item.id()));
            items.add(item);
        }

        @Override
        public synchronized Optional<TodoItem> findById(Long tenantId, Long sourceAppId, Long id) {
            return items.stream()
                    .filter(item -> item.tenantId().equals(tenantId))
                    .filter(item -> item.sourceAppId().equals(sourceAppId))
                    .filter(item -> item.id().equals(id))
                    .findFirst();
        }

        @Override
        public synchronized Optional<TodoItem> findByIdempotencyKey(Long tenantId, Long sourceAppId, String idempotencyKey) {
            return items.stream()
                    .filter(item -> item.tenantId().equals(tenantId))
                    .filter(item -> item.sourceAppId().equals(sourceAppId))
                    .filter(item -> item.idempotencyKey().equals(idempotencyKey))
                    .findFirst();
        }

        @Override
        public synchronized List<TodoItem> findOpenByBiz(Long tenantId, Long sourceAppId, String bizType, String bizId) {
            return items.stream()
                    .filter(item -> item.tenantId().equals(tenantId))
                    .filter(item -> item.sourceAppId().equals(sourceAppId))
                    .filter(item -> item.bizType().equals(bizType))
                    .filter(item -> item.bizId().equals(bizId))
                    .filter(TodoItem::isOpen)
                    .sorted(Comparator.comparing(TodoItem::openedAt))
                    .toList();
        }

        @Override
        public io.saasforge.todo.application.TodoPage pageVisible(Long tenantId, Long sourceAppId,
                Long userId, Set<String> roleCodes, Set<Long> orgIds, Long customerId,
                TodoStatus status, int pageNo, int pageSize) {
            return new io.saasforge.todo.application.TodoPage(List.of(), 0);
        }

        private synchronized List<TodoItem> items() {
            return items.stream()
                    .sorted(Comparator.comparing(TodoItem::id))
                    .toList();
        }
    }
}
