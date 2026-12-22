package io.saasforge.dataexchange.application.port;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.security.SecurityContext;

/** Restores and reauthorizes the persisted export requester from a trusted identity source. */
public interface ExportExecutionContextResolver {
    SecurityContext resolve(AsyncJob job);
}
