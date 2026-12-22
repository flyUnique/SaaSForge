package io.saasforge.fileparsing.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner;
import io.saasforge.fileparsing.application.debug.FileParseDebugRunExecutor;

/** Only delegates to the owning application service; native AsyncJob owns scheduling and Job transitions. */
public final class FileParseDebugAsyncJobHandler implements AsyncJobHandler, AsyncJobHook, io.saasforge.asynctask.port.AsyncJobRetryGuard, io.saasforge.asynctask.port.AsyncJobReconciliationContributor {
    private final FileParseDebugRunExecutor service;
    private final java.util.concurrent.atomic.AtomicLong cursor=new java.util.concurrent.atomic.AtomicLong();
    public FileParseDebugAsyncJobHandler(FileParseDebugRunExecutor service) { this.service=service; }
    @Override public String jobType() { return FileParseDebugExecutionOwner.JOB_TYPE; }
    @Override public AsyncJobResult handle(AsyncJob job) { return service.execute(job); }
    @Override public void onFailed(AsyncJob job) { service.converge(job); }
    @Override public void onCancelled(AsyncJob job) { service.converge(job); }
    @Override public void requireRetryable(AsyncJob job) {
        if (jobType().equals(job.jobType())) throw new IllegalStateException("DEBUG_EXPLICIT_NEW_RUN_REQUIRED");
    }
    @Override public void reconcile(int limit) {
        if (limit>0) cursor.set(service.reconcile(cursor.get(),limit));
    }
}
