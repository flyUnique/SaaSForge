package io.saasforge.asynctask.adapter.persistence.mybatis.job;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.asynctask.port.AsyncJobDeletionListener;
import io.saasforge.security.ExecutionScope;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Shared atomic deletion protocol for control operations and retention batches. */
public final class MybatisAsyncJobDeletion {
    private static final Set<String> TERMINAL_STATUSES = Set.of("SUCCEEDED", "FAILED", "TIMEOUT", "CANCELLED");

    private final AsyncJobMapper mapper;
    private final List<AsyncJobDeletionListener> listeners;
    private final TransactionTemplate transaction;

    public MybatisAsyncJobDeletion(AsyncJobMapper mapper, PlatformTransactionManager transactionManager,
            List<AsyncJobDeletionListener> listeners) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.listeners = List.copyOf(Objects.requireNonNull(listeners, "listeners must not be null"));
        this.transaction = new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager must not be null"));
    }

    public boolean deleteIfVersionMatches(ExecutionScope scope, Long tenantId, Long sourceAppId,
            Long jobId, long expectedVersionNo) {
        Objects.requireNonNull(scope, "scope must not be null").validate(tenantId, sourceAppId);
        Objects.requireNonNull(jobId, "jobId must not be null");
        return Boolean.TRUE.equals(transaction.execute(status -> {
            var eligible = mapper.selectOne(scopedVersion(scope, tenantId, sourceAppId, jobId, expectedVersionNo)
                    .select(AsyncJobEntity::getJobId).last("FOR UPDATE"));
            if (eligible == null) {
                return false;
            }
            beforeDelete(scope, tenantId, sourceAppId, List.of(jobId));
            int deleted = mapper.delete(scopedVersion(scope, tenantId, sourceAppId, jobId, expectedVersionNo));
            requireDeletedCount(deleted, 1);
            return true;
        }));
    }

    public int deleteTerminalBefore(ExecutionScope scope, Long tenantId, Long sourceAppId, Set<String> statuses,
            Instant cutoff, List<Long> resourceIds, Long currentJobId) {
        Objects.requireNonNull(scope, "scope must not be null").validate(tenantId, sourceAppId);
        Objects.requireNonNull(statuses, "statuses must not be null");
        Objects.requireNonNull(cutoff, "cutoff must not be null");
        List<Long> ids = List.copyOf(Objects.requireNonNull(resourceIds, "resourceIds must not be null"));
        if (ids.isEmpty()) {
            return 0;
        }
        if (statuses.isEmpty() || !TERMINAL_STATUSES.containsAll(statuses)) {
            throw new IllegalArgumentException("only terminal async jobs can be deleted");
        }
        return Objects.requireNonNull(transaction.execute(status -> {
            List<Long> eligibleIds = List.copyOf(mapper.lockTerminalBefore(tenantId, scope.name(), sourceAppId,
                    statuses, cutoff, ids, currentJobId));
            if (eligibleIds.isEmpty()) {
                return 0;
            }
            beforeDelete(scope, tenantId, sourceAppId, eligibleIds);
            int deleted = mapper.deleteTerminalBefore(tenantId, scope.name(), sourceAppId,
                    statuses, cutoff, eligibleIds, currentJobId);
            requireDeletedCount(deleted, eligibleIds.size());
            return deleted;
        }));
    }

    private void beforeDelete(ExecutionScope scope, Long tenantId, Long sourceAppId, List<Long> ids) {
        for (AsyncJobDeletionListener listener : listeners) {
            listener.beforeDelete(scope, tenantId, sourceAppId, ids);
        }
    }

    private static LambdaQueryWrapper<AsyncJobEntity> scopedVersion(ExecutionScope scope, Long tenantId,
            Long sourceAppId, Long jobId, long expectedVersionNo) {
        return Wrappers.lambdaQuery(AsyncJobEntity.class)
                .eq(AsyncJobEntity::getTenantId, tenantId)
                .eq(AsyncJobEntity::getExecutionScope, scope.name())
                .eq(sourceAppId != null, AsyncJobEntity::getSourceAppId, sourceAppId)
                .isNull(sourceAppId == null, AsyncJobEntity::getSourceAppId)
                .eq(AsyncJobEntity::getJobId, jobId)
                .eq(AsyncJobEntity::getVersionNo, expectedVersionNo)
                .in(AsyncJobEntity::getStatus, TERMINAL_STATUSES);
    }

    private static void requireDeletedCount(int actual, int expected) {
        if (actual != expected) {
            throw new OptimisticLockingFailureException("locked async jobs changed during deletion");
        }
    }
}
