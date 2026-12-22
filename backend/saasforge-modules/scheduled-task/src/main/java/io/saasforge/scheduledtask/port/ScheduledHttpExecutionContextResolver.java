package io.saasforge.scheduledtask.port;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.security.SecurityContext;

@FunctionalInterface
public interface ScheduledHttpExecutionContextResolver {
    /** Restore registered App and active tenant from the validated persisted job; actual executor is SYSTEM. */
    SecurityContext resolve(AsyncJob job);
}
