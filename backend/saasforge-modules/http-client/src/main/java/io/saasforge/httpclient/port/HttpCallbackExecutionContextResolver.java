package io.saasforge.httpclient.port;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.security.SecurityContext;

/** Application owns admission and restoration of current caller authority. */
public interface HttpCallbackExecutionContextResolver {
    SecurityContext authorizeSubmission(SecurityContext context);
    SecurityContext resolve(AsyncJob job);
}
