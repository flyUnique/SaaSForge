package io.saasforge.retention.adapter.persistence.mybatis;

import io.saasforge.retention.application.RetentionExecutionLock;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Objects;
import java.time.Duration;

public final class PostgresRetentionExecutionLock implements RetentionExecutionLock {
    private final DataRetentionHoldMapper mapper;
    public PostgresRetentionExecutionLock(DataRetentionHoldMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
    }
    public void configureTimeout(Duration remainingBudget) {
        requireTransaction();
        if (remainingBudget.isNegative() || remainingBudget.isZero()) {
            throw new IllegalArgumentException("remaining cleanup budget must be positive");
        }
        mapper.configureStatementTimeout(Math.max(1L, remainingBudget.toMillis()) + "ms");
    }
    public void lockResource(Long tenantId, Long sourceAppId, String resourceTargetCode) {
        requireTransaction();
        mapper.lock("data-retention:resource:" + tenantId + ":" + sourceAppId + ":" + resourceTargetCode);
    }
    public boolean tryLockResource(Long tenantId, Long sourceAppId, String resourceTargetCode) {
        requireTransaction();
        return mapper.tryLock("data-retention:resource:" + tenantId + ":" + sourceAppId + ":" + resourceTargetCode);
    }
    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("retention serialization requires an active database transaction");
        }
    }
}
