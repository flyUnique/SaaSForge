package io.saasforge.notification.application.http;

import io.saasforge.notification.domain.http.NotificationHttpReconciliation.Decision;
import io.saasforge.security.SecurityContext;

public record ReconcileNotificationHttpCommand(SecurityContext context,Long deliveryId,long expectedVersion,
        String actionKey,Decision decision,String evidenceReference) { }
