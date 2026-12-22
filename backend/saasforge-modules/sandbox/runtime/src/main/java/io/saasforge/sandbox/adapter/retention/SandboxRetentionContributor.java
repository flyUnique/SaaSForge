package io.saasforge.sandbox.adapter.retention;

import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.port.RetentionCleanupContributor;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

public final class SandboxRetentionContributor implements RetentionCleanupContributor {

    public static final String TARGET_CODE = "sandbox-instance";
    private static final RetentionPolicyView POLICY = new RetentionPolicyView(
            TARGET_CODE,
            980,
            RetentionAction.DELETE,
            Duration.ofDays(30),
            Duration.ofDays(1),
            false
    );

    private final Store store;

    public SandboxRetentionContributor(Store store) {
        this.store = Objects.requireNonNull(store, "store must not be null");
    }

    @Override
    public io.saasforge.retention.core.RetentionResourceScope resourceScope() {
        return io.saasforge.retention.core.RetentionResourceScope.APP;
    }

    @Override
    public String targetCode() {
        return TARGET_CODE;
    }

    @Override
    public int order() {
        return POLICY.order();
    }

    @Override
    public RetentionPolicyView policy() {
        return POLICY;
    }

    @Override
    public RetentionCandidateBatch findCandidates(
            RetentionCleanupContext context,
            RetentionCursor cursor,
            int limit
    ) {
        RetentionCleanupContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        requireAppContext(requiredContext);
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive");
        }
        List<Candidate> rows = store.findTerminalCandidates(
                requiredContext.tenantId(),
                requiredContext.sourceAppId(),
                requiredContext.cutoff(),
                cursor,
                limit);
        if (rows.isEmpty()) {
            return RetentionCandidateBatch.empty();
        }
        List<RetentionCandidate> candidates = rows.stream()
                .map(candidate -> new RetentionCandidate(
                        candidate.resourceId(),
                        RetentionAction.DELETE,
                        candidate.eligibleAt()))
                .toList();
        Candidate last = rows.getLast();
        return new RetentionCandidateBatch(
                candidates,
                new RetentionCursor(last.eligibleAt(), last.resourceId()),
                rows.size() == limit);
    }

    @Override
    public RetentionMutationResult apply(
            RetentionCleanupContext context,
            RetentionAction action,
            List<Long> resourceIds
    ) {
        RetentionCleanupContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        requireAppContext(requiredContext);
        Objects.requireNonNull(action, "action must not be null");
        List<Long> ids = List.copyOf(Objects.requireNonNull(resourceIds, "resourceIds must not be null"));
        if (action != RetentionAction.DELETE) {
            throw new IllegalArgumentException("sandbox retention only supports DELETE");
        }
        if (ids.isEmpty()) {
            throw new IllegalArgumentException("resourceIds must not be empty");
        }
        ids.forEach(id -> {
            if (id == null || id <= 0) {
                throw new IllegalArgumentException("resourceIds must contain positive IDs");
            }
        });
        if (requiredContext.dryRun()) {
            return RetentionMutationResult.deleted(0);
        }
        return RetentionMutationResult.deleted(store.deleteTerminal(
                requiredContext.tenantId(),
                requiredContext.sourceAppId(),
                requiredContext.cutoff(),
                ids));
    }

    private static void requireAppContext(RetentionCleanupContext context) {
        if (context.resourceScope() != io.saasforge.retention.core.RetentionResourceScope.APP) {
            throw new IllegalArgumentException("sandbox cleanup requires an App resource scope");
        }
        io.saasforge.security.ExecutionScope.APP.validate(context.tenantId(), context.sourceAppId());
    }

    public interface Store {

        List<Candidate> findTerminalCandidates(Long tenantId, Long sourceAppId, Instant cutoff, RetentionCursor cursor, int limit);

        long deleteTerminal(Long tenantId, Long sourceAppId, Instant cutoff, List<Long> resourceIds);
    }

    public record Candidate(Long resourceId, Instant eligibleAt) {

        public Candidate {
            if (resourceId == null || resourceId <= 0) {
                throw new IllegalArgumentException("resourceId must be positive");
            }
            Objects.requireNonNull(eligibleAt, "eligibleAt must not be null");
        }
    }
}
