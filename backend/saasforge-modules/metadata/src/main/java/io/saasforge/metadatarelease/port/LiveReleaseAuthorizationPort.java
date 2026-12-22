package io.saasforge.metadatarelease.port;

import io.saasforge.metadatarelease.core.model.ReleaseAccess;

/** Validates the actual original session and current IAM rights without substituting a target owner context. */
@FunctionalInterface
public interface LiveReleaseAuthorizationPort {
    void requireCurrent(ReleaseAccess original, String permission);

    default void requireAllCurrent(ReleaseAccess original, java.util.Set<String> permissions) {
        if (permissions == null || permissions.isEmpty()) throw new IllegalArgumentException("Explicit permission intent required");
        permissions.forEach(permission -> requireCurrent(original, permission));
    }

    default ReleaseAccess admit(ReleaseAccess original, String permission) {
        requireCurrent(original, permission);
        return original.withExecutionFence(lock -> requireCurrent(original, permission));
    }
}
