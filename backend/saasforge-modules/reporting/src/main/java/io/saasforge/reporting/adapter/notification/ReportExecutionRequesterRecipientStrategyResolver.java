package io.saasforge.reporting.adapter.notification;

import io.saasforge.notification.application.recipient.MessageRecipientStrategyDefinition;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyResolution;
import io.saasforge.notification.application.recipient.RecipientStrategyResolutionStatus;
import io.saasforge.notification.application.recipient.RecipientStrategyResolutionSummary;
import io.saasforge.notification.application.recipient.ResolvedMessageRecipient;
import io.saasforge.notification.application.recipient.ResolveMessageRecipientsCommand;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.MessageRecipientStrategyResolverPort;

import java.util.List;
import java.util.Map;

public final class ReportExecutionRequesterRecipientStrategyResolver implements MessageRecipientStrategyResolverPort {

    public static final String REPORT_EXECUTION_REQUESTER = "REPORT_EXECUTION_REQUESTER";

    private static final MessageRecipientStrategyDefinition DEFINITION = new MessageRecipientStrategyDefinition(
            REPORT_EXECUTION_REQUESTER, "Report execution requester", "Resolves the trusted execution requester",
            "reporting", List.of(MessageChannel.INBOX, MessageChannel.EMAIL), List.of(MessageChannel.INBOX),
            Map.of(), false);

    @Override
    public MessageRecipientStrategyDefinition definition() {
        return DEFINITION;
    }

    @Override
    public void validateConfigPayload(RecipientStrategyBinding binding) {
        if (!binding.configPayload().isEmpty()) {
            throw new IllegalArgumentException("report execution requester strategy does not accept config");
        }
    }

    @Override
    public RecipientStrategyResolution resolve(ResolveMessageRecipientsCommand command) {
        return ReportingRecipientResolution.resolve(REPORT_EXECUTION_REQUESTER, command, "executionPrincipalId");
    }
}
