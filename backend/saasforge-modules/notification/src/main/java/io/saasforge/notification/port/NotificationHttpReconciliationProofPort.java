package io.saasforge.notification.port;

import io.saasforge.notification.domain.http.NotificationHttpAttempt;
import io.saasforge.notification.domain.http.NotificationHttpDelivery;
import io.saasforge.security.SecurityContext;
import java.util.Optional;

/** Installed provider adapters must verify terminal non-acceptance AND that the original physical call ended. */
public interface NotificationHttpReconciliationProofPort {
    boolean available();
    Optional<Proof> verify(SecurityContext context,NotificationHttpDelivery binding,NotificationHttpAttempt original,String evidenceReference);
    record Proof(String idempotencyKey,String callToken,boolean originalExecutionEnded) { }
    static NotificationHttpReconciliationProofPort unavailable() {
        return new NotificationHttpReconciliationProofPort() {
            public boolean available() { return false; }
            public Optional<Proof> verify(SecurityContext c,NotificationHttpDelivery b,NotificationHttpAttempt a,String evidence) { return Optional.empty(); }
        };
    }
}
