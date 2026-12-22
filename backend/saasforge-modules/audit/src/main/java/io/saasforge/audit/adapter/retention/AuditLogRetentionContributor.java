package io.saasforge.audit.adapter.retention;

import io.saasforge.audit.adapter.persistence.mybatis.AuditLogMapper;
import io.saasforge.audit.event.AuditRetentionClass;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.security.ExecutionScope;
import io.saasforge.retention.port.RetentionCleanupContributor;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

public final class AuditLogRetentionContributor implements RetentionCleanupContributor {

    private static final int OPERATIONAL_ORDER = 800;
    private static final int SECURITY_ORDER = 801;
    private static final int REGULATED_ORDER = 802;

    private final AuditLogMapper mapper;
    private final AuditRetentionClass retentionClass;
    private final ExecutionScope executionScope;
    private final RetentionPolicyView policy;

    private AuditLogRetentionContributor(
            AuditLogMapper mapper,
            AuditRetentionClass retentionClass,
            String targetCode,
            int order,
            Duration age,
            ExecutionScope executionScope
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.executionScope = Objects.requireNonNull(executionScope, "executionScope must not be null");
        this.retentionClass = Objects.requireNonNull(retentionClass, "retentionClass must not be null");
        this.policy = new RetentionPolicyView(
                AuditRetentionSupport.targetCode(targetCode, executionScope),
                order,
                RetentionAction.DELETE,
                age,
                age,
                true
        );
    }

    public static AuditLogRetentionContributor operational(AuditLogMapper mapper, ExecutionScope executionScope) {
        return new AuditLogRetentionContributor(
                mapper,
                AuditRetentionClass.OPERATIONAL,
                "audit-log-operational",
                OPERATIONAL_ORDER,
                Duration.ofDays(365),
                executionScope
        );
    }

    public static AuditLogRetentionContributor security(AuditLogMapper mapper, ExecutionScope executionScope) {
        return new AuditLogRetentionContributor(
                mapper,
                AuditRetentionClass.SECURITY,
                "audit-log-security",
                SECURITY_ORDER,
                Duration.ofDays(730),
                executionScope
        );
    }

    public static AuditLogRetentionContributor regulated(AuditLogMapper mapper, ExecutionScope executionScope) {
        return new AuditLogRetentionContributor(
                mapper,
                AuditRetentionClass.REGULATED,
                "audit-log-regulated",
                REGULATED_ORDER,
                Duration.ofDays(1825),
                executionScope
        );
    }

    @Override
    public RetentionResourceScope resourceScope() {
        return AuditRetentionSupport.resourceScope(executionScope);
    }

    @Override
    public String resourceTargetCode() {
        return AuditRetentionSupport.targetCode("audit-log", executionScope);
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
        RetentionCleanupContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        if (executionScope == ExecutionScope.PLATFORM
                && !io.saasforge.security.TenantIds.DEFAULT_PLATFORM_TENANT_ID.equals(requiredContext.tenantId())) {
            return RetentionCandidateBatch.empty();
        }
        AuditRetentionSupport.requireScope(requiredContext, executionScope);
        return AuditRetentionSupport.batch(
                mapper.findRetentionDue(
                        requiredContext.tenantId(),
                        executionScope.name(),
                        requiredContext.sourceAppId(),
                        retentionClass.name(),
                        requiredContext.now(),
                        cursor == null ? null : cursor.eligibleAt(),
                        cursor == null ? null : cursor.resourceId(),
                        limit
                ),
                RetentionAction.DELETE,
                limit
        );
    }

    @Override
    public RetentionMutationResult apply(
            RetentionCleanupContext context,
            RetentionAction action,
            List<Long> resourceIds
    ) {
        RetentionCleanupContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        AuditRetentionSupport.requireScope(requiredContext, executionScope);
        AuditRetentionSupport.requireAction(action, RetentionAction.DELETE, resourceIds);
        return RetentionMutationResult.deleted(mapper.deleteRetentionDue(
                requiredContext.tenantId(),
                executionScope.name(),
                requiredContext.sourceAppId(),
                retentionClass.name(),
                requiredContext.now(),
                resourceIds
        ));
    }
}
