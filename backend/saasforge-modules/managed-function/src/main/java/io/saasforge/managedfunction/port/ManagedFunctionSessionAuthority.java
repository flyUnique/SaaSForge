package io.saasforge.managedfunction.port;

import io.saasforge.managedfunction.application.ManagedFunctionControlPlaneProfile;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;

import java.time.Instant;

/** The caller's scoped grant for one pinned control-plane target. */
public interface ManagedFunctionSessionAuthority {
    enum Action { CREATE, INSPECT, LIST, RENEW, PAUSE, RESUME, TERMINATE }

    ManagedFunctionControlPlaneProfile profile();
    String accountId();

    <T> T use(Action action, ManagedFunctionTargetSnapshot target, String sessionId,
            WireAction<T> wire) throws Exception;

    @FunctionalInterface
    interface WireAction<T> {
        T apply(ManagedFunctionControlPlaneCredentials keys, Instant expiresAt, Runnable dispatch) throws Exception;
    }
}
