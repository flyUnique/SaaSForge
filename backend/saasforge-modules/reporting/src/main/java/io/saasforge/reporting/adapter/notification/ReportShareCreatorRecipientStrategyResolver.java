package io.saasforge.reporting.adapter.notification;

import io.saasforge.notification.application.recipient.MessageRecipientStrategyDefinition;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyResolution;
import io.saasforge.notification.application.recipient.ResolveMessageRecipientsCommand;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.port.MessageRecipientStrategyResolverPort;

import java.util.List;
import java.util.Map;

public final class ReportShareCreatorRecipientStrategyResolver implements MessageRecipientStrategyResolverPort {

    public static final String REPORT_SHARE_CREATOR = "REPORT_SHARE_CREATOR";

    private static final MessageRecipientStrategyDefinition DEFINITION = new MessageRecipientStrategyDefinition(
            REPORT_SHARE_CREATOR, "Report share creator", "Resolves the trusted share creator",
            "reporting", List.of(MessageChannel.INBOX, MessageChannel.EMAIL), List.of(MessageChannel.INBOX),
            Map.of(), false);

    @Override
    public MessageRecipientStrategyDefinition definition() {
        return DEFINITION;
    }

    @Override
    public void validateConfigPayload(RecipientStrategyBinding binding) {
        if (!binding.configPayload().isEmpty()) {
            throw new IllegalArgumentException("report share creator strategy does not accept config");
        }
    }

    @Override
    public RecipientStrategyResolution resolve(ResolveMessageRecipientsCommand command) {
        return ReportingRecipientResolution.resolve(REPORT_SHARE_CREATOR, command, "createdBy");
    }
}
