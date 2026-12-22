package io.saasforge.notification.application;

import io.saasforge.notification.adapter.persistence.mybatis.InboxMessageMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageDeliveryMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageRequestMapper;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.port.NotificationSmsEffectPort;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** The notification owner closes expired sends and erases their credential copies atomically. */
public class NotificationSecretCleanupService {
    private final MessageRequestMapper requests;
    private final MessageDeliveryMapper deliveries;
    private final InboxMessageMapper inbox;
    private final Optional<NotificationSmsEffectPort> nativeSmsEffects;

    public NotificationSecretCleanupService(MessageRequestMapper requests, MessageDeliveryMapper deliveries, InboxMessageMapper inbox) {
        this(requests, deliveries, inbox, Optional.empty());
    }

    public NotificationSecretCleanupService(MessageRequestMapper requests, MessageDeliveryMapper deliveries,
            InboxMessageMapper inbox, Optional<NotificationSmsEffectPort> nativeSmsEffects) {
        this.nativeSmsEffects = Objects.requireNonNull(nativeSmsEffects);
        this.requests = requests;
        this.deliveries = deliveries;
        this.inbox = inbox;
    }

    /** Returns the selected count; a full batch must be resumed to drain the remaining candidates. */
    @Transactional
    public int expireAndClearBatch(Instant now, int limit) {
        Objects.requireNonNull(now, "now must not be null");
        if (limit < 1 || limit > 500) {
            throw new IllegalArgumentException("limit must be between 1 and 500");
        }
        var candidates = requests.findPlatformDueSecrets(now, limit);
        for (var candidate : candidates) {
            expireAndClear(candidate.tenantId(), candidate.sourceAppId(), now, List.of(candidate.resourceId()));
        }
        return candidates.size();
    }

    @Transactional
    public long expireAndClear(Long tenantId, Long appId, Instant now, List<Long> resourceIds) {
        List<Long> locked = requests.lockDueSecretRequests(tenantId, appId, now, resourceIds);
        if (locked.isEmpty()) { return 0; }
        nativeSmsEffects.ifPresent(effects -> projectNativeSmsOutcomes(effects, tenantId, appId, now, locked));
        deliveries.expireSecretDeliveries(tenantId, appId, locked);
        inbox.redactContentByRequestIds(tenantId, appId, locked);
        return requests.clearExpiredSecrets(tenantId, appId, now, locked);
    }

    private void projectNativeSmsOutcomes(NotificationSmsEffectPort effects, Long tenantId, Long appId, Instant now,
            List<Long> requestIds) {
        for (var claim : deliveries.lockSmsDeliveryClaims(tenantId, appId, requestIds, true)) {
            var effect = effects.find(tenantId, appId, claim.deliveryId(), claim.versionNo()).orElse(null);
            if (effect == null) continue;
            var result = effect.confirmedResult();
            boolean exact = effect.deliveryVersion() == claim.versionNo() && claim.status() == MessageDeliveryStatus.SENDING;
            if (exact && result != null && !result.accepted()) continue; // Expiry prevents another attempt after known rejection.
            boolean accepted = exact && result != null && result.accepted();
            if (deliveries.projectNativeSmsSecretOutcome(tenantId, appId, claim, accepted,
                    accepted ? result.actualProviderCode() : null, accepted ? result.providerMessageId() : null, now) != 1) {
                throw new IllegalStateException("NOTIFICATION_NATIVE_SMS_EXPIRY_CLAIM_CHANGED");
            }
        }
    }

}
