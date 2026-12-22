package io.saasforge.asynctask.port;

public interface AsyncJobCancellationProbe {

    boolean isCancellationRequested(Long tenantId, Long jobId, int attempt);
}
