package io.saasforge.notification.adapter.messaging;

import io.saasforge.event.action.ActionCatalog;
import io.saasforge.event.action.ActionTriggerEnvelope;
import io.saasforge.event.action.ActionTriggerListener;
import io.saasforge.notification.application.CreateNotificationFromTriggerCommand;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.NotificationTriggerResult;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.security.AppContextResolver;

import java.util.Objects;
import java.util.logging.Logger;

public class NotificationActionTriggerListener implements ActionTriggerListener {

    public static final String LISTENER_NAME = "notification.action-trigger-listener";
    private static final Logger LOGGER = Logger.getLogger(NotificationActionTriggerListener.class.getName());

    private final NotificationApplicationService applicationService;
    private final ActionCatalog actionCatalog;
    private final AppContextResolver appContextResolver;

    public NotificationActionTriggerListener(
            NotificationApplicationService applicationService,
            ActionCatalog actionCatalog,
            AppContextResolver appContextResolver
    ) {
        this.applicationService = Objects.requireNonNull(applicationService, "applicationService must not be null");
        this.actionCatalog = Objects.requireNonNull(actionCatalog, "actionCatalog must not be null");
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver must not be null");
    }

    @Override
    public String listenerName() {
        return LISTENER_NAME;
    }

    @Override
    public String actionCode() {
        return WILDCARD_ACTION_CODE;
    }

    @Override
    public void onAction(ActionTriggerEnvelope envelope) {
        Objects.requireNonNull(envelope, "envelope must not be null");
        if (actionCatalog.find(envelope.actionCode(), envelope.outcome(), envelope.schemaVersion())
                .filter(definition -> definition.notificationTriggerable())
                .isEmpty()) {
            return;
        }
        NotificationTriggerResult result = applicationService.createFromTrigger(new CreateNotificationFromTriggerCommand(
                NotificationEventListener.securityContext(
                        envelope.context(),
                        "action:" + envelope.triggerId(),
                        appContextResolver
                ),
                envelope.triggerId(),
                MessageTriggerKey.action(envelope.actionCode(), envelope.outcome(), envelope.schemaVersion()),
                envelope.bizType(),
                envelope.bizId(),
                NotificationEventListener.variables(envelope.payload())
        ));
        LOGGER.fine(() -> "notification trigger routed: triggerId=" + envelope.triggerId()
                + ", triggerKind=ACTION, triggerCode=" + envelope.actionCode()
                + ", schemaVersion=" + envelope.schemaVersion()
                + ", result=" + result.status());
    }
}
