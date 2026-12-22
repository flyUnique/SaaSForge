package io.saasforge.reporting.adapter.notification;

import io.saasforge.notification.application.recipient.RecipientStrategyResolution;
import io.saasforge.notification.application.recipient.RecipientStrategyResolutionStatus;
import io.saasforge.notification.application.recipient.RecipientStrategyResolutionSummary;
import io.saasforge.notification.application.recipient.ResolvedMessageRecipient;
import io.saasforge.notification.application.recipient.ResolveMessageRecipientsCommand;
import io.saasforge.notification.domain.RecipientType;

import java.util.List;
import java.util.Objects;

final class ReportingRecipientResolution {

    private ReportingRecipientResolution() {
    }

    static RecipientStrategyResolution resolve(String strategyType, ResolveMessageRecipientsCommand command,
                                               String actorField) {
        Objects.requireNonNull(command, "command");
        Long actorId = parsePositiveId(command.variables().get(actorField));
        if (actorId == null) {
            return new RecipientStrategyResolution(List.of(), new RecipientStrategyResolutionSummary(
                    strategyType, command.requestedChannels(), 0, RecipientStrategyResolutionStatus.EMPTY, null, null));
        }
        ResolvedMessageRecipient recipient = new ResolvedMessageRecipient(
                RecipientType.SYS_USER, actorId.toString(), null, null, command.requestedChannels(), strategyType);
        return new RecipientStrategyResolution(List.of(recipient), new RecipientStrategyResolutionSummary(
                strategyType, command.requestedChannels(), 1, RecipientStrategyResolutionStatus.RESOLVED, null, null));
    }

    private static Long parsePositiveId(String value) {
        try {
            Long parsed = value == null ? null : Long.valueOf(value);
            return parsed != null && parsed > 0 ? parsed : null;
        } catch (NumberFormatException exception) {
            return null;
        }
    }
}
