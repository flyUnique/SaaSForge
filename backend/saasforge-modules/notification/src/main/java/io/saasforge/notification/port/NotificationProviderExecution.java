package io.saasforge.notification.port;

import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.Objects;

/** Internal context of the persisted delivery that selected a native provider. */
public record NotificationProviderExecution(SecurityContext context, long deliveryVersion, JobAttempt job, Instant deadline) {
    public NotificationProviderExecution {
        Objects.requireNonNull(context);
        Objects.requireNonNull(deadline);
    }

    public record JobAttempt(Long jobId, int physicalAttempt) {
        public JobAttempt {
            if (jobId == null || jobId <= 0 || physicalAttempt < 1) {
                throw new IllegalArgumentException("NOTIFICATION_JOB_ATTEMPT_REQUIRED");
            }
        }
    }
}
