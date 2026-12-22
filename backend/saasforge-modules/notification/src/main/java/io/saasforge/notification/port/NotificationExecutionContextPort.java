package io.saasforge.notification.port;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.security.SecurityContext;

/** App restores current active IAM scope; notification never invents a tenant or user principal. */
@FunctionalInterface
public interface NotificationExecutionContextPort {
    SecurityContext restore(AsyncJob job);
}
