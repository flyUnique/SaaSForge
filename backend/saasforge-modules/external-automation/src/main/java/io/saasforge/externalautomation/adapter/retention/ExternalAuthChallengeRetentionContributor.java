package io.saasforge.externalautomation.adapter.retention;

import io.saasforge.externalautomation.adapter.persistence.mybatis.ExternalAuthChallengeMapper;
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

public final class ExternalAuthChallengeRetentionContributor implements RetentionCleanupContributor {

    public static final Set<String> TERMINAL_STATUSES = Set.of("CONSUMED", "EXPIRED", "CANCELLED");
    private static final RetentionPolicyView POLICY = new RetentionPolicyView(
            "external-auth-challenge", 650, RetentionAction.DELETE,
            Duration.ofDays(180), Duration.ofDays(1), false
    );

    private final ExternalAuthChallengeMapper mapper;

    public ExternalAuthChallengeRetentionContributor(ExternalAuthChallengeMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
    }

    @Override
    public io.saasforge.retention.core.RetentionResourceScope resourceScope() {
        return io.saasforge.retention.core.RetentionResourceScope.APP;
    }

    @Override public String targetCode() { return POLICY.targetCode(); }
    @Override public int order() { return POLICY.order(); }
    @Override public RetentionPolicyView policy() { return POLICY; }

    @Override
    public RetentionCandidateBatch findCandidates(RetentionCleanupContext context, RetentionCursor cursor, int limit) {
        requireAppContext(context);
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }
        List<ExternalAuthChallengeRetentionRow> rows = mapper.findRetentionCandidates(
                context.sourceAppId(), context.tenantId(), TERMINAL_STATUSES, context.cutoff(),
                cursor == null ? null : cursor.eligibleAt(),
                cursor == null ? null : cursor.resourceId(), limit
        );
        if (rows.isEmpty()) {
            return RetentionCandidateBatch.empty();
        }
        List<RetentionCandidate> candidates = rows.stream()
                .map(row -> {
                    if (!context.sourceAppId().equals(row.sourceAppId())) {
                        throw new IllegalStateException("retention candidate source App does not match its batch");
                    }
                    return new RetentionCandidate(row.resourceId(), RetentionAction.DELETE, row.eligibleAt());
                })
                .toList();
        ExternalAuthChallengeRetentionRow last = rows.getLast();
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
        requireAppContext(context);
        if (action != RetentionAction.DELETE) {
            throw new IllegalArgumentException("external auth challenge retention only supports DELETE");
        }
        return RetentionMutationResult.deleted(mapper.deleteTerminalBefore(
                context.sourceAppId(), context.tenantId(), TERMINAL_STATUSES, context.cutoff(), resourceIds
        ));
    }
    private static void requireAppContext(RetentionCleanupContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.resourceScope() != io.saasforge.retention.core.RetentionResourceScope.APP) {
            throw new IllegalArgumentException("external auth challenge retention requires App scope");
        }
        io.saasforge.security.ExecutionScope.APP.validate(context.tenantId(), context.sourceAppId());
    }
}
