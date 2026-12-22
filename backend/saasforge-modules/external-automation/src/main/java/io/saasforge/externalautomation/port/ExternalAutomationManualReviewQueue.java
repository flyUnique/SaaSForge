package io.saasforge.externalautomation.port;

/** Creates an auditable system-user work item without changing external account business state. */
public interface ExternalAutomationManualReviewQueue {

    void open(Long tenantId, Long sourceAppId, Long accountId, Long jobId, String reason);
}
