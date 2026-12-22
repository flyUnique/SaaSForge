package io.saasforge.retention.port;

/** Transaction-scoped Hold/reference serialization shared by resource owners and retention cleanup.
 * The configured implementation must be the same lock used by Hold creation; locks last until commit.
 */
@FunctionalInterface
public interface RetentionResourceLock {
    void lockResource(Long tenantId, Long sourceAppId, String resourceTargetCode);
}
