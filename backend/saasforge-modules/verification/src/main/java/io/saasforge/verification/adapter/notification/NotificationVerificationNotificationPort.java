package io.saasforge.verification.adapter.notification;

import io.saasforge.notification.application.CreateNotificationFromTriggerCommand;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.NotificationTriggerResult;
import io.saasforge.notification.application.NotificationTriggerStatus;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.domain.VerificationEventDefinitionProvider;
import io.saasforge.verification.port.SendVerificationCodeCommand;
import io.saasforge.verification.port.VerificationNotificationPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public class NotificationVerificationNotificationPort implements VerificationNotificationPort {

    private static final Logger log = LoggerFactory.getLogger(NotificationVerificationNotificationPort.class);

    public static final MessageTriggerKey SMS_CODE_REQUESTED_TRIGGER =
            MessageTriggerKey.event(
                    VerificationEventDefinitionProvider.SMS_CODE_REQUESTED_EVENT_TYPE,
                    VerificationEventDefinitionProvider.SMS_CODE_REQUESTED_SCHEMA_VERSION
            );
    public static final MessageTriggerKey EMAIL_CODE_REQUESTED_TRIGGER =
            MessageTriggerKey.event(
                    VerificationEventDefinitionProvider.EMAIL_CODE_REQUESTED_EVENT_TYPE,
                    VerificationEventDefinitionProvider.EMAIL_CODE_REQUESTED_SCHEMA_VERSION
            );

    private final NotificationApplicationService notificationService;

    public NotificationVerificationNotificationPort(NotificationApplicationService notificationService) {
        this.notificationService = Objects.requireNonNull(notificationService, "notificationService must not be null");
    }

    @Override
    public boolean send(SendVerificationCodeCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        try {
            String notificationBizId = hasText(command.bizId())
                    ? command.bizId()
                    : String.valueOf(command.challengeId());
            NotificationTriggerResult result = notificationService.createFromTriggerInCurrentTransaction(
                    new CreateNotificationFromTriggerCommand(
                            command.context(),
                            command.challengeId() + ":" + command.sendSequence(),
                            triggerKey(command.channel()),
                            command.bizType(),
                            notificationBizId,
                            variables(command),
                            null,
                            command.expiresAt()
                    )
            );
            MessageChannel messageChannel = messageChannel(command.channel());
            boolean accepted = hasAcceptedDelivery(result, messageChannel);
            if (!accepted) {
                log.warn(
                        "Verification {} notification was not accepted, challengeId={}, bizType={}, resultStatus={}",
                        command.channel(),
                        command.challengeId(),
                        command.bizType(),
                        result == null ? null : result.status()
                );
            }
            return accepted;
        } catch (RuntimeException exception) {
            log.warn(
                    "Verification {} notification failed, challengeId={}, bizType={}",
                    command.channel(),
                    command.challengeId(),
                    command.bizType(),
                    exception
            );
            return false;
        }
    }

    private static MessageTriggerKey triggerKey(VerificationChannel channel) {
        return switch (channel) {
            case SMS -> SMS_CODE_REQUESTED_TRIGGER;
            case EMAIL -> EMAIL_CODE_REQUESTED_TRIGGER;
        };
    }

    private static MessageChannel messageChannel(VerificationChannel channel) {
        return switch (channel) {
            case SMS -> MessageChannel.SMS;
            case EMAIL -> MessageChannel.EMAIL;
        };
    }

    private static Map<String, String> variables(SendVerificationCodeCommand command) {
        Map<String, String> variables = new LinkedHashMap<>(command.variables());
        variables.put("challengeId", String.valueOf(command.challengeId()));
        variables.put("recipientHash", command.recipientHash());
        variables.put("recipientMask", command.recipientMask());
        return Map.copyOf(variables);
    }

    private static boolean hasAcceptedDelivery(NotificationTriggerResult result, MessageChannel channel) {
        if (result == null || result.status() == NotificationTriggerStatus.NO_MATCH || result.requestResult() == null) {
            return false;
        }
        return result.requestResult().deliveries().stream()
                .filter(delivery -> delivery.channel() == channel)
                .map(MessageDelivery::status)
                .anyMatch(NotificationVerificationNotificationPort::countsAsAccepted);
    }

    private static boolean countsAsAccepted(MessageDeliveryStatus status) {
        return status != MessageDeliveryStatus.FAILED
                && status != MessageDeliveryStatus.CANCELLED
                && status != MessageDeliveryStatus.SUPPRESSED;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
