package io.saasforge.externalautomation.adapter.todo;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.externalautomation.port.ExternalAutomationManualReviewQueue;
import io.saasforge.todo.domain.TodoAssigneeType;
import io.saasforge.todo.domain.TodoItem;
import io.saasforge.todo.domain.TodoPriority;
import io.saasforge.todo.port.TodoRepository;

import java.time.Clock;
import java.util.Objects;

/** Todo adapter for cases that cannot be safely automated, including CAPTCHA. */
public final class TodoExternalAutomationManualReviewQueue implements ExternalAutomationManualReviewQueue {

    public static final String REVIEW_ROLE_CODE = "EXTERNAL_AUTOMATION_MANUAL_REVIEW";
    private static final String BIZ_TYPE = "external-site-account";
    private static final String EVENT_TYPE = "EXTERNAL_AUTOMATION_MANUAL_REQUIRED";

    private final TodoRepository todoRepository;
    private final Clock clock;

    public TodoExternalAutomationManualReviewQueue(TodoRepository todoRepository, Clock clock) {
        this.todoRepository = Objects.requireNonNull(todoRepository, "todoRepository must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public void open(Long tenantId, Long sourceAppId, Long accountId, Long jobId, String reason) {
        String idempotencyKey = "external-automation-manual-review:" + Objects.requireNonNull(jobId, "jobId must not be null");
        if (todoRepository.findByIdempotencyKey(tenantId, sourceAppId, idempotencyKey).isPresent()) {
            return;
        }
        TodoItem item = TodoItem.open(
                MybatisPlusIdGenerator.nextId(), Objects.requireNonNull(tenantId, "tenantId must not be null"),
                Objects.requireNonNull(sourceAppId, "sourceAppId must not be null"),
                "外部站点自动化需要人工处理", "原因：" + Objects.requireNonNull(reason, "reason must not be null"),
                TodoPriority.HIGH, TodoAssigneeType.ROLE, null, REVIEW_ROLE_CODE,
                BIZ_TYPE, accountId.toString(), EVENT_TYPE, jobId.toString(), EVENT_TYPE,
                idempotencyKey, "{\"jobId\":\"" + jobId + "\",\"reason\":\"" + reason + "\"}", clock.instant()
        );
        todoRepository.save(item);
    }
}
