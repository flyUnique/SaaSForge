package io.saasforge.asynctask.core;

import java.time.Duration;

public interface AsyncJobMetrics {

    void recordSubmitted(String jobType, String bizType);

    void recordExecution(String jobType, AsyncJobStatus status, Duration duration);

    void recordRetry(String jobType);

    static AsyncJobMetrics noop() {
        return new AsyncJobMetrics() {
            @Override
            public void recordSubmitted(String jobType, String bizType) {
            }

            @Override
            public void recordExecution(String jobType, AsyncJobStatus status, Duration duration) {
            }

            @Override
            public void recordRetry(String jobType) {
            }
        };
    }
}
