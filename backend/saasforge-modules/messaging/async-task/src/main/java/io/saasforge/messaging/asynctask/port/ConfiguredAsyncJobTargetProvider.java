package io.saasforge.messaging.asynctask.port;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobAdmission;
import io.saasforge.messaging.core.MessageTargetSelector;

/** Trusted application extension for a persisted SYSTEM configuration source. */
public interface ConfiguredAsyncJobTargetProvider {
    boolean supports(AsyncJob job);
    MessageTargetSelector select(AsyncJobAdmission admission);
}
