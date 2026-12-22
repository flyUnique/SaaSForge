package io.saasforge.asynctask.port;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.security.ExecutionScope;
import io.saasforge.asynctask.core.AsyncJobResult;

public interface AsyncJobHandler {

    String jobType();

    default boolean supportsExecutionScope(ExecutionScope executionScope) {
        return executionScope == ExecutionScope.APP;
    }

    AsyncJobResult handle(AsyncJob job);
}
