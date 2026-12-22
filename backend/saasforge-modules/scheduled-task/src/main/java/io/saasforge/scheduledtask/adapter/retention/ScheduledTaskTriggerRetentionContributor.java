package io.saasforge.scheduledtask.adapter.retention;

import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.port.RetentionCleanupContributor;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.trigger.ScheduledTaskTriggerRecordMapper;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class ScheduledTaskTriggerRetentionContributor implements RetentionCleanupContributor {

    private static final Set<String> SUCCESS_STATUSES = Set.of("SUCCEEDED", "SKIPPED");
    private static final Set<String> FAILURE_STATUSES = Set.of("FAILED");

    private final ScheduledTaskTriggerRecordMapper mapper;
    private final Set<String> statuses;
    private final RetentionPolicyView policy;

    public ScheduledTaskTriggerRetentionContributor(ScheduledTaskTriggerRecordMapper mapper, boolean failed) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.statuses = failed ? FAILURE_STATUSES : SUCCESS_STATUSES;
        this.policy = new RetentionPolicyView(
                failed ? "scheduled-task-trigger-failed" : "scheduled-task-trigger",
                failed ? 501 : 500,
                RetentionAction.DELETE,
                Duration.ofDays(failed ? 365 : 90),
                Duration.ofDays(1),
                false
        );
    }

    @Override
    public String resourceTargetCode() {
        return "scheduled-task-trigger";
    }

    @Override
    public String targetCode() {
        return policy.targetCode();
    }

    @Override
    public int order() {
        return policy.order();
    }

    @Override
    public RetentionPolicyView policy() {
        return policy;
    }

    @Override
    public RetentionCandidateBatch findCandidates(
            RetentionCleanupContext context,
            RetentionCursor cursor,
            int limit
    ) {
        Objects.requireNonNull(context, "context must not be null");
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }
        List<ScheduledTaskRetentionCandidateRow> rows = mapper.findRetentionCandidates(
                context.tenantId(),
                statuses,
                context.cutoff(),
                cursor == null ? null : cursor.eligibleAt(),
                cursor == null ? null : cursor.resourceId(),
                limit,
                context.currentJobId()
        );
        if (rows.isEmpty()) {
            return RetentionCandidateBatch.empty();
        }
        List<RetentionCandidate> candidates = rows.stream()
                .map(row -> new RetentionCandidate(row.resourceId(), RetentionAction.DELETE, row.eligibleAt()))
                .toList();
        ScheduledTaskRetentionCandidateRow last = rows.getLast();
        return new RetentionCandidateBatch(
                candidates,
                new RetentionCursor(last.eligibleAt(), last.resourceId()),
                rows.size() == limit
        );
    }

    @Override
    public RetentionMutationResult apply(
            RetentionCleanupContext context,
            RetentionAction action,
            List<Long> resourceIds
    ) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(resourceIds, "resourceIds must not be null");
        if (action != RetentionAction.DELETE) {
            throw new IllegalArgumentException("scheduled trigger retention only supports DELETE");
        }
        if (resourceIds.isEmpty()) {
            throw new IllegalArgumentException("resourceIds must not be empty");
        }
        return RetentionMutationResult.deleted(mapper.deleteTerminalBefore(
                context.tenantId(),
                statuses,
                context.cutoff(),
                resourceIds,
                context.currentJobId()
        ));
    }
}
