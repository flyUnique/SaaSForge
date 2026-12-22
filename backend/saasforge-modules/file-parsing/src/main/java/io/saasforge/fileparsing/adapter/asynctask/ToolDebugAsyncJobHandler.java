package io.saasforge.fileparsing.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;
import io.saasforge.asynctask.port.AsyncJobRetryGuard;
import io.saasforge.fileparsing.application.tooldebug.ToolDebugService;
import java.util.concurrent.atomic.AtomicLong;

public final class ToolDebugAsyncJobHandler implements AsyncJobHandler,AsyncJobHook,AsyncJobRetryGuard,AsyncJobReconciliationContributor {
    private final ToolDebugService service;
    private final AtomicLong cursor=new AtomicLong();
    public ToolDebugAsyncJobHandler(ToolDebugService service){this.service=service;}
    @Override public String jobType(){return ToolDebugService.JOB_TYPE;}
    @Override public AsyncJobResult handle(AsyncJob job){return service.execute(job);}
    @Override public void onFailed(AsyncJob job){service.converge(job);}
    @Override public void onCancelled(AsyncJob job){service.converge(job);}
    @Override public void requireRetryable(AsyncJob job){if(jobType().equals(job.jobType()))throw new IllegalStateException("TOOL_DEBUG_EXPLICIT_NEW_RUN_REQUIRED");}
    @Override public void reconcile(int limit){if(limit>0)cursor.set(service.reconcile(cursor.get(),limit));}
}
