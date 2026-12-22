package io.saasforge.credential.adapter.maintenance;

import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.port.CredentialRetentionScanPort;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.retention.port.RetentionCleanupContributor;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

public final class CredentialSecretRetentionContributor implements RetentionCleanupContributor {
    private static final int MAX_BATCH_SIZE = 1000;

    public enum Target {
        TENANT("credential-secret-material", 350, RetentionResourceScope.APP),
        APP("credential-app-secret-material", 351, RetentionResourceScope.PLATFORM),
        GLOBAL("credential-platform-secret-material", 352, RetentionResourceScope.PLATFORM);

        private final RetentionPolicyView policy;
        private final RetentionResourceScope resourceScope;

        Target(String code, int order, RetentionResourceScope resourceScope) {
            this.policy = new RetentionPolicyView(code, order, RetentionAction.DELETE, Duration.ZERO, Duration.ZERO, true);
            this.resourceScope = resourceScope;
        }
    }

    private final Target target;
    private final CredentialRetentionScanPort scan;
    private final SecretPurger purger;

    @FunctionalInterface
    public interface SecretPurger {
        int purge(CredentialScope scope, Long credentialId, Instant cutoff, String source);
    }

    public CredentialSecretRetentionContributor(Target target, CredentialRetentionScanPort scan,
            SecretPurger purger) {
        this.target = Objects.requireNonNull(target);
        this.scan = Objects.requireNonNull(scan);
        this.purger = Objects.requireNonNull(purger);
    }

    @Override public String targetCode() { return policy().targetCode(); }
    @Override public int order() { return policy().order(); }
    @Override public RetentionPolicyView policy() { return target.policy; }
    @Override public RetentionResourceScope resourceScope() { return target.resourceScope; }
    @Override public boolean supportsHolds() { return false; }

    @Override
    public RetentionCandidateBatch findCandidates(RetentionCleanupContext context, RetentionCursor cursor, int limit) {
        requireScope(context);
        int batchSize = Math.min(limit, maximumBatchSize());
        var afterTime = cursor == null ? null : cursor.eligibleAt();
        Long afterId = cursor == null ? null : cursor.resourceId();
        var rows = switch (target) {
            case TENANT -> scan.scan(tenantScope(context), context.cutoff(), afterTime, afterId, batchSize);
            case APP -> scan.scanAppOwners(context.cutoff(), afterTime, afterId, batchSize);
            case GLOBAL -> scan.scan(CredentialScope.global(), context.cutoff(), afterTime, afterId, batchSize);
        };
        if (rows.isEmpty()) return RetentionCandidateBatch.empty();
        var last = rows.getLast();
        return new RetentionCandidateBatch(rows.stream()
                .map(row -> new RetentionCandidate(row.credentialId(), RetentionAction.DELETE, row.eligibleAt())).toList(),
                new RetentionCursor(last.eligibleAt(), last.credentialId()), rows.size() == batchSize);
    }

    @Override
    public RetentionMutationResult apply(RetentionCleanupContext context, RetentionAction action, List<Long> ids) {
        requireScope(context);
        if (action != RetentionAction.DELETE || ids == null || ids.isEmpty() || ids.size() > maximumBatchSize()) {
            throw new IllegalArgumentException("CREDENTIAL_RETENTION_REQUEST_INVALID");
        }
        if (context.dryRun()) return RetentionMutationResult.deleted(0);
        if (context.currentJobId() == null || context.currentJobId() <= 0) {
            throw new IllegalArgumentException("CREDENTIAL_RETENTION_SOURCE_REQUIRED");
        }
        String source = "data-retention-job:" + context.currentJobId();
        long changed = 0;
        for (Long id : ids) {
            var scope = switch (target) {
                case TENANT -> tenantScope(context);
                case APP -> scan.findAppOwner(id).orElse(null);
                case GLOBAL -> CredentialScope.global();
            };
            if (scope != null && purger.purge(scope, id, context.cutoff(), source) > 0) changed++;
        }
        return RetentionMutationResult.deleted(changed);
    }

    private int maximumBatchSize() {
        // An OAuth root can share a TLS root with other credentials. Keep each tenant lock plan in its own batch.
        return target == Target.TENANT ? 1 : MAX_BATCH_SIZE;
    }

    private void requireScope(RetentionCleanupContext context) {
        if (context.resourceScope() != resourceScope()) {
            throw new IllegalArgumentException("CREDENTIAL_RETENTION_SCOPE_MISMATCH");
        }
    }

    private static CredentialScope tenantScope(RetentionCleanupContext context) {
        return new CredentialScope(context.sourceAppId(), context.tenantId());
    }
}
