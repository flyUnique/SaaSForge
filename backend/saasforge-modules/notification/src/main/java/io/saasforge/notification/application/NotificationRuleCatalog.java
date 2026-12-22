package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageEventRule;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.port.NotificationRepository;

import java.util.List;
import java.util.Objects;

/** Current rule selection remains authoritative on every read. Exact immutable content is cached separately. */
public final class NotificationRuleCatalog {
    private final NotificationRepository repository;

    public NotificationRuleCatalog(NotificationRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository");
    }

    public List<MessageEventRule> find(Long appId, Long tenantId, MessageTriggerKey triggerKey) {
        if (appId == null || appId <= 0 || tenantId == null || tenantId <= 0) {
            throw new IllegalArgumentException("Positive notification App and tenant required");
        }
        Objects.requireNonNull(triggerKey, "triggerKey");
        return List.copyOf(repository.findEnabledEventRules(appId, tenantId, triggerKey));
    }
}
