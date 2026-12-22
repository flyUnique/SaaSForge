package io.saasforge.asynctask.port;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobInvocationLease;
import io.saasforge.asynctask.core.AsyncJobResult;

public interface AsyncJobLocalExecutionUseCase {
    AsyncJobInvocationLease prepare(Long tenantId, Long sourceAppId, Long jobId, String invocationCode);

    AsyncJob complete(AsyncJobInvocationLease lease, AsyncJobResult result);
}
