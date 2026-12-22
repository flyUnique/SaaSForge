package io.saasforge.reporting.adapter.notification;

import io.saasforge.notification.application.recipient.MessageRecipientStrategyDefinition;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyResolution;
import io.saasforge.notification.application.recipient.ResolveMessageRecipientsCommand;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.port.MessageRecipientStrategyResolverPort;

import java.util.List;
import java.util.Map;

public final class ReportScheduleRecipientsStrategyResolver implements MessageRecipientStrategyResolverPort {

    public static final String REPORT_SCHEDULE_RECIPIENTS = "REPORT_SCHEDULE_RECIPIENTS";

    private static final MessageRecipientStrategyDefinition DEFINITION = new MessageRecipientStrategyDefinition(
            REPORT_SCHEDULE_RECIPIENTS, "Report schedule recipients", "Resolves the trusted schedule principal",
            "reporting", List.of(MessageChannel.INBOX, MessageChannel.EMAIL), List.of(MessageChannel.INBOX),
            Map.of(), false);

    @Override
    public MessageRecipientStrategyDefinition definition() {
        return DEFINITION;
    }

    @Override
    public void validateConfigPayload(RecipientStrategyBinding binding) {
        if (!binding.configPayload().isEmpty()) {
            throw new IllegalArgumentException("report schedule recipient strategy does not accept config");
        }
    }

    @Override
    public RecipientStrategyResolution resolve(ResolveMessageRecipientsCommand command) {
        return ReportingRecipientResolution.resolve(REPORT_SCHEDULE_RECIPIENTS, command, "executionPrincipalId");
    }
}
