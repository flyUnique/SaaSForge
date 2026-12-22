package io.saasforge.dataexchange.application.job;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobHook;

import java.util.Objects;

public final class DataExchangeMetricsAsyncJobHook implements AsyncJobHook {

    private final DataExchangeMetrics metrics;

    public DataExchangeMetricsAsyncJobHook(DataExchangeMetrics metrics) {
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
    }

    @Override
    public void onSucceeded(AsyncJob job) {
        record(job);
    }

    @Override
    public void onFailed(AsyncJob job) {
        record(job);
    }

    private void record(AsyncJob job) {
        if (!DataExchangeJobQueryService.isDataExchangeJobType(job.jobType())) {
            return;
        }
        metrics.jobCompleted(job.jobType(), job.status(), DataExchangeJobQueryService.outcome(job));
    }
}
