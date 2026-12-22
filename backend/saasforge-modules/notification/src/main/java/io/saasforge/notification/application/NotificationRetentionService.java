package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageRequest;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.domain.NotificationRetentionPolicy;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.retention.core.RetentionClass;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

public class NotificationRetentionService {

    private static final Duration REGULATED_MINIMUM = Duration.ofDays(1825);

    private final NotificationRepository repository;

    public NotificationRetentionService(NotificationRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
    }

    @Transactional
    public void setRetentionUntil(Long tenantId, Long requestId, Instant retentionUntil) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(requestId, "requestId must not be null");
        Instant requiredDeadline = Objects.requireNonNull(retentionUntil, "retentionUntil must not be null");
        MessageRequest request = repository.findRequestByIdForRetention(tenantId, requestId)
                .orElseThrow(() -> new IllegalArgumentException("notification request was not found"));
        if (request.retentionClass() != RetentionClass.REGULATED
                && request.messageType() != MessageType.TRANSACTIONAL) {
            throw new IllegalArgumentException("retentionUntil is only supported for regulated requests");
        }
        if (!NotificationRetentionPolicy.isTerminal(request.status())) {
            throw new IllegalArgumentException("regulated request must be terminal before setting retentionUntil");
        }
        Instant minimumDeadline = request.updatedAt().plus(REGULATED_MINIMUM);
        if (requiredDeadline.isBefore(minimumDeadline)) {
            throw new IllegalArgumentException("retentionUntil must be at least five years after terminal time");
        }
        repository.saveRequest(request.retentionClass() == RetentionClass.REGULATED
                ? request.withRetentionUntil(requiredDeadline)
                : request.retainAsRegulated(requiredDeadline));
    }
}
