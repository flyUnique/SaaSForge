package io.saasforge.messaging.adapter.retention;

import io.saasforge.messaging.adapter.persistence.mybatis.consume.MessageConsumeLogMapper;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.port.RetentionCleanupContributor;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.TenantIds;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

public final class MessagingConsumeRetentionContributor implements RetentionCleanupContributor {

    private static final int SUCCESS_ORDER = 702;
    private static final int FAILURE_ORDER = 703;

    private final MessageConsumeLogMapper mapper;
    private final String targetCode;
    private final ExecutionScope executionScope;
    private final String status;
    private final RetentionPolicyView policy;

    public MessagingConsumeRetentionContributor(MessageConsumeLogMapper mapper, boolean failed, ExecutionScope executionScope) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.executionScope = Objects.requireNonNull(executionScope, "executionScope must not be null");
        this.targetCode = (failed ? "messaging-consume-failed" : "messaging-consume")
                + (executionScope == ExecutionScope.PLATFORM ? "-platform" : "");
        this.status = failed ? "FAILED" : "SUCCEEDED";
        Duration defaultAge = Duration.ofDays(failed ? 180 : 30);
        this.policy = new RetentionPolicyView(
                targetCode,
                failed ? FAILURE_ORDER : SUCCESS_ORDER,
                RetentionAction.DELETE,
                defaultAge,
                Duration.ofDays(1),
                false
        );
    }

    @Override
    public RetentionResourceScope resourceScope() {
        return executionScope == ExecutionScope.APP ? RetentionResourceScope.APP : RetentionResourceScope.TENANT;
    }

    @Override
    public String resourceTargetCode() {
        return "messaging-consume" + (executionScope == io.saasforge.security.ExecutionScope.PLATFORM ? "-platform" : "");
    }

    @Override
    public String targetCode() {
        return targetCode;
    }

    public String status() {
        return status;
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
        if (executionScope == ExecutionScope.PLATFORM && !TenantIds.DEFAULT_PLATFORM_TENANT_ID.equals(context.tenantId())) {
            return RetentionCandidateBatch.empty();
        }
        if (context.resourceScope() != resourceScope()) {
            throw new IllegalArgumentException("messaging retention resource scope does not match execution scope");
        }
        executionScope.validate(context.tenantId(), context.sourceAppId());
        List<MessagingRetentionCandidateRow> rows = mapper.findRetentionCandidates(
                context.tenantId(),
                executionScope.name(),
                context.sourceAppId(),
                status,
                context.cutoff(),
                cursor == null ? null : cursor.eligibleAt(),
                cursor == null ? null : cursor.resourceId(),
                limit
        );
        return MessagingRetentionSupport.toBatch(rows, RetentionAction.DELETE, limit);
    }

    @Override
    public RetentionMutationResult apply(
            RetentionCleanupContext context,
            RetentionAction action,
            List<Long> resourceIds
    ) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.resourceScope() != resourceScope()) {
            throw new IllegalArgumentException("messaging retention resource scope does not match execution scope");
        }
        executionScope.validate(context.tenantId(), context.sourceAppId());
        MessagingRetentionSupport.requireDelete(action, resourceIds);
        return RetentionMutationResult.deleted(mapper.deleteTerminalBefore(
                context.tenantId(),
                executionScope.name(),
                context.sourceAppId(),
                status,
                context.cutoff(),
                resourceIds
        ));
    }
}
