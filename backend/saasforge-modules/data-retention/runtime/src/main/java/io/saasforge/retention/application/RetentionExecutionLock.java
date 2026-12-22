package io.saasforge.retention.application;

import java.time.Duration;

/** Transaction-scoped serialization; implementations must retain locks until transaction completion. */
public interface RetentionExecutionLock extends io.saasforge.retention.port.RetentionResourceLock {
    /** Fail closed unless the implementation supports the identical transaction lock without waiting. */
    default boolean tryLockResource(Long tenantId, Long sourceAppId, String resourceTargetCode) { return false; }
    void configureTimeout(Duration remainingBudget);
    void lockResource(Long tenantId, Long sourceAppId, String resourceTargetCode);
}
