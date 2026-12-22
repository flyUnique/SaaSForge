package io.saasforge.todo.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TodoItemTest {

    private final Instant now = Instant.parse("2026-07-10T00:00:00Z");

    @Test
    void opensAndMarksDoneIdempotently() {
        TodoItem open = TodoItem.open(
                1L, 1L, 1L, "处理审核", "有新的审核待处理", TodoPriority.HIGH,
                TodoAssigneeType.USER, 1001L, null,
                "TEST_BIZ", "9001", "todo.test.review.requested", "evt-1", "review",
                "review:evt-1", "{}", now
        );

        TodoItem done = open.markDone(TodoClosedByType.SYS_USER, 1001L, null, now.plusSeconds(10));
        TodoItem again = done.markDone(TodoClosedByType.SYS_USER, 1001L, null, now.plusSeconds(20));

        assertThat(done.status()).isEqualTo(TodoStatus.DONE);
        assertThat(done.closeReason()).isEqualTo(TodoCloseReason.MANUAL);
        assertThat(again).isSameAs(done);
    }

    @Test
    void autoBizCancelIsIdempotentOnTerminal() {
        TodoItem open = TodoItem.open(
                2L, 1L, 1L, "处理补充资料", null, TodoPriority.NORMAL,
                TodoAssigneeType.CUSTOMER, 5001L, null,
                "TEST_CUSTOMER", "8001", "todo.test.supplement.requested", "evt-2", "supplement",
                "supplement:evt-2", "{}", now
        );

        TodoItem cancelled = open.markCancelled(TodoCloseReason.AUTO_BIZ, TodoClosedByType.SYSTEM, null, "event:evt-close", now);
        assertThat(cancelled.status()).isEqualTo(TodoStatus.CANCELLED);
        assertThat(cancelled.closedById()).isNull();
        assertThat(cancelled.closedExecutionReference()).isEqualTo("event:evt-close");
        assertThat(cancelled.markCancelled(TodoCloseReason.MANUAL, TodoClosedByType.SYS_USER, 1L, null, now))
                .isSameAs(cancelled);
    }

    @Test
    void roleAssigneeRequiresCode() {
        assertThatThrownBy(() -> TodoItem.open(
                3L, 1L, 1L, "角色待办", null, TodoPriority.NORMAL,
                TodoAssigneeType.ROLE, null, null,
                "TEST_BIZ", "1", "E", "e", "r", "r:e", "{}", now
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("assigneeCode");
    }
    @Test
    void closingRequiresRegisteredIdentityOrRealSystemExecutionReference() {
        TodoItem open = TodoItem.open(4L, 1L, 11L, "Review", null, TodoPriority.NORMAL,
                TodoAssigneeType.USER, 7L, null, "sample", "1", "created", "event-created", "rule",
                "rule:event-created", "{}", now);
        assertThatThrownBy(() -> open.markCancelled(TodoCloseReason.AUTO_BIZ, TodoClosedByType.SYSTEM, null, null, now))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> open.markDone(TodoClosedByType.SYS_USER, 0L, null, now))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
