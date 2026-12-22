package io.saasforge.notification.domain.http;

import java.time.Instant;

/** Internal execution capability. Public notification DTOs never accept it. */
public record NotificationDeliveryExecution(Long jobId, int physicalAttempt, int generation, long deliveryVersion,
        Instant deadline, String executionReference, String callToken) {
    public NotificationDeliveryExecution {
        if (jobId==null || jobId<=0 || physicalAttempt<1 || generation<1 || deliveryVersion<0 || deadline==null
                || !("async-job:"+jobId).equals(executionReference) || callToken==null || callToken.isBlank()) {
            throw new IllegalArgumentException("NOTIFICATION_HTTP_EXECUTION_REQUIRED");
        }
    }
}
