package io.saasforge.authsession.adapter.retention;

import io.saasforge.authsession.adapter.persistence.mybatis.AuthRefreshTokenMapper;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.port.RetentionCleanupContributor;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

public final class AuthRefreshTokenRetentionContributor implements RetentionCleanupContributor {

    private static final RetentionPolicyView POLICY = new RetentionPolicyView(
            "auth-refresh-token", 800, RetentionAction.DELETE,
            Duration.ofDays(30), Duration.ofDays(1), false
    );

    private final AuthRefreshTokenMapper mapper;

    public AuthRefreshTokenRetentionContributor(AuthRefreshTokenMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
    }

    @Override public RetentionResourceScope resourceScope() { return RetentionResourceScope.APP; }
    @Override public String targetCode() { return POLICY.targetCode(); }
    @Override public int order() { return POLICY.order(); }
    @Override public RetentionPolicyView policy() { return POLICY; }

    @Override
    public RetentionCandidateBatch findCandidates(RetentionCleanupContext context, RetentionCursor cursor, int limit) {
        return AuthRetentionSupport.batch(mapper.findRetentionCandidates(
                context.tenantId(), context.sourceAppId(), context.cutoff(),
                cursor == null ? null : cursor.eligibleAt(),
                cursor == null ? null : cursor.resourceId(), limit
        ), limit);
    }

    @Override
    public RetentionMutationResult apply(
            RetentionCleanupContext context,
            RetentionAction action,
            List<Long> resourceIds
    ) {
        AuthRetentionSupport.requireDelete(action, resourceIds);
        return RetentionMutationResult.deleted(
                mapper.deleteTerminalBefore(context.tenantId(), context.sourceAppId(), context.cutoff(), resourceIds)
        );
    }
}
