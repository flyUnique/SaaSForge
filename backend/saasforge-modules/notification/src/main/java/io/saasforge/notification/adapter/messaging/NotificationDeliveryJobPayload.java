package io.saasforge.notification.adapter.messaging;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.security.ExecutionScope;

import java.util.Map;

public record NotificationDeliveryJobPayload(Long deliveryId) {

    public NotificationDeliveryJobPayload {
        if (deliveryId == null || deliveryId <= 0) {
            throw new IllegalArgumentException("deliveryId must be positive");
        }
    }

    public static NotificationDeliveryJobPayload from(AsyncJob job) {
        var payload = new NotificationDeliveryJobPayload(
                LongValueContract.positiveString(job.payload().get("deliveryId"), "deliveryId"));
        if (job.executionScope() != ExecutionScope.APP
                || !NotificationSendJobHandler.JOB_TYPE.equals(job.jobType())
                || !AsyncJobMessageDeliveryDispatchPort.BIZ_TYPE.equals(job.bizType())
                || !payload.deliveryId().toString().equals(job.bizId())) {
            throw new IllegalArgumentException("notification delivery job must match its App scoped delivery reference");
        }
        return payload;
    }

    public String idempotencyKey() {
        return "notification:delivery:" + deliveryId;
    }

    Map<String, Object> toMap() {
        return Map.of("deliveryId", deliveryId.toString());
    }
}
