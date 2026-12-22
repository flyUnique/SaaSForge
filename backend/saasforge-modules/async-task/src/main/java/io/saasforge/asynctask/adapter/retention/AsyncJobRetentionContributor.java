package io.saasforge.asynctask.adapter.retention;

import io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobMapper;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisAsyncJobDeletion;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.port.RetentionCleanupContributor;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class AsyncJobRetentionContributor implements RetentionCleanupContributor {

    private static final Set<String> SUCCESS_STATUSES = Set.of("SUCCEEDED", "CANCELLED");
    private static final Set<String> FAILURE_STATUSES = Set.of("FAILED", "TIMEOUT");

    private final AsyncJobMapper mapper;
    private final MybatisAsyncJobDeletion deletion;
    private final io.saasforge.security.ExecutionScope executionScope;
    private final Set<String> statuses;
    private final RetentionPolicyView policy;

    public AsyncJobRetentionContributor(AsyncJobMapper mapper, boolean failed,
            io.saasforge.security.ExecutionScope executionScope, MybatisAsyncJobDeletion deletion) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.deletion = Objects.requireNonNull(deletion, "deletion must not be null");
        this.executionScope = Objects.requireNonNull(executionScope, "executionScope must not be null");
        this.statuses = failed ? FAILURE_STATUSES : SUCCESS_STATUSES;
        String targetCode = (failed ? "async-job-failed" : "async-job") + (executionScope == io.saasforge.security.ExecutionScope.PLATFORM ? "-platform" : "");
        Duration age = Duration.ofDays(failed ? 365 : 90);
        this.policy = new RetentionPolicyView(
                targetCode,
                (failed ? 901 : 900),
                RetentionAction.DELETE,
                age,
                Duration.ofDays(1),
                false
        );
    }

    @Override
    public io.saasforge.retention.core.RetentionResourceScope resourceScope() {
        return executionScope == io.saasforge.security.ExecutionScope.APP
                ? io.saasforge.retention.core.RetentionResourceScope.APP : io.saasforge.retention.core.RetentionResourceScope.TENANT;
    }

    @Override
    public String resourceTargetCode() {
        return "async-job" + (executionScope == io.saasforge.security.ExecutionScope.PLATFORM ? "-platform" : "");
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
        if (context.resourceScope() != resourceScope()) {
            throw new IllegalArgumentException("async retention resource scope does not match the target");
        }
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }
        if (executionScope == io.saasforge.security.ExecutionScope.PLATFORM
                && !io.saasforge.security.TenantIds.DEFAULT_PLATFORM_TENANT_ID.equals(context.tenantId())) {
            return RetentionCandidateBatch.empty();
        }
        executionScope.validate(context.tenantId(), context.sourceAppId());
        List<AsyncJobRetentionCandidateRow> rows = mapper.findRetentionCandidates(context.tenantId(),
                executionScope.name(),
                context.sourceAppId(),
                statuses,
                context.cutoff(),
                cursor == null ? null : cursor.eligibleAt(),
                cursor == null ? null : cursor.resourceId(),
                limit,
                context.currentJobId());
        if (rows.isEmpty()) {
            return RetentionCandidateBatch.empty();
        }
        List<RetentionCandidate> candidates = rows.stream()
                .map(row -> new RetentionCandidate(row.resourceId(), RetentionAction.DELETE, row.eligibleAt()))
                .toList();
        AsyncJobRetentionCandidateRow last = rows.getLast();
        return new RetentionCandidateBatch(
                candidates,
                new RetentionCursor(last.eligibleAt(), last.resourceId()),
                rows.size() == limit
        );
    }

    @Override
    public RetentionMutationResult apply(
            RetentionCleanupContext context,
            RetentionAction requestedAction,
            List<Long> resourceIds
    ) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.resourceScope() != resourceScope()) {
            throw new IllegalArgumentException("async retention resource scope does not match the target");
        }
        executionScope.validate(context.tenantId(), context.sourceAppId());
        Objects.requireNonNull(resourceIds, "resourceIds must not be null");
        if (requestedAction != RetentionAction.DELETE) {
            throw new IllegalArgumentException("retention action does not match async job target");
        }
        if (resourceIds.isEmpty()) {
            throw new IllegalArgumentException("resourceIds must not be empty");
        }
        return RetentionMutationResult.deleted(deletion.deleteTerminalBefore(executionScope, context.tenantId(),
                context.sourceAppId(), statuses, context.cutoff(), resourceIds, context.currentJobId()));
    }

}
