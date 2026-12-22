package io.saasforge.dataexchange.application.job;

import io.saasforge.asynctask.core.AsyncJobStatus;

public interface DataExchangeMetrics {

    void jobCompleted(String jobType, AsyncJobStatus status, ExchangeBusinessOutcome businessOutcome);

    static DataExchangeMetrics noop() {
        return (jobType, status, businessOutcome) -> { };
    }
}
