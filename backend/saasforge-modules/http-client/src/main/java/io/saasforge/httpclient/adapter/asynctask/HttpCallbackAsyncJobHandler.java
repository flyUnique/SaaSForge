package io.saasforge.httpclient.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.httpclient.core.model.HttpCallContext;
import io.saasforge.httpclient.core.model.HttpCallbackPayload;
import io.saasforge.httpclient.core.service.HttpCallbackExecutor;
import io.saasforge.httpclient.port.HttpCallbackExecutionContextResolver;
import io.saasforge.security.ExecutionScope;

import java.util.Objects;

public final class HttpCallbackAsyncJobHandler implements AsyncJobHandler {
    public static final String JOB_TYPE = HttpCallbackPayload.JOB_TYPE;
    public static final String BIZ_TYPE = HttpCallbackPayload.BIZ_TYPE;
    private final AsyncJobRepository jobs;
    private final HttpCallbackExecutor executor;
    private final HttpCallbackExecutionContextResolver contexts;

    public HttpCallbackAsyncJobHandler(AsyncJobRepository jobs, HttpCallbackExecutor executor, HttpCallbackExecutionContextResolver contexts) {
        this.jobs = jobs;
        this.executor = executor;
        this.contexts = contexts;
    }

    @Override public String jobType() { return JOB_TYPE; }

    @Override public AsyncJobResult handle(AsyncJob job) {
        try {
            var current = jobs.findById(job.tenantId(), job.sourceAppId(), job.jobId()).orElseThrow(HttpCallbackAsyncJobHandler::invalid);
            if (current.executionScope() != ExecutionScope.APP || current.status() != AsyncJobStatus.RUNNING
                    || !JOB_TYPE.equals(current.jobType()) || !BIZ_TYPE.equals(current.bizType())
                    || !current.jobId().equals(job.jobId()) || !current.tenantId().equals(job.tenantId())
                    || !Objects.equals(current.sourceAppId(), job.sourceAppId()) || current.attempts() != job.attempts()
                    || current.versionNo() != job.versionNo() || !current.payload().equals(job.payload())) throw invalid();
            var request = HttpCallbackPayload.request(current.payload());
            if (!request.profileId().toString().equals(current.bizId())) throw invalid();
            var context = contexts.resolve(current);
            return executor.execute(new HttpCallContext(context, "async-job:" + current.jobId()), request);
        } catch (IllegalArgumentException failure) {
            return AsyncJobResult.permanentFailure("HTTP_CALLBACK_EXECUTION_INVALID");
        } catch (RuntimeException failure) {
            return AsyncJobResult.permanentFailure("HTTP_CALLBACK_EXECUTION_DENIED");
        }
    }

    private static IllegalArgumentException invalid() { return new IllegalArgumentException("HTTP_CALLBACK_EXECUTION_INVALID"); }
}
